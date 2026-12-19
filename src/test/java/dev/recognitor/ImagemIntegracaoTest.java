package dev.recognitor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.recognitor.comum.Executor;
import dev.recognitor.comum.ProcessoExecutor;
import dev.recognitor.lancador.Imagem;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Monta a imagem de verdade (precisa de Docker e de rede): mvn verify -Pdocker. */
@Tag("docker")
class ImagemIntegracaoTest {

    static final String TAG = "recognitor-teste-imagem:atual";
    static final String BASE = "recognitor-teste-imagem-utilitarios:atual";
    static final Executor EX = new ProcessoExecutor();
    static Executor.Resultado build;

    @TempDir
    static Path contexto;

    @BeforeAll
    static void montar() throws Exception {
        Path utilitarios = Files.createDirectories(contexto.resolve("utilitarios"));
        Path revisao = Files.createDirectories(contexto.resolve("revisao"));
        Imagem.prepararContextoUtilitarios(utilitarios);
        Imagem.prepararContextoRevisao(Path.of("target/recognitor.jar"), revisao);
        long t = System.nanoTime();
        build = EX.rodar(Imagem.comandoBuild(BASE, utilitarios), contexto, Duration.ofMinutes(40), null);
        if (build.codigo() == 0) {
            build = EX.rodar(Imagem.comandoBuildRevisao(TAG, BASE, revisao), contexto, Duration.ofMinutes(5), null);
        }
        System.out.println("[ImagemIntegracaoTest] construção levou " + (System.nanoTime() - t) / 1_000_000_000 + " s");
    }

    @AfterAll
    static void remover() throws Exception {
        EX.rodar(List.of("docker", "rmi", "-f", TAG, BASE), contexto, Duration.ofMinutes(2), null);
    }

    static String rodar(Path saida, String... args) throws Exception {
        List<String> cmd = new java.util.ArrayList<>(List.of("docker", "run", "--rm", "--network", "none"));
        cmd.addAll(List.of(args));
        Executor.Resultado r = EX.rodar(cmd, contexto, Duration.ofMinutes(10), saida);
        assertEquals(0, r.codigo(), r.stderrFim());
        return Files.readString(saida);
    }

    @Test
    void constroiComOsSeteUtilitarios(@TempDir Path tmp) throws Exception {
        assertEquals(0, build.codigo(), build.stderrFim());
        String saida = rodar(tmp.resolve("v.json"), TAG, "runner", "--versoes");
        JsonNode v = new ObjectMapper().readTree(saida);
        for (String u : List.of("semgrep", "trivy", "bearer", "trufflehog", "checkstyle", "pmd", "spotbugs")) {
            assertTrue(v.path(u).asText().matches(".*\\d.*"), u + " sem versão: " + saida);
        }
    }

    @Test
    void semgrepTrivyRodamSemRede(@TempDir Path tmp) throws Exception {
        assertEquals(0, build.codigo(), build.stderrFim());
        Path proj = Files.createDirectories(tmp.resolve("proj"));
        Files.writeString(proj.resolve("app.py"), "import os\nprint(os.getenv('X'))\n");
        Files.writeString(proj.resolve("requirements.txt"), "requests==2.31.0\n");
        String vol = proj + ":/p:ro";
        rodar(tmp.resolve("s.json"), "-v", vol, "--entrypoint", "semgrep", TAG, "scan", "--metrics=off",
                "--disable-version-check", "--config", "/opt/recognitor/regras/semgrep-default.yml", "--json",
                "--quiet", "/p");
        String trivy = rodar(tmp.resolve("t.json"), "-v", vol, "--entrypoint", "trivy", TAG, "fs", "--quiet",
                "--skip-db-update", "--skip-java-db-update", "--offline-scan", "--format", "json", "/p");
        assertTrue(trivy.contains("requirements.txt"), trivy);
    }
}
