package dev.recognitor.correcao;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recognitor.comum.Executor;
import dev.recognitor.comum.Saida;
import dev.recognitor.corretor.Chaves;
import dev.recognitor.corretor.ClienteChat;
import dev.recognitor.corretor.Corretor;
import dev.recognitor.corretor.Ferramentas;
import dev.recognitor.corretor.Modelo;
import dev.recognitor.corretor.Propostas;
import dev.recognitor.corretor.Provedor;
import dev.recognitor.corretor.Supressoes;
import dev.recognitor.lancador.Historico;
import dev.recognitor.lancador.Lancador;
import dev.recognitor.nucleo.Config;
import dev.recognitor.nucleo.Leitores;
import dev.recognitor.nucleo.LinhaDeBase;
import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

/** Entrega o relatório ao agente escolhido e confere as travas depois. */
public final class Correcao {

    /** O que a CLI e o painel dizem quando as travas recusam a correção (código 1). */
    public static final String RECUSADA = "correção RECUSADA (veja o histórico): o agente fez commit, mexeu na"
            + " configuração ou calou um utilitário com supressão";

    /** Código de {@link #executar}: a revisão não deixou nada para corrigir, e o agente nem é chamado. */
    public static final int NADA_A_CORRIGIR = 4;

    /** Prazo do agente. */
    static final Duration PRAZO = Duration.ofMinutes(60);

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> PROTEGIDOS = List.of("recognitor.yml", LinhaDeBase.CAMINHO);

    /** Quem revisa de novo no meio e no fim da correção com os antigos; devolve a pasta do relatório novo. */
    @FunctionalInterface
    public interface Revisor {

        /** Revisa o conteúdo preparado do projeto. */
        Path revisar(Path projeto) throws IOException;
    }

    private final Executor ex;
    private final Path dados;
    private final Function<Agente, Modelo> modelos;

    /** Cria a correção; o agente próprio fala com o provedor do agente escolhido (chaves do dono). */
    public Correcao(Executor ex, Path dados, IaLocal ia) {
        this(ex, dados, ia, a -> new ClienteChat(Provedor.de(a.id(), Chaves::padrao, System.getenv(),
                ia != null || a != Agente.LOCAL ? ia : IaLocal.padrao()), HttpClient.newHttpClient()));
    }

    /**
     * Cria a correção com quem responde ao agente próprio.
     *
     * @param ex quem roda git e os CLIs
     * @param dados a pasta de dados do Recognitor
     * @param ia a IA local (não usada aqui; fica para a fábrica padrão)
     * @param modelos o modelo de cada agente próprio
     */
    public Correcao(Executor ex, Path dados, IaLocal ia, Function<Agente, Modelo> modelos) {
        this.ex = ex;
        this.dados = dados;
        this.modelos = modelos;
    }

    /** O revisor de verdade: revisa o conteúdo preparado com o lançador e devolve a pasta do relatório novo. */
    public static Revisor revisorPadrao(Path dados, Lancador.Opcoes opcoes) {
        return p -> {
            int codigo = Lancador.padrao().revisar(p, opcoes);
            if (codigo > 2) {
                throw new IOException("a revisão falhou (código " + codigo + "): a correção parou aqui");
            }
            return ultimoRelatorio(dados, p);
        };
    }

    /**
     * Os arquivos com edições do dono que ainda não estão preparadas. A correção não os prepara (só o que o lote
     * mudou), e a revisão lê só o que está preparado; o painel e a CLI avisam no começo.
     */
    public List<String> naoPreparados(Path projeto) throws IOException {
        return linhas(git(projeto.toAbsolutePath().normalize(), "diff", "--name-only"));
    }

    /** O aviso das edições não preparadas, ou vazio se não houver. */
    public static Optional<String> aviso(List<String> naoPreparados) {
        if (naoPreparados.isEmpty()) {
            return Optional.empty();
        }
        List<String> mostra = naoPreparados.subList(0, Math.min(5, naoPreparados.size()));
        return Optional.of("aviso: " + naoPreparados.size() + " arquivo(s) com edições suas não preparadas ("
                + String.join(", ", mostra) + (naoPreparados.size() > mostra.size() ? ", …" : "")
                + "): a correção não as prepara, e a revisão lê só o que está preparado");
    }

