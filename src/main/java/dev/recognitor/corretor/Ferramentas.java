package dev.recognitor.corretor;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recognitor.comum.Executor;
import dev.recognitor.nucleo.Config;
import dev.recognitor.nucleo.LinhaDeBase;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * As ferramentas do agente de correção. Cada uma confere as travas do Recognitor antes de agir; um erro volta ao
 * modelo como texto começado por "ERRO:", para ele tentar de outro jeito.
 */
public final class Ferramentas {

    /** Linhas por leitura. */
    static final int MAX_LINHAS = 400;

    /** Tamanho máximo de um arquivo proposto. */
    static final int MAX_PROPOSTA = 200 * 1024;

    /** Prazo do comando de testes. */
    static final Duration PRAZO_TESTES = Duration.ofMinutes(20);

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ERRO = "ERRO: ";

    private final Path projeto;
    private final Set<String> doLote;
    private final Config config;
    private final Executor ex;
    private final Propostas propostas;
    private final String agente;
    private final int lote;
    private Set<String> rastreados;
    private boolean terminou;
    private String resumo = "";

    /**
     * Cria as ferramentas de um lote.
     *
     * @param projeto a raiz do projeto
     * @param doLote os arquivos que o lote pode editar (relativos à raiz)
     * @param config o recognitor.yml do projeto
     * @param ex quem roda git e os testes
     * @param propostas onde ficam os arquivos novos propostos
     * @param agente quem corrige (para a proposta)
     * @param lote o número do lote
     */
    public Ferramentas(Path projeto, Set<String> doLote, Config config, Executor ex, Propostas propostas,
            String agente, int lote) {
        this.projeto = projeto.toAbsolutePath().normalize();
        this.doLote = Set.copyOf(doLote);
        this.config = config;
        this.ex = ex;
        this.propostas = propostas;
        this.agente = agente;
        this.lote = lote;
    }

    /** As definições das ferramentas, no formato da OpenAI; "testar" só quando o projeto define "testes". */
    public ArrayNode definicoes() {
        ArrayNode d = JSON.createArrayNode();
        definir(d, "ler", "Lê linhas de um arquivo do projeto (no máximo " + MAX_LINHAS + " por vez), numeradas.",
                new String[][] {{"arquivo", "string", "caminho relativo à raiz"}, {"de", "integer", "primeira linha"},
                    {"ate", "integer", "última linha"}}, "arquivo");
        definir(d, "trocar", "Troca um trecho exato, que aparece uma vez só, num arquivo do lote.",
                new String[][] {{"arquivo", "string", "caminho relativo à raiz"},
                    {"antigo", "string", "o trecho atual, exato"}, {"novo", "string", "o trecho novo"}},
                "arquivo", "antigo", "novo");
        if (config.testes().isPresent()) {
            definir(d, "testar", "Roda os testes do projeto e devolve o fim da saída.", new String[0][]);
        }
        definir(d, "propor_arquivo", "Propõe um arquivo novo; o dono decide se ele é criado.",
                new String[][] {{"caminho", "string", "caminho relativo à raiz"}, {"conteudo", "string", "o conteúdo"},
                    {"motivo", "string", "por que a correção precisa dele"}}, "caminho", "conteudo", "motivo");
        definir(d, "terminar", "Encerra o lote.", new String[][] {{"resumo", "string", "o que foi corrigido"},
            {"nao_corrigidos", "array", "os achados que ficaram, com o motivo"}}, "resumo");
        return d;
    }

    /**
     * Executa uma ferramenta.
     *
     * @param nome o nome pedido pelo modelo
     * @param argumentos os argumentos em JSON
     * @return o texto que volta ao modelo
     */
    public String executar(String nome, String argumentos) {
        JsonNode a;
        try {
            a = JSON.readTree(argumentos == null || argumentos.isBlank() ? "{}" : argumentos);
        } catch (JsonProcessingException e) {
            return ERRO + "argumentos não são JSON válido";
        }
        try {
            return switch (nome) {
                case "ler" -> ler(texto(a, "arquivo"), a.path("de").asInt(1), a.path("ate").asInt(0));
                case "trocar" -> trocar(texto(a, "arquivo"), texto(a, "antigo"), a.path("novo").asText(""));
                case "testar" -> testar();
                case "propor_arquivo" -> propor(texto(a, "caminho"), a.path("conteudo").asText(""),
                        texto(a, "motivo"));
                case "terminar" -> terminar(a);
                default -> ERRO + "ferramenta desconhecida: " + nome;
            };
        } catch (IllegalArgumentException e) {
            return ERRO + e.getMessage();
        } catch (IOException e) {
            return ERRO + "falha de E/S: " + e.getMessage();
        }
    }

