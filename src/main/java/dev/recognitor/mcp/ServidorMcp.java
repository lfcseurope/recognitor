package dev.recognitor.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recognitor.comum.ProcessoExecutor;
import dev.recognitor.lancador.Imagem;
import dev.recognitor.lancador.Lancador;
import dev.recognitor.lancador.Situacao;
import dev.recognitor.nucleo.Severidade;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** O servidor MCP do Recognitor: JSON-RPC 2.0 por stdio, uma mensagem por linha; a revisão roda em segundo plano. */
public final class ServidorMcp {

    /** Quem faz a revisão (o lançador, ou um falso nos testes). */
    @FunctionalInterface
    public interface Revisor {

        /** Revisa e devolve o código de saída; as mensagens vão para out (nunca para o stdout do protocolo). */
        int revisar(Path projeto, Lancador.Opcoes o, Lancador.Progresso progresso, PrintStream out) throws Exception;
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TEXTO = "text";
    private static final String CONTEUDO = "content";

    private final Trabalhos trabalhos;
    private final Path dados;

    /** Cria o servidor com o revisor e a pasta de dados dados. */
    public ServidorMcp(Revisor revisor, Path dados) {
        this.trabalhos = new Trabalhos(revisor);
        this.dados = dados;
    }

    /** O servidor de verdade, com o lançador real. */
    public static ServidorMcp padrao() {
        Path dados = Lancador.pastaDeDados();
        return new ServidorMcp((projeto, o, progresso, out) -> new Lancador(new ProcessoExecutor(), dados,
                Imagem.jarAtual(), out).revisar(projeto, o, progresso), dados);
    }

    /** Lê da entrada padrão até ela fechar; responde na saída padrão. */
    public int servir() throws IOException {
        try (PrintStream saida = new PrintStream(System.out, true, StandardCharsets.UTF_8);
                BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            for (String linha = in.readLine(); linha != null; linha = in.readLine()) {
                String resposta = tratar(linha);
                if (resposta != null) {
                    saida.println(resposta);
                }
            }
        }
        return 0;
    }

    /** Trata uma mensagem; devolve a resposta, ou null para notificações. */
    public String tratar(String linha) {
        if (linha.isBlank()) {
            return null;
        }
        JsonNode msg;
        try {
            msg = JSON.readTree(linha);
        } catch (JsonProcessingException e) {
            return erro(null, -32700, "JSON inválido");
        }
        JsonNode id = msg.get("id");
        String metodo = msg.path("method").asText();
        if (id == null || id.isNull()) {
            return null;
        }
        JsonNode params = msg.path("params");
        return switch (metodo) {
            case "initialize" -> resposta(id, initialize(params));
            case "ping" -> resposta(id, JSON.createObjectNode());
            case "tools/list" -> resposta(id, ferramentas());
            case "tools/call" -> resposta(id, chamar(params.path("name").asText(), params.path("arguments")));
            default -> erro(id, -32601, "método desconhecido: " + metodo);
        };
    }

    private static ObjectNode initialize(JsonNode params) {
        ObjectNode r = JSON.createObjectNode();
        r.put("protocolVersion", params.path("protocolVersion").asText("2025-06-18"));
        r.putObject("capabilities").putObject("tools");
        r.putObject("serverInfo").put("name", "recognitor").put("version", "1.0.0");
        r.put("instructions", "Code review de publicação por utilitários (sem opinião de modelo). recognitor.revisar"
                + " começa e devolve um id na hora; acompanhe com recognitor.situacao; leia com recognitor.relatorio.");
        return r;
    }

    private static ObjectNode ferramentas() {
        ObjectNode r = JSON.createObjectNode();
        ArrayNode lista = r.putArray("tools");
        ObjectNode revisar = ferramenta(lista, "recognitor.revisar", "Começa a revisão do projeto (o que está"
                + " preparado no git) e devolve um id na hora. Leva minutos.", "caminho", "Caminho absoluto do projeto",
                true);
        revisar.putObject("solicitante").put("type", "string");
        revisar.putObject("reusar").put("type", "boolean");
        ferramenta(lista, "recognitor.situacao", "Situação de uma revisão: montando, analisando, terminou ou erro.",
                "id", "O id devolvido por recognitor.revisar", true);
        ObjectNode props = ferramenta(lista, "recognitor.relatorio", "Lê o relatório de uma revisão, com filtros.",
                "id", "O id da revisão", false);
        props.putObject("pasta").put("type", "string").put("description", "Ou a pasta do relatório");
        ArrayNode niveis = props.putObject("gravidade_minima").put("type", "string").putArray("enum");
        Severidade.TODAS.forEach(niveis::add);
        props.putObject("utilitario").put("type", "string");
        ferramenta(lista, "recognitor.situacao_projeto", "O que já foi feito no projeto: se o conteúdo preparado está"
                + " aprovado, a última revisão, correção e publicação, e os commits não publicados. Consulte antes"
                + " de pedir ao dono para revisar ou publicar.", "caminho", "Caminho absoluto do projeto", true);
        return r;
    }