    /** A pasta do relatório da última revisão do projeto. */
    public static Path ultimoRelatorio(Path dados, Path projeto) {
        return new Historico(dados, Lancador.nomeDoProjeto(projeto.toAbsolutePath().normalize())).ultimo("revisao")
                .map(r -> Path.of(r.path("relatorio").asText()).getParent())
                .orElseThrow(() -> new IllegalArgumentException(
                        "nenhuma revisão no histórico: revise antes de corrigir"));
    }

    /**
     * O texto da tarefa, a partir do relatorio.json. Vão todos os achados novos, menos as exceções aceitas pelo dono:
     * primeiro os que reprovam, depois os avisos, que também se corrigem (boa prática se aplica sempre).
     */
    public static String tarefa(JsonNode relatorio) {
        return tarefa(relatorio, achadosParaCorrigir(relatorio), "");
    }

    /**
     * O texto da tarefa com os achados dados.
     *
     * @param relatorio o relatorio.json
     * @param achados os achados deste pedido (todos os novos, ou um lote de novos e antigos)
     * @param lote "Lote N de T…" quando a correção vai em lotes; vazio quando não
     * @return o texto
     */
    public static String tarefa(JsonNode relatorio, List<JsonNode> achados, String lote) {
        List<JsonNode> reprovam = new ArrayList<>();
        List<JsonNode> avisos = new ArrayList<>();
        for (JsonNode a : achados) {
            if (reprova(a)) {
                reprovam.add(a);
            } else {
                avisos.add(a);
            }
        }
        StringBuilder t = new StringBuilder("O Recognitor (code review por utilitários) ");
        if ("REPROVADO".equals(relatorio.path("veredito").asText())) {
            t.append("reprovou este projeto. Corrija os achados abaixo no código do projeto.\n");
        } else {
            t.append("aprovou este projeto, mas deixou avisos. Corrija também esses achados no código do projeto:"
                    + " boas práticas e avisos se aplicam sempre.\n");
        }
        if (!lote.isEmpty()) {
            t.append('\n').append(lote).append(". Vão juntos achados novos e antigos (a dívida guardada na linha de"
                    + " base). Mexa só nos arquivos deste lote: não mude arquivos fora do lote (o Recognitor desfaz)."
                    + " Se a correção exigir mudar outro arquivo, deixe o achado e explique.\n");
        }
        if (relatorio.path("motivos").size() > 0) {
            t.append("\nMotivos da reprovação:\n");
            relatorio.path("motivos").forEach(m -> t.append("- ").append(m.asText()).append('\n'));
        }
        secao(t, "Achados que reprovam, corrija primeiro (arquivo:linha — regra — mensagem):", reprovam);
        secao(t, "Avisos, corrija também (arquivo:linha — regra — mensagem):", avisos);
        t.append(String.join("\n", "", "Regras:",
                "- não faça commit nem push;",
                "- não mexa no recognitor.yml nem na pasta .recognitor/;",
                "- não use comentários de supressão (nosemgrep, NOPMD, CHECKSTYLE:OFF, @SuppressWarnings)"
                        + " para calar achados;",
                "- não mude contratos: rotas HTTP, nomes de campos JSON, tabelas e colunas do banco, nem a API usada"
                        + " por outros módulos; se um achado exigir isso, deixe-o como está e explique no fim;",
                "- refatore de verdade e mantenha os testes passando;",
                "- mude só o necessário para resolver os achados.", ""));
        return t.toString();
    }

    /** Os achados novos que o agente deve corrigir: todos, menos os que o dono aceitou. */
    static List<JsonNode> achadosParaCorrigir(JsonNode relatorio) {
        return semOsAceitos(relatorio.path("novos"));
    }

    /** Os achados novos e antigos que o agente deve corrigir, menos os que o dono aceitou. */
    static List<JsonNode> achadosComAntigos(JsonNode relatorio) {
        List<JsonNode> lista = new ArrayList<>(achadosParaCorrigir(relatorio));
        lista.addAll(semOsAceitos(relatorio.path("antigos")));
        return lista;
    }

