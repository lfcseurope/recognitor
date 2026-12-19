package dev.recognitor.lancador;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.recognitor.comum.Executor;
import dev.recognitor.comum.ProcessoExecutor;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/** O lançador no host: exporta o que vai ser commitado, monta a imagem, roda o runner e mostra o resumo. */
public final class Lancador {

    /** Código de saída para erro do próprio Recognitor. */
    public static final int ERRO = 3;

    private static final Duration PRAZO_BUILD = Duration.ofMinutes(40);
    private static final Duration PRAZO_RUN = Duration.ofMinutes(65);
    private static final Duration VALIDADE_IMAGEM = Duration.ofHours(24);
    private static final DateTimeFormatter PASTA = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm");
    private static final DateTimeFormatter CARIMBO = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final DateTimeFormatter TELA = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * As opções da revisão.
     *
     * @param solicitante quem pediu (dono, claude-code, tantum…)
     * @param reusar aproveita a última imagem de menos de 24 horas
     * @param commit analisa um commit existente em vez do que está preparado; null para o preparado
     * @param respeitarSupressoes se o Semgrep respeita os comentários nosemgrep (padrão: não)
     */
    public record Opcoes(String solicitante, boolean reusar, String commit, boolean respeitarSupressoes) {
    }

    /** Quem acompanha a revisão (o servidor MCP). */
    public interface Progresso {

        /** Nenhum acompanhamento. */
        Progresso NENHUM = new Progresso() {
        };

        /** A fase mudou: montando ou analisando. */
        default void fase(String fase) {
            // sem acompanhamento, nada a fazer
        }

        /** A pasta do relatório foi criada. */
        default void saida(Path pasta) {
            // sem acompanhamento, nada a fazer
        }
    }

    private final Executor ex;
    private final Path dados;
    private final Path jar;
    private final PrintStream out;
    private final Git git;

    /**
     * Cria o lançador.
     *
     * @param ex quem roda git, tar e docker
     * @param dados a pasta de dados (relatórios, aprovações, trava)
     * @param jar o jar do Recognitor que vai para dentro da imagem
     * @param out onde sai o resumo
     */
    public Lancador(Executor ex, Path dados, Path jar, PrintStream out) {
        this.ex = ex;
        this.dados = dados;
        this.jar = jar;
        this.out = out;
        this.git = new Git(ex);
    }

    /** O lançador de verdade. */
    public static Lancador padrao() {
        return new Lancador(new ProcessoExecutor(), pastaDeDados(), Imagem.jarAtual(), System.out);
    }

    /** ~/.local/share/recognitor, ou a pasta da variável RECOGNITOR_DADOS. */
    public static Path pastaDeDados() {
        String env = System.getenv("RECOGNITOR_DADOS");
        if (env != null && !env.isBlank()) {
            return Path.of(env);
        }
        return Path.of(System.getProperty("user.home"), ".local", "share", "recognitor");
    }

    /** A pasta de dados deste lançador. */
    public Path dados() {
        return dados;
    }

    /**
     * Revisa o projeto.
     *
     * @return 0 aprovado, 1 reprovado, 2 incompleto, 3 erro do Recognitor
     */
    public int revisar(Path projeto, Opcoes o) {
        return revisar(projeto, o, Progresso.NENHUM);
    }

    /** Revisa o projeto, avisando o progresso. */
    public int revisar(Path projeto, Opcoes o, Progresso progresso) {
        this.progresso = progresso;
        this.origem = o.solicitante();
        this.respeitarSupressoes = o.respeitarSupressoes();
        Path p = projeto.toAbsolutePath().normalize();
        String nome = nomeDoProjeto(p);
        try (TravaUnica _ = TravaUnica.adquirir(dados, nome)) {
            return revisarComTrava(p, nome, o);
        } catch (OcupadoException e) {
            out.println("Recognitor: já há uma revisão em andamento: " + e.getMessage());
            return ERRO;
        } catch (IOException | UncheckedIOException | IllegalArgumentException e) {
            out.println("Recognitor: erro: " + e.getMessage());
            return ERRO;
        }
    }

