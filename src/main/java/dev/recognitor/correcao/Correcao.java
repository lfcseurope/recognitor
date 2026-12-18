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

    /** O texto da tarefa, a partir do relatorio.json. */
    public static String tarefa(JsonNode relatorio) {
        StringBuilder t = new StringBuilder();
        t.append("O Recognitor (code review por utilitários) reprovou este projeto. Corrija os achados abaixo no código"
                + " do projeto.\n\nMotivos da reprovação:\n");
        relatorio.path("motivos").forEach(m -> t.append("- ").append(m.asText()).append('\n'));
        t.append("\nAchados novos (arquivo:linha — regra — mensagem):\n");
        for (JsonNode a : relatorio.path("novos")) {
            String cat = a.path("categoria").asText();
            if ("ma_pratica".equals(cat) || "alta".equals(a.path("severidade").asText())
                    || "critica".equals(a.path("severidade").asText())) {
                t.append("- ").append(a.path("arquivo").asText()).append(':').append(a.path("linha").asInt())
                        .append(" — ").append(a.path("regra").asText()).append(" — ")
                        .append(a.path("mensagem").asText()).append('\n');
            }
        }
        t.append(String.join("\n", "", "Regras:",
                "- não faça commit nem push;",
                "- não mexa no recognitor.yml nem na pasta .recognitor/;",
                "- não use comentários de supressão (nosemgrep, NOPMD, CHECKSTYLE:OFF, @SuppressWarnings)"
                        + " para calar achados;",
                "- refatore de verdade e mantenha os testes passando;",
                "- mude só o necessário para resolver os achados.", ""));
        return t.toString();
    }

    /**
     * Roda o agente e confere as travas.
     *
     * @param projeto a raiz do projeto (repositório git)
     * @param agente quem corrige
     * @param pastaRelatorio a pasta do relatório da revisão reprovada
     * @param origem quem pediu (painel, cli, mcp)
     * @return 0 corrigido (mudanças preparadas para a nova revisão), 1 recusado pelas travas, 3 o agente falhou
     */
    public int executar(Path projeto, Agente agente, Path pastaRelatorio, String origem) throws IOException {
        Path p = projeto.toAbsolutePath().normalize();
        final String headAntes = git(p, "rev-parse", "HEAD");
        final List<String> protegidosAntes = impressoes(p);
        final Set<String> novosAntes = new HashSet<>(linhas(git(p, "ls-files", "--others", "--exclude-standard")));
        Path log = pastaRelatorio.resolve("correcao-" + agente.id() + ".log");
        JsonNode rel = JSON.readTree(pastaRelatorio.resolve("relatorio.json").toFile());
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
        Historico h = new Historico(dados, Lancador.nomeDoProjeto(p));
        if (recusa != null) {
            h.registrar("correcao", origem, campos.put("resultado", "recusada").put("motivo", recusa));
            return 1;
        }
        if (r.estourou() || r.codigo() != 0) {
            h.registrar("correcao", origem, campos.put("resultado", "falhou").put("motivo", r.estourou()
                    ? "passou de 60 minutos" : "saiu com código " + r.codigo() + ": " + r.stderrFim().strip()));
            return 3;
        }
        preparar(p, novosAntes);
        h.registrar("correcao", origem, campos.put("resultado", "ok"));
        return 0;
    }

    /** Prepara o que o agente mudou: os arquivos rastreados e os arquivos novos que ele criou. */
    private void preparar(Path p, Set<String> novosAntes) throws IOException {
        git(p, "add", "-u");
        List<String> criados = new ArrayList<>();
        for (String f : linhas(git(p, "ls-files", "--others", "--exclude-standard"))) {
            if (!novosAntes.contains(f)) {
                criados.add(f);
            }
        }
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