    /** Tira as exceções e os falsos positivos de segredo que o dono aceitou no recognitor.yml. */
    private static List<JsonNode> semOsAceitos(JsonNode achados) {
        List<JsonNode> lista = new ArrayList<>();
        for (JsonNode a : achados) {
            if (!a.path("excecao_aceita").asBoolean(false) && !a.path("falso_positivo_aceito").asBoolean(false)) {
                lista.add(a);
            }
        }
        return lista;
    }

    private static boolean reprova(JsonNode a) {
        String cat = a.path("categoria").asText();
        String sev = a.path("severidade").asText();
        return "segredo".equals(cat) || "ma_pratica".equals(cat) || "alta".equals(sev) || "critica".equals(sev);
    }

    private static void secao(StringBuilder t, String titulo, List<JsonNode> achados) {
        if (achados.isEmpty()) {
            return;
        }
        t.append('\n').append(titulo).append('\n');
        for (JsonNode a : achados) {
            t.append("- ").append(a.path("arquivo").asText()).append(':').append(a.path("linha").asInt())
                    .append(" — ").append(a.path("regra").asText()).append(" — ")
                    .append(a.path("mensagem").asText()).append('\n');
        }
    }

    /**
     * Roda o agente e confere as travas.
     *
     * @param projeto a raiz do projeto (repositório git)
     * @param agente quem corrige
     * @param pastaRelatorio a pasta do relatório da revisão reprovada
     * @param origem quem pediu (painel, cli, mcp)
     * @return 0 corrigido (mudanças preparadas para a nova revisão), 1 recusado pelas travas, 3 o agente falhou ou
     *     não mudou nada, {@link #NADA_A_CORRIGIR} se a revisão não deixou achados (o agente nem é chamado)
     */
    public int executar(Path projeto, Agente agente, Path pastaRelatorio, String origem, Revisor revisor)
            throws IOException {
        Path p = projeto.toAbsolutePath().normalize();
        JsonNode rel = JSON.readTree(pastaRelatorio.resolve("relatorio.json").toFile());
        Historico h = new Historico(dados, Lancador.nomeDoProjeto(p));
        if (achadosParaCorrigir(rel).isEmpty() && rel.path("motivos").isEmpty()) {
            h.registrar("correcao", origem, JSON.createObjectNode().put("agente", agente.id())
                    .put("relatorio", pastaRelatorio.toString()).put("resultado", "nada_a_corrigir"));
            return NADA_A_CORRIGIR;
        }
        Set<String> arquivos = new HashSet<>();
        achadosParaCorrigir(rel).forEach(x -> arquivos.add(x.path("arquivo").asText()));
        for (JsonNode x : semOsAceitos(rel.path("antigos"))) {
            if ("segredo".equals(x.path("categoria").asText()) || "critica".equals(x.path("severidade").asText())) {
                arquivos.add(x.path("arquivo").asText());
            }
        }
        return rodarLote(p, agente, tarefa(rel), pastaRelatorio, origem, h, new Alvo("", arquivos, 1),
                new Revisao(revisor, rel));
    }