    private int revisarComTrava(Path p, String nome, Opcoes o) throws IOException {
        List<Path> temporarios = new ArrayList<>();
        try {
            Alvo alvo = prepararAlvo(p, o, temporarios);
            if (alvo == null) {
                return ERRO;
            }
            Projetos.registrar(dados, nome, p);
            Path saida = novaPastaDeSaida(nome);
            progresso.saida(saida);
            progresso.fase("montando");
            Path contexto = Files.createTempDirectory("recognitor-contexto");
            temporarios.add(contexto);
            String tag = imagem(o, contexto);
            if (tag == null) {
                return ERRO;
            }
            boolean reusada = !tag.equals(tagNova);
            try {
                Path m2 = Path.of(System.getProperty("user.home"), ".m2", "repository");
                Docker.Run run = new Docker.Run(tag, alvo.pasta(), Files.isDirectory(m2) ? m2 : null, alvo.pastaGit(),
                        alvo.base(), saida, usuario(), o.solicitante(), nome, alvo.arvore(),
                        o.respeitarSupressoes());
                progresso.fase("analisando");
                Executor.Resultado r = ex.rodar(Docker.comandoRun(run), p, PRAZO_RUN, null);
                return resultado(p, saida, alvo.arvore(), r, reusada);
            } finally {
                if (!o.reusar()) {
                    ex.rodar(List.of("docker", "rmi", "-f", tag), p, Duration.ofMinutes(2), null);
                }
            }
        } finally {
            for (Path t : temporarios) {
                apagar(t);
            }
        }
    }

    /** O que vai para o container. */
    record Alvo(Path pasta, String arvore, Path pastaGit, String base) {
    }

    private Alvo prepararAlvo(Path p, Opcoes o, List<Path> temporarios) throws IOException {
        var raiz = git.raiz(p);
        if (raiz.isEmpty()) {
            out.println("Recognitor: aviso: projeto sem git; analisando a pasta como está");
            return new Alvo(p, "sem-git", null, "");
        }
        if (!raiz.get().toRealPath().equals(p.toRealPath())) {
            out.println("Recognitor: rode na raiz do repositório: " + raiz.get());
            return null;
        }
        String arvore = o.commit() == null ? git.arvoreDoIndex(p) : git.arvoreDoCommit(p, o.commit());
        Path export = Files.createTempDirectory("recognitor-export");
        temporarios.add(export);
        git.exportar(p, arvore, export);
        if (!git.temCommits(p)) {
            return new Alvo(export, arvore, null, "");
        }
        return new Alvo(export, arvore, git.pastaGit(p), git.baseDoHistorico(p).orElse(""));
    }

    private String tagNova;
    private String origem = "cli";
    private boolean respeitarSupressoes;
    private Progresso progresso = Progresso.NENHUM;

    private String imagem(Opcoes o, Path contexto) throws IOException {
        tagNova = "recognitor:" + LocalDateTime.now().format(CARIMBO);
        Path ultima = dados.resolve("ultima-imagem");
        if (o.reusar() && Files.isRegularFile(ultima)) {
            String[] partes = Files.readString(ultima, StandardCharsets.UTF_8).strip().split(" ");
            boolean recente = partes.length == 3
                    && Instant.parse(partes[1]).isAfter(Instant.now().minus(VALIDADE_IMAGEM))
                    && partes[2].equals(Imagem.hashDoJar(jar));
            if (!recente) {
                out.println("Recognitor: a imagem guardada é antiga ou tem outro Recognitor dentro; montando de novo");
            }
            if (recente && ex.rodar(List.of("docker", "image", "inspect", partes[0]), contexto, Duration.ofMinutes(1),
                    null).codigo() == 0) {
                return partes[0];
            }
        }
        Imagem.prepararContexto(jar, contexto);
        out.println("Recognitor: montando a imagem com a última versão dos utilitários (leva alguns minutos)…");
        Executor.Resultado r = ex.rodar(Imagem.comandoBuild(tagNova, contexto), contexto, PRAZO_BUILD, null);
        if (r.estourou() || r.codigo() != 0) {
            out.println("Recognitor: a imagem não montou: " + r.stderrFim().strip());
            return null;
        }
        if (o.reusar()) {
            Files.writeString(ultima, tagNova + " " + Instant.now() + " " + Imagem.hashDoJar(jar) + "\n");
        }
        return tagNova;
    }

