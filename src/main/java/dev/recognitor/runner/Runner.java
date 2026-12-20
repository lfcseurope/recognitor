package dev.recognitor.runner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recognitor.comum.Caminhos;
import dev.recognitor.comum.Executor;
import dev.recognitor.nucleo.Achado;
import dev.recognitor.nucleo.Config;
import dev.recognitor.nucleo.Execucao;
import dev.recognitor.nucleo.FalsoPositivo;
import dev.recognitor.nucleo.Leitores;
import dev.recognitor.nucleo.LinhaDeBase;
import dev.recognitor.nucleo.Regua;
import dev.recognitor.nucleo.Relatorio;
import dev.recognitor.nucleo.Utilitario;
import dev.recognitor.nucleo.Veredito;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/** O runner: roda dentro do container, sem rede, e produz o relatório e o veredito. */
public final class Runner {

    /** Prazo de cada utilitário. */
    static final Duration PRAZO_UTILITARIO = Duration.ofMinutes(20);
    /** Prazo da revisão inteira. */
    static final Duration PRAZO_TOTAL = Duration.ofMinutes(60);
    /** Código de saída para erro do próprio Recognitor. */
    public static final int ERRO = 3;

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * As opções do runner.
     *
     * @param projeto o projeto exportado, só leitura
     * @param saida onde ficam o relatório e os brutos
     * @param m2 o cache do Maven do host, só leitura (o settings-offline.xml aponta para ele)
     * @param repoGit a pasta que contém o .git do projeto (só leitura); null se não houver git
     * @param baseHistorico de onde o TruffleHog começa no histórico; vazio varre tudo
     * @param solicitante quem pediu a revisão
     * @param projetoNome o nome do projeto para o relatório
     * @param arvore o hash da árvore analisada
     * @param opt a pasta do Recognitor na imagem
     * @param respeitarSupressoes se o Semgrep respeita os comentários nosemgrep (padrão: não)
     */
    public record Opcoes(Path projeto, Path saida, Path m2, Path repoGit, String baseHistorico, String solicitante,
            String projetoNome, String arvore, Path opt, boolean respeitarSupressoes) {
    }

    private final Opcoes opcoes;
    private final Executor ex;
    private final Instant inicio = Instant.now();
    private final List<Execucao> execucoes = new ArrayList<>();
    private final List<Achado> achados = new ArrayList<>();
    private JsonNode versoes;
    private Path copia;

    private Runner(Opcoes o, Executor ex) {
        this.opcoes = o;
        this.ex = ex;
    }

    /**
     * Roda a revisão.
     *
     * @return o código de saída: 0 aprovado, 1 reprovado, 2 incompleto, 3 erro do Recognitor
     */
    public static int executar(Opcoes o, Executor ex) {
        try {
            return new Runner(o, ex).rodar();
        } catch (IOException | UncheckedIOException | IllegalArgumentException e) {
            System.err.println("Recognitor: erro no runner: " + e.getMessage());
            return ERRO;
        }
    }

    private int rodar() throws IOException {
        copia = Files.createTempDirectory("recognitor-copia");
        try {
            Path brutos = Files.createDirectories(opcoes.saida().resolve("brutos"));
            Config c = Config.ler(opcoes.projeto());
            copiar(opcoes.projeto(), copia, c.ignorar());
            versoes = lerVersoes();
            boolean java = CompilacaoJava.temJava(copia);
            for (Utilitario u : Utilitario.values()) {
                if (u.soJava() && !java) {
                    registrar(u, Execucao.Estado.NAO_SE_APLICA, "o projeto não tem Java", Duration.ZERO);
                } else if (u == Utilitario.SPOTBUGS) {
                    spotbugs(brutos);
                } else if (u == Utilitario.TRUFFLEHOG) {
                    trufflehog();
                } else {
                    simples(u, c, brutos.resolve(u.id() + (u == Utilitario.CHECKSTYLE ? ".xml" : ".json")));
                }
            }
            return julgar(c);
        } finally {
            apagar(copia);
        }
    }

    private void simples(Utilitario u, Config c, Path bruto) throws IOException {
        Instant t = Instant.now();
        Duration prazo = prazo();
        if (prazo.isZero()) {
            registrar(u, Execucao.Estado.FALHOU, "tempo total de 60 minutos esgotado", Duration.ZERO);
            return;
        }
        List<String> comando = Comandos.de(u, copia, c, opcoes.opt(), opcoes.respeitarSupressoes());
        Executor.Resultado r = ex.rodar(comando, copia, prazo, bruto);
        if (verificar(u, r, t)) {
            ler(u, Files.readString(bruto, StandardCharsets.UTF_8), t);
        }
    }