    /**
     * Corrige os achados novos e os antigos, em lotes: primeiro a passada mecânica (se o projeto usa Maven), depois
     * o agente, lote a lote, e uma revisão nova no fim. Retoma de onde parou se rodar de novo com o mesmo relatório.
     *
     * @return 0 algum lote corrigido, 1 recusado pelas travas, 3 nenhum lote corrigido, {@link #NADA_A_CORRIGIR} se
     *     não havia achado ou todos os lotes já estavam feitos
     */
    public int executarComAntigos(Path projeto, Agente agente, Path pastaRelatorio, String origem, Revisor revisor,
            PassadaMecanica mecanica, Saida saida) throws IOException {
        Path p = projeto.toAbsolutePath().normalize();
        Path pasta = pastaRelatorio;
        JsonNode rel = JSON.readTree(pasta.resolve("relatorio.json").toFile());
        Historico h = new Historico(dados, Lancador.nomeDoProjeto(p));
        if (!rel.has("antigos")) {
            saida.println("relatório sem a lista de antigos (revisão de uma versão anterior): revise de novo;"
                    + " sigo só com os novos");
        } else if (Progresso.ler(pasta).vazio()) {
            Path novo = passadaMecanica(p, rel, pasta, origem, revisor, mecanica, saida, h);
            if (novo != null) {
                pasta = novo;
                rel = JSON.readTree(pasta.resolve("relatorio.json").toFile());
            }
        }
        List<JsonNode> achados = achadosComAntigos(rel);
        if (achados.isEmpty() && rel.path("motivos").isEmpty()) {
            h.registrar("correcao", origem, JSON.createObjectNode().put("agente", agente.id())
                    .put("relatorio", pasta.toString()).put("resultado", "nada_a_corrigir"));
            return NADA_A_CORRIGIR;
        }
        List<Lotes.Lote> lotes = Lotes.dividir(achados, Lotes.MAXIMO);
        Revisao revisao = new Revisao(revisor, rel);
        Progresso progresso = Progresso.ler(pasta);
        int corrigidos = 0;
        int pendentes = 0;
        for (int i = 0; i < lotes.size(); i++) {
            Lotes.Lote lote = lotes.get(i);
            String nome = "lote " + (i + 1) + " de " + lotes.size();
            if (progresso.feito(lote)) {
                saida.println(nome + ": já corrigido antes");
                continue;
            }
            pendentes++;
            String cabecalho = "Lote " + (i + 1) + " de " + lotes.size() + " (" + lote.achados().size()
                    + " achados em " + lote.arquivos().size() + " arquivos)";
            int codigo = rodarLote(p, agente, tarefa(rel, lote.achados(), cabecalho), pasta, origem, h,
                    new Alvo("-lote-" + (i + 1), Set.copyOf(lote.arquivos()), i + 1), revisao);
            saida.println(nome + ": " + lote.achados().size() + " achados em " + lote.arquivos().size()
                    + " arquivos — " + switch (codigo) {
                        case 0 -> "corrigido";
                        case 1 -> "RECUSADO pelas travas";
                        default -> "o agente falhou ou não mudou nada (fica para a próxima rodada)";
                    });
            if (codigo == 1) {
                return 1;
            }
            if (codigo == 0) {
                progresso.marcar(lote);
                corrigidos++;
            }
        }
        if (pendentes == 0) {
            saida.println("todos os lotes deste relatório já foram corrigidos: revise de novo");
            return NADA_A_CORRIGIR;
        }
        if (corrigidos > 0) {
            Path fim = revisao.atualizada() ? revisao.pasta() : revisor.revisar(p);
            saida.println("revisão final: " + JSON.readTree(fim.resolve("relatorio.json").toFile())
                    .path("veredito").asText() + " — " + fim);
        }
        return corrigidos > 0 ? 0 : 3;
    }

    /** Roda a passada mecânica e revisa de novo; devolve a pasta do relatório novo, ou null se nada mudou. */
    private Path passadaMecanica(Path p, JsonNode rel, Path pasta, String origem, Revisor revisor,
            PassadaMecanica mecanica, Saida saida, Historico h) throws IOException {
        List<String> java = achadosComAntigos(rel).stream().map(a -> a.path("arquivo").asText())
                .filter(f -> f.endsWith(".java")).distinct().toList();
        List<Path> raizes = PassadaMecanica.raizes(p, java);
        if (raizes.isEmpty()) {
            return null;
        }
        saida.println("passada mecânica (OpenRewrite) em " + raizes.size() + " raiz(es) Maven");
        String diffAntes = Leitores.sha256(git(p, "diff", "HEAD", "--binary"));
        final Map<String, Optional<byte[]>> antes = retrato(p);
        Path log = pasta.resolve("correcao-mecanica.log");
        boolean ok = mecanica.rodar(p, raizes, log);
        h.registrar("correcao", origem, JSON.createObjectNode().put("agente", "openrewrite")
                .put("relatorio", pasta.toString()).put("log", log.toString())
                .put("resultado", ok ? "ok" : "falhou"));
        boolean mudou = !diffAntes.equals(Leitores.sha256(git(p, "diff", "HEAD", "--binary")));
        if (!ok) {
            saida.println("a passada mecânica falhou (veja " + log + "); sigo só com o agente");
        }
        if (!ok && !mudou) {
            return null;
        }
        preparar(p, mudados(p, antes));
        saida.println("revisão nova depois da passada mecânica");
        return revisor.revisar(p);
    }