    /** Acrescenta a ferramenta e devolve o objeto "properties" do schema, para mais campos. */
    private static ObjectNode ferramenta(ArrayNode lista, String nome, String descricao, String campo,
            String descCampo, boolean obrigatorio) {
        ObjectNode f = lista.addObject().put("name", nome).put("description", descricao);
        ObjectNode schema = f.putObject("inputSchema").put("type", "object");
        ObjectNode props = schema.putObject("properties");
        props.putObject(campo).put("type", "string").put("description", descCampo);
        if (obrigatorio) {
            schema.putArray("required").add(campo);
        }
        return props;
    }

    private ObjectNode chamar(String nome, JsonNode args) {
        try {
            return switch (nome) {
                case "recognitor.revisar" -> revisar(args);
                case "recognitor.situacao" -> conteudo(trabalhos.situacao(args.path("id").asText()));
                case "recognitor.relatorio" -> conteudo(relatorio(args));
                case "recognitor.situacao_projeto" -> conteudo(Situacao.de(new ProcessoExecutor(), dados,
                        Path.of(args.path("caminho").asText())));
                default -> falha("ferramenta desconhecida: " + nome);
            };
        } catch (IllegalArgumentException | IllegalStateException | IOException e) {
            return falha(e.getMessage());
        }
    }

    private ObjectNode revisar(JsonNode args) {
        String caminho = args.path("caminho").asText();
        if (caminho.isBlank()) {
            return falha("informe o caminho do projeto");
        }
        Lancador.Opcoes o = new Lancador.Opcoes(args.path("solicitante").asText("mcp"),
                args.path("reusar").asBoolean(false), null, args.path("respeitar_supressoes").asBoolean(false));
        String id = trabalhos.comecar(Path.of(caminho), o);
        return conteudo(JSON.createObjectNode().put("id", id));
    }

    private JsonNode relatorio(JsonNode args) throws IOException {
        Path pasta = args.hasNonNull("pasta") ? Path.of(args.path("pasta").asText())
                : trabalhos.pasta(args.path("id").asText());
        if (pasta == null) {
            throw new IllegalArgumentException("a revisão ainda não tem relatório");
        }
        if (!pasta.toRealPath().startsWith(dados.toRealPath())) {
            throw new IllegalArgumentException("só leio relatórios da pasta do Recognitor: " + dados);
        }
        ObjectNode rel = (ObjectNode) JSON.readTree(Files.readString(pasta.resolve("relatorio.json")));
        String minima = args.path("gravidade_minima").asText("info");
        String utilitario = args.path("utilitario").asText("");
        ArrayNode filtrados = JSON.createArrayNode();
        for (JsonNode a : rel.path("novos")) {
            if (Severidade.peloMenos(a.path("severidade").asText(), minima)
                    && (utilitario.isEmpty() || utilitario.equals(a.path("utilitario").asText()))) {
                filtrados.add(a);
            }
        }
        rel.set("novos", filtrados);
        return rel;
    }

    private static ObjectNode conteudo(JsonNode dado) {
        ObjectNode r = JSON.createObjectNode();
        r.putArray(CONTEUDO).addObject().put("type", TEXTO).put(TEXTO, dado.toString());
        return r;
    }

    private static ObjectNode falha(String mensagem) {
        ObjectNode r = JSON.createObjectNode();
        r.putArray(CONTEUDO).addObject().put("type", TEXTO).put(TEXTO, mensagem);
        r.put("isError", true);
        return r;
    }

    private static String resposta(JsonNode id, JsonNode resultado) {
        ObjectNode r = JSON.createObjectNode().put("jsonrpc", "2.0");
        r.set("id", id);
        r.set("result", resultado);
        return r.toString();
    }

    private static String erro(JsonNode id, int codigo, String mensagem) {
        ObjectNode r = JSON.createObjectNode().put("jsonrpc", "2.0");
        r.set("id", id);
        r.putObject("error").put("code", codigo).put("message", mensagem);
        return r.toString();
    }
}