    private void trufflehog() throws IOException {
        Instant t = Instant.now();
        Path fs = Files.createTempFile("recognitor-th", ".jsonl");
        Path git = Files.createTempFile("recognitor-thg", ".jsonl");
        try {
            List<String> cmd = Comandos.de(Utilitario.TRUFFLEHOG, copia, Config.padrao(), opcoes.opt());
            Executor.Resultado r = ex.rodar(cmd, copia, prazo(), fs);
            if (!verificar(Utilitario.TRUFFLEHOG, r, t)) {
                return;
            }
            String saida = Files.readString(fs, StandardCharsets.UTF_8);
            if (opcoes.repoGit() != null) {
                r = ex.rodar(Comandos.trufflehogGit(opcoes.repoGit(), opcoes.baseHistorico()), copia, prazo(), git);
                if (!verificar(Utilitario.TRUFFLEHOG, r, t)) {
                    return;
                }
                saida = saida + "\n" + Files.readString(git, StandardCharsets.UTF_8);
            }
            ler(Utilitario.TRUFFLEHOG, saida, t);
        } finally {
            Files.deleteIfExists(fs);
            Files.deleteIfExists(git);
        }
    }

    private void spotbugs(Path brutos) throws IOException {
        Instant t = Instant.now();
        List<Path> poms = CompilacaoJava.pomsDeTopo(copia);
        if (poms.isEmpty()) {
            registrar(Utilitario.SPOTBUGS, Execucao.Estado.NAO_SE_APLICA, "sem pom.xml para compilar", Duration.ZERO);
            return;
        }
        for (Path pom : poms) {
            Executor.Resultado r = ex.rodar(Comandos.maven(opcoes.opt()), pom, prazo(), null);
            if (r.estourou() || r.codigo() != 0) {
                String erro = r.stderrFim();
                String motivo = erro.contains("offline") || erro.contains("Could not resolve")
                        || erro.contains("Could not find artifact")
                        ? "dependência fora do cache" : "não compilou";
                motivo += ": " + ultimoErro(erro);
                registrar(Utilitario.SPOTBUGS, Execucao.Estado.FALHOU, motivo, Duration.between(t, Instant.now()));
                return;
            }
        }
        List<Path> classes = CompilacaoJava.classes(copia);
        if (classes.isEmpty()) {
            registrar(Utilitario.SPOTBUGS, Execucao.Estado.NAO_SE_APLICA, "nenhuma classe compilada", Duration.ZERO);
            return;
        }
        Path bruto = brutos.resolve("spotbugs.xml");
        Executor.Resultado r = ex.rodar(Comandos.spotbugs(classes, CompilacaoJava.fontes(copia), bruto), copia,
                prazo(), null);
        if (verificar(Utilitario.SPOTBUGS, r, t)) {
            ler(Utilitario.SPOTBUGS, Files.exists(bruto) ? Files.readString(bruto, StandardCharsets.UTF_8) : "", t);
        }
    }

    private boolean verificar(Utilitario u, Executor.Resultado r, Instant t) {
        if (r.estourou()) {
            registrar(u, Execucao.Estado.FALHOU, "passou de 20 minutos (ou do tempo total)",
                    Duration.between(t, Instant.now()));
            return false;
        }
        if (!Comandos.saidaOk(u, r.codigo())) {
            registrar(u, Execucao.Estado.FALHOU, "saiu com código " + r.codigo() + ": " + r.stderrFim().strip(),
                    Duration.between(t, Instant.now()));
            return false;
        }
        return true;
    }

    private void ler(Utilitario u, String saida, Instant t) {
        try {
            Leitores.ler(u, saida).forEach(a -> achados.add(normalizar(a)));
            registrar(u, Execucao.Estado.RODOU, "", Duration.between(t, Instant.now()));
        } catch (IllegalArgumentException e) {
            registrar(u, Execucao.Estado.FALHOU, e.getMessage(), Duration.between(t, Instant.now()));
        }
    }

    /** Caminho relativo ao projeto e, quando o utilitário não deu, o trecho lido do arquivo (nunca de segredos). */
    private Achado normalizar(Achado a) {
        String prefixo = copia.toString() + "/";
        String arquivo = a.arquivo().startsWith(prefixo) ? a.arquivo().substring(prefixo.length()) : a.arquivo();
        if (a.utilitario() == Utilitario.SPOTBUGS && !Files.isRegularFile(copia.resolve(arquivo))) {
            arquivo = fonteSpotbugs(arquivo);
        }
        String trecho = a.trecho();
        if (trecho.isEmpty() && a.linha() > 0 && !"segredo".equals(a.categoria())) {
            trecho = linhaDoArquivo(copia.resolve(arquivo), a.linha());
        }
        return a.com(arquivo, trecho);
    }