    private int resultado(Path p, Path saida, String arvore, Executor.Resultado r, boolean reusada)
            throws IOException {
        Path veredito = saida.resolve("veredito.json");
        if (r.estourou() || !Files.isRegularFile(veredito)) {
            out.println("Recognitor: o runner não terminou (código " + r.codigo() + "): " + r.stderrFim().strip());
            return ERRO;
        }
        int codigo = JSON.readTree(veredito.toFile()).path("codigo").asInt(ERRO);
        JsonNode v = JSON.readTree(veredito.toFile());
        new Historico(dados, nomeDoProjeto(p)).registrar("revisao", origem, JSON.createObjectNode()
                .put("arvore", arvore).put("veredito", v.path("estado").asText()).put("codigo", codigo)
                .put("relatorio", saida.resolve("relatorio.md").toString())
                .put("supressoes_respeitadas", respeitarSupressoes));
        if (codigo == 0 && !"sem-git".equals(arvore)) {
            new Aprovacoes(dados).gravar(p, arvore, saida.resolve("relatorio.md"));
        }
        resumo(p, saida, reusada);
        return codigo;
    }

    private void resumo(Path p, Path saida, boolean reusada) throws IOException {
        JsonNode rel = JSON.readTree(saida.resolve("relatorio.json").toFile());
        out.println("Recognitor — " + p + " — " + LocalDateTime.now().format(TELA));
        List<String> versoes = new ArrayList<>();
        rel.path("execucoes").forEach(e -> versoes.add(e.path("utilitario").asText() + " "
                + e.path("versao").asText()));
        out.println("Utilitários: " + String.join(" · ", versoes));
        if (reusada) {
            out.println("Atenção: imagem reusada; os utilitários podem não estar na última versão");
        }
        out.println("Veredito: " + rel.path("veredito").asText());
        Map<String, Integer> porSeveridade = new TreeMap<>();
        int segredos = 0;
        for (JsonNode a : rel.path("novos")) {
            porSeveridade.merge(a.path("severidade").asText(), 1, Integer::sum);
            if ("segredo".equals(a.path("categoria").asText())) {
                segredos++;
            }
        }
        out.println("  novos: " + rel.path("novos").size() + " " + porSeveridade + ", " + segredos + " segredos");
        int antigos = 0;
        for (JsonNode n : rel.path("antigos_por_utilitario")) {
            antigos += n.asInt();
        }
        out.println("  antigos (linha de base): " + antigos);
        rel.path("motivos").forEach(m -> out.println("  - " + m.asText()));
        out.println("Relatório: " + saida.resolve("relatorio.md"));
    }

    private Path novaPastaDeSaida(String nome) throws IOException {
        Path base = dados.resolve(nome).resolve(LocalDateTime.now().format(PASTA));
        Path saida = base;
        for (int i = 2; Files.exists(saida); i++) {
            saida = base.resolveSibling(base.getFileName() + "-" + i);
        }
        return Files.createDirectories(saida);
    }

    private String usuario() throws IOException {
        Files.createDirectories(dados);
        return Files.getAttribute(dados, "unix:uid") + ":" + Files.getAttribute(dados, "unix:gid");
    }

    /** O nome do projeto: a pasta e a pasta acima dela, como "tantum-codigo". */
    public static String nomeDoProjeto(Path caminho) {
        Path p = caminho;
        try {
            p = Aprovacoes.identidade(caminho);
        } catch (IOException e) {
            p = caminho;
        }
        Path pai = p.getParent();
        String nome = (pai != null && pai.getFileName() != null ? pai.getFileName() + "-" : "") + p.getFileName();
        return nome.replaceAll("[^\\p{L}\\p{N}._-]+", "-");
    }

    private static void apagar(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path x : s.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(x);
            }
        }
    }
}