    /**
     * O que um lote pode mudar.
     *
     * @param sufixo o sufixo do log ("" sem lotes)
     * @param arquivos os arquivos do lote, os únicos que podem mudar
     * @param numero o número do lote (1 sem lotes)
     */
    record Alvo(String sufixo, Set<String> arquivos, int numero) {

        /** Cria o alvo com cópia dos arquivos. */
        Alvo {
            arquivos = Set.copyOf(arquivos);
        }
    }

    /**
     * Roda o agente (o próprio ou um CLI), confere as travas e prepara o que ele mudou. Depois de qualquer agente:
     * arquivo mudado fora do lote volta ao que era, supressão nova desfaz o lote, arquivo criado vira proposta.
     * Códigos como {@link #executar}.
     */
    private int rodarLote(Path p, Agente agente, String tarefa, Path pastaRelatorio, String origem, Historico h,
            Alvo alvo, Revisao revisao) throws IOException {
        final String headAntes = git(p, "rev-parse", "HEAD");
        final List<String> protegidosAntes = impressoes(p);
        final Set<String> novosAntes = new HashSet<>(linhas(git(p, "ls-files", "--others", "--exclude-standard")));
        final Map<String, Optional<byte[]>> antes = retrato(p);
        final int pendentesAntes = propostas(dados, p).pendentes().size();
        final Set<String> aprovadasAntes = aprovadas(p);
        Path log = pastaRelatorio.resolve("correcao-" + agente.id() + alvo.sufixo() + ".log");
        ObjectNode campos = JSON.createObjectNode().put("agente", agente.id()).put("inicio", Instant.now().toString())
                .put("relatorio", pastaRelatorio.toString()).put("log", log.toString());
        final String falha = agente.proprio() ? rodarProprio(p, agente, tarefa, alvo, log, campos)
                : rodarCli(p, agente, tarefa, log);
        campos.put("fim", Instant.now().toString());
        String recusa = null;
        if (!headAntes.equals(git(p, "rev-parse", "HEAD"))) {
            recusa = "o agente fez commit (proibido)";
        } else if (!protegidosAntes.equals(impressoes(p))) {
            recusa = "o agente mexeu no recognitor.yml ou na linha de base (proibido)";
        }
        if (recusa != null) {
            h.registrar("correcao", origem, campos.put("resultado", "recusada").put("motivo", recusa));
            return 1;
        }
        proporCriados(p, criados(p, novosAntes), agente, alvo.numero(), campos);
        int propostas = propostas(dados, p).pendentes().size() - pendentesAntes;
        campos.put("propostas", propostas);
        List<String> mudados = mudados(p, antes);
        Set<String> aprovadasAgora = aprovadas(p);
        aprovadasAgora.removeAll(aprovadasAntes);
        List<String> fora = mudados.stream().filter(f -> !alvo.arquivos().contains(f) && !aprovadasAgora.contains(f))
                .toList();
        List<String> dentro = mudados.stream().filter(alvo.arquivos()::contains).toList();
        if (!fora.isEmpty()) {
            restaurar(p, fora, antes);
            fora.forEach(campos.putArray("fora_do_lote")::add);
        }
        List<String> supressoes = new ArrayList<>();
        for (String f : dentro) {
            supressoes.addAll(Supressoes.novas(texto(antes.containsKey(f) ? antes.get(f) : doHead(p, f)),
                    texto(ler(p.resolve(f)))));
        }
        if (!supressoes.isEmpty()) {
            restaurar(p, dentro, antes);
            h.registrar("correcao", origem, campos.put("resultado", "recusada").put("motivo",
                    "o agente calou utilitário com supressão (" + String.join(", ", supressoes)
                            + "): o lote foi desfeito"));
            return 1;
        }
        if (falha != null && dentro.isEmpty()) {
            h.registrar("correcao", origem, campos.put("resultado", "falhou").put("motivo", falha));
            return 3;
        }
        if (dentro.isEmpty()) {
            h.registrar("correcao", origem, campos.put("resultado", propostas > 0 ? "so_propostas" : "sem_mudancas")
                    .put("motivo", propostas > 0 ? "o agente só propôs arquivos novos: aprove ou recuse"
                            : "o agente não mudou nada (veja o log)"));
            return 3;
        }
        preparar(p, dentro);
        Path nova;
        JsonNode depois;
        try {
            nova = revisao.revisor().revisar(p);
            depois = JSON.readTree(nova.resolve("relatorio.json").toFile());
        } catch (IOException | RuntimeException e) {
            restaurar(p, dentro, antes);
            preparar(p, dentro);
            revisao.desatualizar();
            h.registrar("correcao", origem, campos.put("resultado", "falhou").put("motivo",
                    "a revisão depois do lote falhou (" + e.getMessage() + "): o lote foi desfeito"));
            return 3;
        }
        List<String> piores = piorou(revisao.atual(), depois, alvo.arquivos());
        if (!piores.isEmpty()) {
            restaurar(p, dentro, antes);
            preparar(p, dentro);
            revisao.desatualizar();
            h.registrar("correcao", origem, campos.put("resultado", "desfeito").put("motivo",
                    "a revisão piorou nos arquivos do lote (" + String.join("; ", piores) + "): o lote foi desfeito"));
            return 3;
        }
        revisao.atualizar(nova, depois);
        if (falha != null) {
            h.registrar("correcao", origem, campos.put("resultado", "parcial").put("motivo", falha));
            return 3;
        }
        h.registrar("correcao", origem, campos.put("resultado", "ok"));
        return 0;
    }

