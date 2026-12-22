package dev.recognitor.correcao;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recognitor.comum.Executor;
import dev.recognitor.comum.Saida;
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

    /** Quem revisa de novo no meio e no fim da correção com os antigos; devolve a pasta do relatório novo. */
    @FunctionalInterface
    public interface Revisor {

        /** Revisa o conteúdo preparado do projeto. */
        Path revisar(Path projeto) throws IOException;
    }

    private final Executor ex;
    private final Path dados;
    private final IaLocal ia;

    /** Cria a correção. */
    public Correcao(Executor ex, Path dados, IaLocal ia) {
        this.ex = ex;
        this.dados = dados;
        this.ia = ia;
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
                    + " base). Mexa só nos arquivos deste lote; mude outro arquivo só para acompanhar algo que você"
                    + " renomeou.\n");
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
    public int executar(Path projeto, Agente agente, Path pastaRelatorio, String origem) throws IOException {
        Path p = projeto.toAbsolutePath().normalize();
        JsonNode rel = JSON.readTree(pastaRelatorio.resolve("relatorio.json").toFile());
        Historico h = new Historico(dados, Lancador.nomeDoProjeto(p));
        if (achadosParaCorrigir(rel).isEmpty() && rel.path("motivos").isEmpty()) {
            h.registrar("correcao", origem, JSON.createObjectNode().put("agente", agente.id())
                    .put("relatorio", pastaRelatorio.toString()).put("resultado", "nada_a_corrigir"));
            return NADA_A_CORRIGIR;
        }
        return rodarLote(p, agente, tarefa(rel), pastaRelatorio, origem, h, "");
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
                    "-lote-" + (i + 1));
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
            Path fim = revisor.revisar(p);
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
        git(p, "add", "-u");
        saida.println("revisão nova depois da passada mecânica");
        return revisor.revisar(p);
    }

    /** Roda o agente com uma tarefa, confere as travas e prepara o que ele mudou. Códigos como {@link #executar}. */
    private int rodarLote(Path p, Agente agente, String tarefa, Path pastaRelatorio, String origem, Historico h,
            String sufixo) throws IOException {
        final String headAntes = git(p, "rev-parse", "HEAD");
        final String diffAntes = Leitores.sha256(git(p, "diff", "HEAD", "--binary"));
        final List<String> protegidosAntes = impressoes(p);
        final Set<String> novosAntes = new HashSet<>(linhas(git(p, "ls-files", "--others", "--exclude-standard")));
        Path log = pastaRelatorio.resolve("correcao-" + agente.id() + sufixo + ".log");
        Instant inicio = Instant.now();
        Executor.Resultado r = ex.rodar(agente.comando(tarefa, agente == Agente.LOCAL ? ia : null), p, PRAZO,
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
