package dev.recognitor.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.recognitor.comum.Executor;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** O runner, dentro do container, com um executor falso no lugar dos utilitários. */
class RunnerTest {

    @TempDir
    Path projeto;
    @TempDir
    Path saida;
    @TempDir
    Path opt;

    /** Um executor falso: devolve as amostras e registra o que foi pedido. */
    static final class Falso implements Executor {
        final List<List<String>> comandos = new ArrayList<>();
        final List<Path> dirs = new ArrayList<>();
        final Map<String, String> saidas;
        final Set<String> estouram = new HashSet<>();
        String stderrMaven = "";
        int codigoMaven;
        boolean viuNodeModules;

        Falso(Map<String, String> saidas) {
            this.saidas = saidas;
        }

        @Override
        public Resultado rodar(List<String> comando, Path dir, Duration prazo, Path stdout) throws IOException {
            comandos.add(comando);
            dirs.add(dir);
            String nome = comando.get(0);
            if ("mvn".equals(nome)) {
                return new Resultado(codigoMaven, false, stderrMaven);
            }
            if ("semgrep".equals(nome)) {
                viuNodeModules = Files.exists(Path.of(comando.get(comando.size() - 1)).resolve("node_modules"));
            }
            if (estouram.contains(nome)) {
                return new Resultado(-1, true, "");
            }
            String conteudo = saidas.getOrDefault(nome + (comando.contains("git") ? "-git" : ""), "");
            int i = comando.indexOf("-output");
            Path destino = i >= 0 ? Path.of(comando.get(i + 1)) : stdout;
            if (destino != null) {
                Files.writeString(destino, conteudo);
            }
            return new Resultado(0, false, "");
        }

        List<String> comandoDe(String nome, boolean git) {
            return comandos.stream().filter(c -> c.get(0).equals(nome) && c.contains("git") == git).findFirst()
                    .orElseThrow();
        }
    }

