package dev.recognitor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.recognitor.comum.Executor;
import dev.recognitor.comum.ProcessoExecutor;
import dev.recognitor.lancador.Aprovacoes;
import dev.recognitor.lancador.Git;
import dev.recognitor.lancador.ImagemLocal;
import dev.recognitor.lancador.Lancador;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;

/**
 * De ponta a ponta, com a imagem de verdade (Docker e rede na montagem): mvn verify -Pdocker.
 * Os projetos de teste são gerados aqui, numa pasta temporária: segredo falso e dependência vulnerável nunca entram
 * no repositório (senão o próprio Recognitor se reprovaria).
 */
@Tag("docker")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class FluxoCompletoIntegracaoTest {

    static final Executor EX = new ProcessoExecutor();
    static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    static Path tmp;

    static Path dados() {
        return tmp.resolve("dados");
    }

    /** As imagens deste teste têm nome próprio, para nunca tocar na imagem que o dono usa. */
    static final String IMAGEM = "recognitor-teste";

    @AfterAll
    static void removerImagem() throws IOException {
        EX.rodar(List.of("docker", "rmi", "-f", IMAGEM + ":atual", IMAGEM + "-utilitarios:atual"), tmp,
                Duration.ofMinutes(2), null);
    }

    static void escrever(Path raiz, String rel, String conteudo) throws IOException {
        Path p = raiz.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, conteudo);
    }

    static String aleatorio(int n, String alfabeto) {
        SecureRandom r = new SecureRandom();
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < n; i++) {
            s.append(alfabeto.charAt(r.nextInt(alfabeto.length())));
        }
        return s.toString();
    }

    static void git(Path repo, String... args) throws IOException {
        List<String> cmd = new ArrayList<>(List.of("git", "-c", "user.name=t", "-c", "user.email=t@t"));
        cmd.addAll(List.of(args));
        assertEquals(0, EX.rodar(cmd, repo, Duration.ofSeconds(60), null).codigo());
    }

    static final String POM =
            """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <groupId>exemplo</groupId>
              <artifactId>exemplo</artifactId>
              <version>1</version>
              <properties>
                <maven.compiler.release>25</maven.compiler.release>
                <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
              </properties>
            </project>
            """;

    static int revisar(Path projeto, ByteArrayOutputStream mensagens) {
        Path jar = Path.of("target/recognitor.jar").toAbsolutePath();
        PrintStream out = new PrintStream(mensagens, true, StandardCharsets.UTF_8);
        return new Lancador(EX, dados(), out, new ImagemLocal(EX, dados(), jar, out, IMAGEM))
                .revisar(projeto, new Lancador.Opcoes("teste", false, null, false));
    }

    static Path pastaDoRelatorio(String saida) {
        String linha = saida.lines().filter(l -> l.startsWith("Relatório: ")).findFirst().orElseThrow();
        return Path.of(linha.substring("Relatório: ".length())).getParent();
    }

    @Test
    @Order(1)
    void projetoComProblemasReprovaComCadaUtilitario() throws IOException {
        Path p = Files.createDirectories(tmp.resolve("com problemas"));
        String alfanum = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
        String token = "ghp" + "_" + aleatorio(36, alfanum);
        String awsId = "AKIA" + aleatorio(16, "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567");
        String awsSegredo = aleatorio(40, alfanum + "+/");
        escrever(p, "pom.xml", POM);
        escrever(p, "requirements.txt", "PyYAML==5.3.1\nDjango==2.2.0\n");
        escrever(p, "config/app.properties", "github.token=" + token + "\naws_access_key_id=" + awsId
                + "\naws_secret_access_key=" + awsSegredo + "\n");
        escrever(p, "src/main/java/exemplo/Banco.java",
                """
                package exemplo;

                import java.sql.Connection;
                import java.sql.ResultSet;
                import java.sql.SQLException;
                import java.sql.Statement;

                public class Banco {
                    private int naoUsado;

                    public ResultSet buscar(Connection c, String nome) throws SQLException {
                        Statement stmt = c.createStatement();
                        String sql = "select * from usuarios where nome = '" + nome + "'";
                        return stmt.executeQuery(sql);
                    }

                    public int tamanho() {
                        String s = null;
                        return s.length();
                    }

                    public void ignorar() {
                        try {
                            Thread.sleep(1);
                        } catch (InterruptedException e) {
                        }
                    }

                    public String linhaComprida() {
                        return "esta linha passa de cento e vinte caracteres de propósito, para o Checkstyle reclamar dela, sem dúvida nenhuma, ok";
                    }
                }
                """);
        ByteArrayOutputStream m = new ByteArrayOutputStream();
        int codigo = revisar(p, m);
        String saida = m.toString(StandardCharsets.UTF_8);
        assertEquals(1, codigo, saida);
        Path pasta = pastaDoRelatorio(saida);
        JsonNode rel = JSON.readTree(pasta.resolve("relatorio.json").toFile());
        Set<String> utilitarios = new HashSet<>();
        boolean critica = false;
        for (JsonNode a : rel.path("novos")) {
            utilitarios.add(a.path("utilitario").asText());
            critica |= "trivy".equals(a.path("utilitario").asText()) && "critica".equals(a.path("severidade").asText());
        }
        assertTrue(utilitarios.containsAll(Set.of("semgrep", "pmd", "checkstyle", "spotbugs", "trivy", "trufflehog")),
                utilitarios + "\n" + saida + "\n" + rel.path("execucoes"));
        assertTrue(critica, "trivy sem crítica");
        try (Stream<Path> s = Files.walk(pasta)) {
            for (Path f : s.filter(Files::isRegularFile).toList()) {
                String c = Files.readString(f);
                assertFalse(c.contains(token) || c.contains(awsSegredo), "segredo vazou em " + f);
            }
        }
    }

    @Test
    @Order(2)
    void projetoLimpoAprova() throws IOException {
        Path p = Files.createDirectories(tmp.resolve("limpo"));
        git(p, "init", "-q", "-b", "main");
        escrever(p, "pom.xml", POM);
        escrever(p, "src/main/java/exemplo/Soma.java",
                """
                package exemplo;

                /** Uma conta simples. */
                public final class Soma {

                    private Soma() {
                        // só métodos estáticos
                    }

                    /** Soma dois números. */
                    public static int somar(int a, int b) {
                        return a + b;
                    }
                }
                """);
        git(p, "add", "-A");
        ByteArrayOutputStream m = new ByteArrayOutputStream();
        int codigo = revisar(p, m);
        String saida = m.toString(StandardCharsets.UTF_8);
        assertEquals(0, codigo, saida + "\n" + Files.readString(pastaDoRelatorio(saida).resolve("relatorio.md")));
        assertTrue(new Aprovacoes(dados()).existe(p, new Git(EX).arvoreDoIndex(p)));
    }

    @Test
    @Order(3)
    void segredoApagadoMasNoHistoricoNaoPublicadoReprova() throws IOException {
        Path p = Files.createDirectories(tmp.resolve("historico"));
        git(p, "init", "-q", "-b", "main");
        String alfanum = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
        String token = "ghp" + "_" + aleatorio(36, alfanum);
        escrever(p, "antigo.properties", "github.token=" + token + "\n");
        escrever(p, "LEIAME.md", "projeto\n");
        git(p, "add", "-A");
        git(p, "commit", "-q", "--no-verify", "-m", "com segredo");
        git(p, "rm", "-q", "antigo.properties");
        ByteArrayOutputStream m = new ByteArrayOutputStream();
        int codigo = revisar(p, m);
        String saida = m.toString(StandardCharsets.UTF_8);
        JsonNode rel = JSON.readTree(pastaDoRelatorio(saida).resolve("relatorio.json").toFile());
        for (JsonNode e : rel.path("execucoes")) {
            if ("trufflehog".equals(e.path("utilitario").asText())) {
                assertEquals("RODOU", e.path("estado").asText(), e.toString());
            }
        }
        assertEquals(1, codigo, saida);
        boolean achou = false;
        for (JsonNode a : rel.path("novos")) {
            achou |= "trufflehog".equals(a.path("utilitario").asText())
                    && "antigo.properties".equals(a.path("arquivo").asText());
        }
        assertTrue(achou, rel.path("novos").toString());
    }

    @Test
    @Order(4)
    void segredoEmPastaDeTesteReprovaPeloTrivy() throws IOException {
        Path p = Files.createDirectories(tmp.resolve("fixture"));
        git(p, "init", "-q", "-b", "main");
        String digitos = "0123456789";
        String alfanum = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
        String token = "xox" + "b-" + aleatorio(10, digitos) + "-" + aleatorio(10, digitos) + "-"
                + aleatorio(24, alfanum);
        escrever(p, "src/test/resources/fixture.properties", "slack.token=" + token + "\n");
        git(p, "add", "-A");
        ByteArrayOutputStream m = new ByteArrayOutputStream();
        int codigo = revisar(p, m);
        String saida = m.toString(StandardCharsets.UTF_8);
        JsonNode rel = JSON.readTree(pastaDoRelatorio(saida).resolve("relatorio.json").toFile());
        assertEquals(1, codigo, saida);
        boolean trivy = false;
        for (JsonNode a : rel.path("novos")) {
            trivy |= "trivy".equals(a.path("utilitario").asText()) && "segredo".equals(a.path("categoria").asText())
                    && a.path("arquivo").asText().endsWith("src/test/resources/fixture.properties");
        }
        assertTrue(trivy, "o Trivy não pode dispensar segredos em pastas de teste: " + rel.path("novos"));
    }

    @Test
    @Order(5)
    void worktreeAchaSegredoNoHistoricoDaBranchDele() throws IOException {
        Path principal = Files.createDirectories(tmp.resolve("principal"));
        git(principal, "init", "-q", "-b", "main");
        escrever(principal, "LEIAME.md", "projeto\n");
        git(principal, "add", "-A");
        git(principal, "commit", "-q", "--no-verify", "-m", "início");
        Path wt = tmp.resolve("worktree");
        git(principal, "worktree", "add", "-q", "-b", "outra", wt.toString());
        String alfanum = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
        escrever(wt, "antigo.properties", "github.token=" + "ghp" + "_" + aleatorio(36, alfanum) + "\n");
        git(wt, "add", "-A");
        git(wt, "commit", "-q", "--no-verify", "-m", "com segredo só na branch do worktree");
        git(wt, "rm", "-q", "antigo.properties");
        ByteArrayOutputStream m = new ByteArrayOutputStream();
        int codigo = revisar(wt, m);
        String saida = m.toString(StandardCharsets.UTF_8);
        JsonNode rel = JSON.readTree(pastaDoRelatorio(saida).resolve("relatorio.json").toFile());
        for (JsonNode e : rel.path("execucoes")) {
            if ("trufflehog".equals(e.path("utilitario").asText())) {
                assertEquals("RODOU", e.path("estado").asText(), e.toString());
            }
        }
        assertEquals(1, codigo, saida);
        boolean achou = false;
        for (JsonNode a : rel.path("novos")) {
            achou |= "trufflehog".equals(a.path("utilitario").asText())
                    && "antigo.properties".equals(a.path("arquivo").asText());
        }
        assertTrue(achou, rel.path("novos").toString());
    }
}