    private String fonteSpotbugs(String arquivo) {
        try {
            for (Path f : CompilacaoJava.fontes(copia)) {
                for (Path p = Path.of(arquivo); p != null; p = p.getNameCount() > 1 ? p.subpath(1, p.getNameCount())
                        : null) {
                    if (Files.isRegularFile(f.resolve(p))) {
                        return copia.relativize(f.resolve(p)).toString();
                    }
                }
            }
        } catch (IOException e) {
            return arquivo;
        }
        return arquivo;
    }

    private static String linhaDoArquivo(Path arquivo, int linha) {
        if (!Files.isRegularFile(arquivo)) {
            return "";
        }
        try (Stream<String> linhas = Files.lines(arquivo, StandardCharsets.UTF_8)) {
            return linhas.skip(linha - 1L).findFirst().orElse("");
        } catch (IOException | UncheckedIOException e) {
            return "";
        }
    }

    private int julgar(Config c) throws IOException {
        LinhaDeBase base = LinhaDeBase.ler(opcoes.projeto().resolve(LinhaDeBase.CAMINHO));
        achados.removeIf(base::ehImpressaoPropria);
        LinhaDeBase.Separacao s = base.separar(achados);
        Veredito v = Regua.julgar(s.novos(), achados, execucoes, c);
        List<Achado> aceitos = achados.stream().filter(a -> "segredo".equals(a.categoria())
                && c.falsosPositivos().stream().map(FalsoPositivo::hash).anyMatch(h -> h.equals(a.hashSegredo())))
                .toList();
        Relatorio.Cabecalho cab = new Relatorio.Cabecalho(opcoes.projetoNome(), opcoes.arvore(), inicio,
                opcoes.solicitante(), false, opcoes.respeitarSupressoes(), c.descricaoDaGravidade());
        List<Achado> excecoes = s.novos().stream().filter(a -> Regua.excecaoAceita(a, c)).toList();
        Relatorio.escrever(opcoes.saida(), cab, v, execucoes, s, aceitos, excecoes);
        ObjectNode vj = JSON.createObjectNode().put("estado", v.estado().name()).put("codigo", v.codigoSaida());
        Files.writeString(opcoes.saida().resolve("veredito.json"), vj.toString() + "\n");
        return v.codigoSaida();
    }

    private void registrar(Utilitario u, Execucao.Estado estado, String motivo, Duration d) {
        execucoes.add(new Execucao(u, estado, motivo, d, versoes == null ? "" : versoes.path(u.id()).asText("")));
    }

    private Duration prazo() {
        Duration restante = PRAZO_TOTAL.minus(Duration.between(inicio, Instant.now()));
        if (restante.isNegative() || restante.isZero()) {
            return Duration.ZERO;
        }
        return restante.compareTo(PRAZO_UTILITARIO) < 0 ? restante : PRAZO_UTILITARIO;
    }

    private JsonNode lerVersoes() throws IOException {
        Path f = opcoes.opt().resolve("versoes.json");
        return Files.isRegularFile(f) ? JSON.readTree(f.toFile()) : JSON.createObjectNode();
    }

    /**
     * Copia o projeto sem as pastas ignoradas e sem links simbólicos (que poderiam apontar para fora). Cada item de
     * ignorar é um nome de pasta (vale em qualquer lugar, como node_modules) ou um caminho relativo à raiz do projeto
     * (vale só ali, como app/static/console).
     */
    static void copiar(Path de, Path para, List<String> ignorar) throws IOException {
        Files.walkFileTree(de, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                String relativo = de.relativize(dir).toString().replace('\\', '/');
                if (!dir.equals(de) && (ignorar.contains(Caminhos.nomeOuVazio(dir)) || ignorar.contains(relativo))) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                Files.createDirectories(para.resolve(de.relativize(dir).toString()));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (attrs.isRegularFile()) {
                    Files.copy(file, para.resolve(de.relativize(file).toString()));
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void apagar(Path dir) throws IOException {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path p : s.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    /** A primeira linha de erro do Maven (ou a última linha), curta o bastante para o relatório. */
    static String ultimoErro(String stderr) {
        List<String> linhas = stderr.lines().map(String::strip).filter(l -> !l.isEmpty()).toList();
        String escolhida = linhas.isEmpty() ? "sem mensagem" : linhas.getLast();
        for (String l : linhas) {
            if (l.startsWith("[ERROR]") && !l.startsWith("[ERROR] -> ") && !"[ERROR]".equals(l)) {
                escolhida = l;
                break;
            }
        }
        return escolhida.length() > 300 ? escolhida.substring(0, 300) + "…" : escolhida;
    }
}