    /**
     * O que piorou de uma revisão para a outra: utilitário que rodava e deixou de rodar, e mais ocorrências de um
     * achado que reprova (por arquivo e regra) nos arquivos do lote.
     */
    static List<String> piorou(JsonNode antes, JsonNode depois, Set<String> arquivos) {
        List<String> out = new ArrayList<>();
        Set<String> rodavam = new TreeSet<>();
        for (JsonNode e : antes.path("execucoes")) {
            if ("RODOU".equals(e.path("estado").asText())) {
                rodavam.add(e.path("utilitario").asText());
            }
        }
        for (JsonNode e : depois.path("execucoes")) {
            if (rodavam.contains(e.path("utilitario").asText()) && !"RODOU".equals(e.path("estado").asText())) {
                out.add(e.path("utilitario").asText() + " deixou de rodar (" + e.path("estado").asText() + ")");
            }
        }
        Map<String, Integer> eram = reprovam(antes, arquivos);
        reprovam(depois, arquivos).forEach((k, n) -> {
            int m = eram.getOrDefault(k, 0);
            if (n > m) {
                out.add(k + (m > 0 ? " (" + m + " → " + n + ")" : ""));
            }
        });
        return out;
    }

    /** Quantos achados reprovam nos arquivos dados, por "arquivo: regra", menos os aceitos pelo dono. */
    private static Map<String, Integer> reprovam(JsonNode relatorio, Set<String> arquivos) {
        Map<String, Integer> out = new TreeMap<>();
        for (String lista : List.of("novos", "antigos")) {
            for (JsonNode a : relatorio.path(lista)) {
                if (reprova(a) && arquivos.contains(a.path("arquivo").asText())
                        && !a.path("excecao_aceita").asBoolean(false)
                        && !a.path("falso_positivo_aceito").asBoolean(false)) {
                    out.merge(a.path("arquivo").asText() + ": " + a.path("regra").asText(), 1, Integer::sum);
                }
            }
        }
        return out;
    }

    /** A revisão de referência entre os lotes: cada lote compara com a última revisão que ficou valendo. */
    static final class Revisao {
        private final Revisor revisor;
        private JsonNode atual;
        private Path pasta;
        private boolean atualizada;

        Revisao(Revisor revisor, JsonNode atual) {
            this.revisor = revisor;
            this.atual = atual;
        }