    static String amostra(String nome) throws IOException {
        try (InputStream in = RunnerTest.class.getResourceAsStream("/amostras/" + nome)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    Falso falsoVazio() {
        return new Falso(Map.of());
    }

    @BeforeEach
    void versoes() throws IOException {
        Files.writeString(opt.resolve("versoes.json"), "{\"semgrep\":\"1.99.0\",\"pmd\":\"7.9.0\"}");
    }

    Runner.Opcoes opcoes(Path repoGit, String base) {
        return new Runner.Opcoes(projeto, saida, Path.of("/m2ro"), repoGit, base, "teste", "proj", "abc", opt, false);
    }

    JsonNode relatorio() throws IOException {
        return new ObjectMapper().readTree(saida.resolve("relatorio.json").toFile());
    }

    String estado(String utilitario) throws IOException {
        for (JsonNode e : relatorio().path("execucoes")) {
            if (utilitario.equals(e.path("utilitario").asText())) {
                return e.path("estado").asText() + ": " + e.path("motivo").asText();
            }
        }
        return "ausente";
    }

    void escrever(String rel, String conteudo) throws IOException {
        Path p = projeto.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, conteudo);
    }

    @Test
    void projetoSemJavaPulaOsTresDeJava() throws IOException {
        escrever("app.py", "print(1)\n");
        Falso f = falsoVazio();
        assertEquals(0, Runner.executar(opcoes(null, ""), f));
        for (String u : List.of("checkstyle", "pmd", "spotbugs")) {
            assertTrue(estado(u).startsWith("NAO_SE_APLICA"), estado(u));
        }
        assertTrue(f.comandos.stream().noneMatch(c -> "mvn".equals(c.get(0)) || "pmd".equals(c.get(0))));
        assertTrue(estado("semgrep").startsWith("RODOU"));
    }

    @Test
    void compilacaoOfflineSemDependenciaDaIncompletoSoNoSpotbugs() throws IOException {
        escrever("pom.xml", "<project/>");
        escrever("src/main/java/A.java", "class A {}\n");
        Falso f = falsoVazio();
        f.codigoMaven = 1;
        f.stderrMaven = "[ERROR] Could not resolve dependencies for project x: offline";
        assertEquals(2, Runner.executar(opcoes(null, ""), f));
        assertTrue(estado("spotbugs").startsWith("FALHOU: dependência fora do cache: [ERROR] Could not resolve"),
                estado("spotbugs"));
        for (String u : List.of("semgrep", "trivy", "bearer", "trufflehog", "checkstyle", "pmd")) {
            assertTrue(estado(u).startsWith("RODOU"), u + " " + estado(u));
        }
    }

    @Test
    void ignorarPadraoNaoCopiaNodeModules() throws IOException {
        escrever("node_modules/lib/index.js", "x");
        escrever("index.js", "y");
        Falso f = falsoVazio();
        Runner.executar(opcoes(null, ""), f);
        assertFalse(f.viuNodeModules);
    }

    @Test
    void utilitarioQueEstouraPrazoFicaFalhou() throws IOException {
        escrever("index.js", "y");
        Falso f = falsoVazio();
        f.estouram.add("semgrep");
        assertEquals(2, Runner.executar(opcoes(null, ""), f));
        assertTrue(estado("semgrep").startsWith("FALHOU: passou de 20 minutos"), estado("semgrep"));
    }

    @Test
    void brutoDoTrufflehogNaoEhGravado() throws IOException {
        escrever("index.js", "y");
        Falso f = new Falso(Map.of("trufflehog", amostra("trufflehog-fs.jsonl"), "semgrep", amostra("semgrep.json")));
        assertEquals(1, Runner.executar(opcoes(null, ""), f));
        try (Stream<Path> s = Files.walk(saida)) {
            for (Path p : s.filter(Files::isRegularFile).toList()) {
                assertFalse(p.getFileName().toString().contains("trufflehog"), p.toString());
                assertFalse(Files.readString(p).contains("ghp_0123456789abcdefghij"), p.toString());
            }
        }
        assertTrue(Files.exists(saida.resolve("brutos/semgrep.json")));
    }

    @Test
    void pomsDeTopoSaoOsSemPomAcima() throws IOException {
        escrever("a/pom.xml", "<project/>");
        escrever("a/b/pom.xml", "<project/>");
        escrever("c/pom.xml", "<project/>");
        Falso f = falsoVazio();
        Runner.executar(opcoes(null, ""), f);
        Set<String> compilados = new HashSet<>();
        for (int i = 0; i < f.comandos.size(); i++) {
            if ("mvn".equals(f.comandos.get(i).get(0))) {
                compilados.add(f.dirs.get(i).getFileName().toString());
            }
        }
        assertEquals(Set.of("a", "c"), compilados);
    }

    @Test
    void trufflehogGitUsaBaseQuandoHaRepo() throws IOException {
        escrever("index.js", "y");
        Falso f = new Falso(Map.of("trufflehog-git", amostra("trufflehog-git.jsonl")));
        assertEquals(1, Runner.executar(opcoes(Path.of("/repo"), "origin/main"), f));
        List<String> git = f.comandoDe("trufflehog", true);
        assertTrue(git.contains("file:///repo"), git.toString());
        assertEquals("origin/main", git.get(git.indexOf("--since-commit") + 1));
        assertEquals("antigo/segredo.txt", relatorio().path("novos").get(0).path("arquivo").asText());
    }

    @Test
    void semBaseVarreHistoricoInteiro() throws IOException {
        escrever("index.js", "y");
        Falso f = falsoVazio();
        Runner.executar(opcoes(Path.of("/repo"), ""), f);
        assertFalse(f.comandoDe("trufflehog", true).contains("--since-commit"));
    }

    @Test
    void caminhosFicamRelativosTrechoVemDoArquivo() throws IOException {
        escrever("src/main/java/A.java", "l1\nl2\nl3\nl4\nl5\nl6\n   linha  sete   \n");
        escrever("pom.xml", "<project/>");
        String cs = amostra("checkstyle.xml").replace("/tmp/copia/", "@COPIA@/");
        Falso f = new Falso(Map.of());
        Executor comCopia = new Executor() {
            @Override
            public Resultado rodar(List<String> comando, Path dir, Duration prazo, Path stdout) throws IOException {
                if ("checkstyle".equals(comando.get(0))) {
                    String alvo = comando.get(comando.size() - 1);
                    Files.writeString(stdout, cs.replace("@COPIA@", alvo));
                    return new Resultado(1, false, "");
                }
                return f.rodar(comando, dir, prazo, stdout);
            }
        };
        assertEquals(1, Runner.executar(opcoes(null, ""), comCopia));
        JsonNode a = relatorio().path("novos").get(0);
        assertEquals("src/main/java/A.java", a.path("arquivo").asText());
        String proposta = Files.readString(saida.resolve("linha-de-base-proposta.json"));
        assertTrue(proposta.contains("src/main/java/A.java"), proposta);
    }

    @Test
    void vereditoJsonTemCodigo() throws IOException {
        escrever("index.js", "y");
        assertEquals(0, Runner.executar(opcoes(null, ""), falsoVazio()));
        JsonNode v = new ObjectMapper().readTree(saida.resolve("veredito.json").toFile());
        assertEquals("APROVADO", v.path("estado").asText());
        assertEquals(0, v.path("codigo").asInt());
        assertTrue(estado("semgrep").startsWith("RODOU"));
        assertEquals("1.99.0", relatorio().path("execucoes").get(0).path("versao").asText());
    }

    @Test
    void semgrepRodaComDisableNosemPorPadrao() throws IOException {
        escrever("index.js", "y");
        Falso f = falsoVazio();
        Runner.executar(opcoes(null, ""), f);
        assertTrue(f.comandoDe("semgrep", false).contains("--disable-nosem"));
    }

    @Test
    void respeitarSupressoesTiraDisableNosem() throws IOException {
        escrever("index.js", "y");
        Falso f = falsoVazio();
        Runner.Opcoes o = opcoes(null, "");
        Runner.executar(new Runner.Opcoes(o.projeto(), o.saida(), o.m2(), o.repoGit(), o.baseHistorico(),
                o.solicitante(), o.projetoNome(), o.arvore(), o.opt(), true), f);
        assertFalse(f.comandoDe("semgrep", false).contains("--disable-nosem"));
        assertTrue(relatorio().at("/cabecalho/supressoes_respeitadas").asBoolean());
    }

    @Test
    void trivyNaoDispensaSegredosEmPastaDeTeste() throws IOException {
        escrever("index.js", "y");
        Falso f = falsoVazio();
        Runner.executar(opcoes(null, ""), f);
        List<String> trivy = f.comandoDe("trivy", false);
        int i = trivy.indexOf("--secret-config");
        assertTrue(i > 0, trivy.toString());
        assertEquals(opt.resolve("trivy-secret.yaml").toString(), trivy.get(i + 1));
    }

    @Test
    void agregadorComModuloForaDoRepositorioNaoEscondeOsProjetos() throws IOException {
        escrever("pom.xml", "<project><modules><module>../fora</module></modules></project>");
        escrever("x/pom.xml", "<project><modules><module>m</module></modules></project>");
        escrever("x/m/pom.xml", "<project/>");
        escrever("y/pom.xml", "<project/>");
        Falso f = falsoVazio();
        Runner.executar(opcoes(null, ""), f);
        Set<String> compilados = new HashSet<>();
        for (int i = 0; i < f.comandos.size(); i++) {
            if ("mvn".equals(f.comandos.get(i).get(0))) {
                compilados.add(f.dirs.get(i).getFileName().toString());
            }
        }
        assertEquals(Set.of("x", "y"), compilados);
    }

    @Test
    void falhaDeCompilacaoMostraErroDoMaven() throws IOException {
        escrever("c/pom.xml", "<project/>");
        Falso f = falsoVazio();
        f.codigoMaven = 1;
        f.stderrMaven = "[INFO] x\n[ERROR] Failed to execute goal: símbolo não encontrado em A.java\n";
        Runner.executar(opcoes(null, ""), f);
        String motivo = "";
        for (JsonNode e : relatorio().path("execucoes")) {
            if ("spotbugs".equals(e.path("utilitario").asText())) {
                motivo = e.path("motivo").asText();
            }
        }
        assertTrue(motivo.startsWith("não compilou") && motivo.contains("símbolo não encontrado em A.java"), motivo);
    }

    @Test
    void ignorarAceitaNomeDePastaOuCaminhoRelativo(@TempDir Path destino) throws IOException {
        Path gerado = Files.createDirectories(projeto.resolve("app/static/console"));
        Files.writeString(gerado.resolve("index-abc.js"), "x");
        Path outra = Files.createDirectories(projeto.resolve("web/console"));
        Files.writeString(outra.resolve("Console.tsx"), "y");
        Files.createDirectories(projeto.resolve("node_modules/pacote"));
        Files.writeString(projeto.resolve("node_modules/pacote/index.js"), "z");
        Runner.copiar(projeto, destino, List.of("node_modules", "app/static/console"));
        assertFalse(Files.exists(destino.resolve("app/static/console/index-abc.js")), "o caminho ignorado sumiu");
        assertTrue(Files.exists(destino.resolve("web/console/Console.tsx")), "outra pasta console continua");
        assertFalse(Files.exists(destino.resolve("node_modules")), "o nome solto continua valendo");
    }
}
