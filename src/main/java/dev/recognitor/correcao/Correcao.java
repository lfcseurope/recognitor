package dev.recognitor.correcao;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recognitor.comum.Executor;
import dev.recognitor.lancador.Historico;
import dev.recognitor.lancador.Lancador;
import dev.recognitor.nucleo.Leitores;
import dev.recognitor.nucleo.LinhaDeBase;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Entrega o relatório ao agente escolhido e confere as travas depois. */
public final class Correcao {

    /** Código de {@link #executar}: a revisão não deixou nada para corrigir, e o agente nem é chamado. */
    public static final int NADA_A_CORRIGIR = 4;

    /** Prazo do agente. */
    static final Duration PRAZO = Duration.ofMinutes(60);

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> PROTEGIDOS = List.of("recognitor.yml", LinhaDeBase.CAMINHO);

    private final Executor ex;
    private final Path dados;
    private final IaLocal ia;

    /** Cria a correção. */
    public Correcao(Executor ex, Path dados, IaLocal ia) {
        this.ex = ex;
        this.dados = dados;
        this.ia = ia;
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
        List<JsonNode> reprovam = new ArrayList<>();
        List<JsonNode> avisos = new ArrayList<>();
        for (JsonNode a : achadosParaCorrigir(relatorio)) {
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
                "- refatore de verdade e mantenha os testes passando;",
                "- mude só o necessário para resolver os achados.", ""));
        return t.toString();
    }

    /** Os achados novos que o agente deve corrigir: todos, menos as exceções aceitas pelo dono. */
    static List<JsonNode> achadosParaCorrigir(JsonNode relatorio) {
        List<JsonNode> lista = new ArrayList<>();
        for (JsonNode a : relatorio.path("novos")) {
            if (!a.path("excecao_aceita").asBoolean(false)) {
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
    public int executar(Path projeto, Agente agente, Path pastaRelatorio, String origem) throws IOException {
        Path p = projeto.toAbsolutePath().normalize();
        JsonNode rel = JSON.readTree(pastaRelatorio.resolve("relatorio.json").toFile());
        Historico h = new Historico(dados, Lancador.nomeDoProjeto(p));
        if (achadosParaCorrigir(rel).isEmpty() && rel.path("motivos").isEmpty()) {
            h.registrar("correcao", origem, JSON.createObjectNode().put("agente", agente.id())
                    .put("relatorio", pastaRelatorio.toString()).put("resultado", "nada_a_corrigir"));
            return NADA_A_CORRIGIR;
        }
        final String headAntes = git(p, "rev-parse", "HEAD");
        final String diffAntes = Leitores.sha256(git(p, "diff", "HEAD", "--binary"));
        final List<String> protegidosAntes = impressoes(p);
        final Set<String> novosAntes = new HashSet<>(linhas(git(p, "ls-files", "--others", "--exclude-standard")));
        Path log = pastaRelatorio.resolve("correcao-" + agente.id() + ".log");
        Instant inicio = Instant.now();
        Executor.Resultado r = ex.rodar(agente.comando(tarefa(rel), agente == Agente.LOCAL ? ia : null), p, PRAZO,
                log);
        ObjectNode campos = JSON.createObjectNode().put("agente", agente.id()).put("inicio", inicio.toString())
                .put("fim", Instant.now().toString()).put("relatorio", pastaRelatorio.toString())
                .put("log", log.toString());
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
        if (r.estourou() || r.codigo() != 0) {
            h.registrar("correcao", origem, campos.put("resultado", "falhou").put("motivo", r.estourou()
                    ? "passou de 60 minutos" : "saiu com código " + r.codigo() + ": " + r.stderrFim().strip()));
            return 3;
        }
        List<String> criados = criados(p, novosAntes);
        if (criados.isEmpty() && diffAntes.equals(Leitores.sha256(git(p, "diff", "HEAD", "--binary")))) {
            h.registrar("correcao", origem, campos.put("resultado", "sem_mudancas")
                    .put("motivo", "o agente não mudou nada (veja o log)"));
            return 3;
        }
        preparar(p, criados);
        h.registrar("correcao", origem, campos.put("resultado", "ok"));
        return 0;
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

    /** Prepara o que o agente mudou: os arquivos rastreados e os arquivos novos que ele criou. */
    private void preparar(Path p, List<String> criados) throws IOException {
        git(p, "add", "-u");
        if (!criados.isEmpty()) {
            List<String> cmd = new ArrayList<>(List.of("git", "-C", p.toString(), "add", "--"));
            cmd.addAll(criados);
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
            List<String> cmd = new ArrayList<>(List.of("git", "-C", p.toString()));
            cmd.addAll(List.of(args));
            ex.rodar(cmd, p, Duration.ofMinutes(1), out);
            return Files.readString(out, StandardCharsets.UTF_8).strip();
        } finally {
            Files.deleteIfExists(out);
        }
    }
}