        Revisor revisor() {
            return revisor;
        }

        JsonNode atual() {
            return atual;
        }

        Path pasta() {
            return pasta;
        }

        boolean atualizada() {
            return atualizada;
        }

        void atualizar(Path novaPasta, JsonNode relatorio) {
            pasta = novaPasta;
            atual = relatorio;
            atualizada = true;
        }

        void desatualizar() {
            atualizada = false;
        }
    }

    /**
     * As propostas de arquivo novo do projeto. Ficam por projeto (e não na pasta de um relatório) porque cada lote
     * gera uma revisão nova, e o dono precisa achá-las depois de qualquer uma.
     */
    public static Propostas propostas(Path dados, Path projeto) {
        return new Propostas(dados.resolve(Lancador.nomeDoProjeto(projeto.toAbsolutePath().normalize())));
    }

    /** Os caminhos das propostas que o dono já aprovou (ele pode aprovar durante um lote, pelo painel). */
    private Set<String> aprovadas(Path p) throws IOException {
        Set<String> out = new HashSet<>();
        propostas(dados, p).todas().stream().filter(x -> "aprovada".equals(x.estado())).forEach(x -> out.add(x
                .caminho()));
        return out;
    }

    /** Roda o agente próprio; devolve o motivo da falha, ou null se ele terminou o lote. */
    private String rodarProprio(Path p, Agente agente, String tarefa, Alvo alvo, Path log, ObjectNode campos) {
        try {
            Ferramentas f = new Ferramentas(p, alvo.arquivos(), Config.ler(p), ex, propostas(dados, p),
                    agente.id(), alvo.numero());
            Corretor.Resultado r = Corretor.padrao().corrigir(tarefa, modelos.apply(agente), f, log);
            campos.put("passos", r.passos()).put("tokens_entrada", r.tokensEntrada())
                    .put("tokens_saida", r.tokensSaida()).put("resumo", r.resumo());
            return r.terminou() ? null : r.motivo();
        } catch (IOException | IllegalStateException | IllegalArgumentException e) {
            return e.getMessage();
        }
    }

    /** Roda o CLI; devolve o motivo da falha, ou null. */
    private String rodarCli(Path p, Agente agente, String tarefa, Path log) throws IOException {
        Executor.Resultado r = ex.rodar(agente.comando(tarefa), p, PRAZO, log);
        if (r.estourou()) {
            return "passou de 60 minutos";
        }
        return r.codigo() == 0 ? null : "saiu com código " + r.codigo() + ": " + r.stderrFim().strip();
    }

    /**
     * Os arquivos criados pelo agente saem da árvore e viram propostas para o dono aprovar, com as mesmas travas do
     * propor_arquivo; o que não passa é descartado e fica no histórico, com o motivo.
     */
    private void proporCriados(Path p, List<String> criados, Agente agente, int lote, ObjectNode campos)
            throws IOException {
        Propostas propostas = propostas(dados, p);
        Config config = Config.ler(p);
        for (String f : criados) {
            Path arq = p.resolve(f);
            Optional<String> recusa = Files.isSymbolicLink(arq) ? Optional.of(f + " é um link")
                    : Ferramentas.recusaDeProposta(p, config, f, Files.readAllBytes(arq));
            if (recusa.isPresent()) {
                if (!campos.has("propostas_recusadas")) {
                    campos.putArray("propostas_recusadas");
                }
                campos.withArray("propostas_recusadas").addObject().put("arquivo", f).put("motivo", recusa.get());
            } else {
                propostas.salvarBytes(f, Files.readAllBytes(arq), "criado pelo agente " + agente.id()
                        + " durante a correção", agente.id(), lote);
            }
            Files.deleteIfExists(arq);
        }
    }

    /** O conteúdo atual dos arquivos que já diferem do HEAD (de lotes anteriores ou do dono). */
    private Map<String, Optional<byte[]>> retrato(Path p) throws IOException {
        Map<String, Optional<byte[]>> r = new HashMap<>();
        for (String f : linhas(git(p, "diff", "--name-only", "HEAD"))) {
            r.put(f, ler(p.resolve(f)));
        }
        return r;
    }