    /** Se o modelo chamou "terminar". */
    public boolean terminou() {
        return terminou;
    }

    /** O resumo dado em "terminar", com os achados não corrigidos. */
    public String resumo() {
        return resumo;
    }

    private String ler(String arquivo, int de, int ate) throws IOException {
        Path f = seguro(arquivo);
        if (!rastreados().contains(relativo(f))) {
            throw new IllegalArgumentException(arquivo + " não é um arquivo rastreado pelo git");
        }
        List<String> linhas = linhasDe(f);
        int inicio = Math.max(1, de);
        int fim = Math.min(linhas.size(), ate <= 0 ? inicio + MAX_LINHAS - 1 : Math.min(ate, inicio + MAX_LINHAS - 1));
        StringBuilder t = new StringBuilder(arquivo + " (" + linhas.size() + " linhas)\n");
        for (int i = inicio; i <= fim; i++) {
            t.append(i).append(": ").append(linhas.get(i - 1)).append('\n');
        }
        return t.toString();
    }

    private String trocar(String arquivo, String antigo, String novo) throws IOException {
        Path f = seguro(arquivo);
        String rel = relativo(f);
        if (protegido(rel)) {
            throw new IllegalArgumentException(rel + " é protegido: o agente não mexe nele");
        }
        if (!doLote.contains(rel)) {
            throw new IllegalArgumentException(rel + " não é do lote: edite só " + String.join(", ", doLote));
        }
        List<String> sup = Supressoes.novas(antigo, novo);
        if (!sup.isEmpty()) {
            throw new IllegalArgumentException("supressão proibida (" + String.join(", ", sup)
                    + "): corrija o código em vez de calar o utilitário");
        }
        String atual = decodificar(f);
        String velho = antigo;
        String troca = novo;
        if (atual.contains("\r\n") && !antigo.contains("\r")) {
            velho = antigo.replace("\n", "\r\n");
            troca = novo.replace("\n", "\r\n");
        }
        int n = Supressoes.contar(atual, velho);
        if (n != 1) {
            throw new IllegalArgumentException("o trecho aparece " + n + " vezes em " + rel
                    + "; dê um trecho exato que apareça uma vez só");
        }
        int i = atual.indexOf(velho);
        Files.writeString(f, atual.substring(0, i) + troca + atual.substring(i + velho.length()),
                StandardCharsets.UTF_8);
        return "trocado em " + rel;
    }

    private String testar() throws IOException {
        String cmd = config.testes().orElseThrow(() -> new IllegalArgumentException("o projeto não define testes"));
        Path out = Files.createTempFile("recognitor-testes", ".txt");
        try {
            Executor.Resultado r = ex.rodar(List.of(cmd.strip().split("\\s+")), projeto, PRAZO_TESTES, out);
            List<String> linhas = Files.readAllLines(out, StandardCharsets.UTF_8);
            String fim = String.join("\n", linhas.subList(Math.max(0, linhas.size() - 80), linhas.size()));
            return "código " + r.codigo() + (r.estourou() ? " (passou do prazo)" : "") + "\n" + fim + "\n"
                    + r.stderrFim();
        } finally {
            Files.deleteIfExists(out);
        }
    }

    private String propor(String caminho, String conteudo, String motivo) throws IOException {
        Path f = projeto.resolve(caminho).normalize();
        if (!f.startsWith(projeto) || f.equals(projeto) || Path.of(caminho).isAbsolute()) {
            throw new IllegalArgumentException(caminho + " fica fora do projeto");
        }
        String rel = relativo(f);
        if (Files.exists(f)) {
            throw new IllegalArgumentException(rel + " já existe: use trocar");
        }
        if (protegido(rel) || segredo(f) || ignorado(rel)) {
            throw new IllegalArgumentException(rel + " não pode ser proposto (protegido, segredo ou ignorado)");
        }
        if (Supressoes.contem(conteudo)) {
            throw new IllegalArgumentException("supressão proibida no arquivo proposto");
        }
        if (conteudo.getBytes(StandardCharsets.UTF_8).length > MAX_PROPOSTA) {
            throw new IllegalArgumentException("arquivo proposto passa de " + MAX_PROPOSTA / 1024 + " KB");
        }
        int n = propostas.salvar(rel, conteudo, motivo, agente, lote);
        return "proposta " + n + " guardada para o dono aprovar; o arquivo não existe até lá";
    }