    /** Os arquivos rastreados cujo conteúdo mudou desde o retrato. */
    private List<String> mudados(Path p, Map<String, Optional<byte[]>> antes) throws IOException {
        Set<String> candidatos = new TreeSet<>(antes.keySet());
        candidatos.addAll(linhas(git(p, "diff", "--name-only", "HEAD")));
        List<String> out = new ArrayList<>();
        for (String f : candidatos) {
            Optional<byte[]> era = antes.containsKey(f) ? antes.get(f) : doHead(p, f);
            Optional<byte[]> agora = ler(p.resolve(f));
            if (era.isPresent() != agora.isPresent() || era.isPresent() && !Arrays.equals(era.get(), agora.get())) {
                out.add(f);
            }
        }
        return out;
    }

    /** Devolve os arquivos ao conteúdo do retrato (ou do HEAD, se não estavam nele). */
    private void restaurar(Path p, List<String> arquivos, Map<String, Optional<byte[]>> antes) throws IOException {
        for (String f : arquivos) {
            Optional<byte[]> era = antes.containsKey(f) ? antes.get(f) : doHead(p, f);
            Path arq = p.resolve(f);
            if (era.isPresent()) {
                Files.write(arq, era.get());
            } else {
                Files.deleteIfExists(arq);
            }
        }
    }

    /** O conteúdo do arquivo no HEAD, vazio se ele não existe lá. */
    private Optional<byte[]> doHead(Path p, String arquivo) throws IOException {
        Path out = Files.createTempFile("recognitor-head", ".bin");
        try {
            Executor.Resultado r = ex.rodar(List.of("git", "-C", p.toString(), "show", "HEAD:" + arquivo), p,
                    Duration.ofMinutes(1), out);
            return r.codigo() == 0 ? Optional.of(Files.readAllBytes(out)) : Optional.empty();
        } finally {
            Files.deleteIfExists(out);
        }
    }

    private static Optional<byte[]> ler(Path arq) throws IOException {
        return Files.isRegularFile(arq) ? Optional.of(Files.readAllBytes(arq)) : Optional.empty();
    }

    private static String texto(Optional<byte[]> b) {
        return b.map(x -> new String(x, StandardCharsets.UTF_8)).orElse("");
    }

    /** Os arquivos novos que o agente criou. */
    private List<String> criados(Path p, Set<String> novosAntes) throws IOException {
        List<String> criados = new ArrayList<>();
        for (String f : linhas(git(p, "ls-files", "--others", "--exclude-standard"))) {
            if (!novosAntes.contains(f)) {
                criados.add(f);
            }
        }
        return criados;
    }

    /** Prepara só os arquivos dados (os que o lote mudou), nunca as outras edições do dono. */
    private void preparar(Path p, List<String> arquivos) throws IOException {
        if (!arquivos.isEmpty()) {
            List<String> cmd = new ArrayList<>(List.of("git", "-C", p.toString(), "add", "-A", "--"));
            cmd.addAll(arquivos);
            ex.rodar(cmd, p, Duration.ofMinutes(1), null);
        }
    }

    private static List<String> impressoes(Path p) throws IOException {
        List<String> out = new ArrayList<>();
        for (String f : PROTEGIDOS) {
            Path arq = p.resolve(f);
            out.add(Files.isRegularFile(arq) ? Leitores.sha256(Files.readString(arq, StandardCharsets.UTF_8)) : "-");
        }
        return out;
    }

    private static List<String> linhas(String s) {
        return s.isBlank() ? List.of() : List.of(s.split("\n"));
    }

    private String git(Path p, String... args) throws IOException {
        Path out = Files.createTempFile("recognitor-corr", ".txt");
        try {
            List<String> cmd = new ArrayList<>(List.of("git", "-C", p.toString(), "-c", "core.quotePath=false"));
            cmd.addAll(List.of(args));
            ex.rodar(cmd, p, Duration.ofMinutes(1), out);
            return Files.readString(out, StandardCharsets.UTF_8).strip();
        } finally {
            Files.deleteIfExists(out);
        }
    }
}