    private String terminar(JsonNode a) {
        StringBuilder r = new StringBuilder(a.path("resumo").asText(""));
        JsonNode nc = a.path("nao_corrigidos");
        List<String> ficaram = new ArrayList<>();
        if (nc.isArray()) {
            nc.forEach(x -> ficaram.add(x.asText()));
        } else if (!nc.asText("").isBlank()) {
            ficaram.add(nc.asText());
        }
        if (!ficaram.isEmpty()) {
            r.append("\nnão corrigidos:\n- ").append(String.join("\n- ", ficaram));
        }
        resumo = r.toString();
        terminou = true;
        return "lote encerrado";
    }

    /** O caminho resolvido de verdade (links incluídos), que precisa ficar dentro do projeto. */
    private Path seguro(String arquivo) throws IOException {
        Path f = projeto.resolve(arquivo).normalize();
        if (Path.of(arquivo).isAbsolute() || !f.startsWith(projeto) || !Files.isRegularFile(f)) {
            throw new IllegalArgumentException(arquivo + " não é um arquivo do projeto");
        }
        Path real = f.toRealPath();
        if (!real.startsWith(projeto.toRealPath())) {
            throw new IllegalArgumentException(arquivo + " aponta para fora do projeto");
        }
        if (segredo(f) || ignorado(relativo(f))) {
            throw new IllegalArgumentException(arquivo + " não pode ser lido (segredo ou pasta ignorada)");
        }
        return f;
    }

    private String relativo(Path f) {
        return projeto.relativize(f).toString().replace('\\', '/');
    }

    private static boolean protegido(String rel) {
        return "recognitor.yml".equals(rel) || rel.startsWith(".recognitor/") || rel.equals(LinhaDeBase.CAMINHO);
    }

    private static boolean segredo(Path f) {
        Path nome = f.getFileName();
        return nome != null && nome.toString().startsWith(".env");
    }

    private boolean ignorado(String rel) {
        for (String pasta : config.ignorar()) {
            if (rel.equals(pasta) || rel.startsWith(pasta + "/") || rel.contains("/" + pasta + "/")) {
                return true;
            }
        }
        return false;
    }

    private Set<String> rastreados() throws IOException {
        if (rastreados == null) {
            Path out = Files.createTempFile("recognitor-ls", ".txt");
            try {
                ex.rodar(List.of("git", "-C", projeto.toString(), "ls-files", "-z"), projeto, Duration.ofMinutes(1),
                        out);
                rastreados = new HashSet<>(List.of(Files.readString(out, StandardCharsets.UTF_8).split("\0")));
            } finally {
                Files.deleteIfExists(out);
            }
        }
        return rastreados;
    }

    private static List<String> linhasDe(Path f) throws IOException {
        return decodificar(f).lines().toList();
    }

    private static String decodificar(Path f) throws IOException {
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(Files.readAllBytes(f)))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException(f.getFileName() + " não é texto UTF-8", e);
        }
    }

    private static String texto(JsonNode a, String campo) {
        String v = a.path(campo).asText("");
        if (v.isEmpty()) {
            throw new IllegalArgumentException("falta o parâmetro " + campo);
        }
        return v;
    }

    private static void definir(ArrayNode d, String nome, String descricao, String[][] parametros,
            String... obrigatorios) {
        ObjectNode fn = d.addObject().put("type", "function").putObject("function").put("name", nome)
                .put("description", descricao);
        ObjectNode params = fn.putObject("parameters").put("type", "object");
        ObjectNode props = params.putObject("properties");
        for (String[] p : parametros) {
            ObjectNode prop = props.putObject(p[0]).put("type", p[1]).put("description", p[2]);
            if ("array".equals(p[1])) {
                prop.putObject("items").put("type", "string");
            }
        }
        ArrayNode req = params.putArray("required");
        for (String o : obrigatorios) {
            req.add(o);
        }
    }
}
