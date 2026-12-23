package dev.recognitor.comum;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** O executor só roda os programas do Recognitor, nunca um shell. */
class ProcessoExecutorTest {

    @TempDir
    Path dir;

    final Executor ex = new ProcessoExecutor();

    @Test
    void recusaShellProgramaForaDaLista() {
        for (List<String> cmd : List.of(List.of("sh", "-c", "echo x"), List.of("/bin/bash", "-c", "id"),
                List.of("rm", "-rf", "/tmp/x"), List.of("python3", "-c", "print(1)"), List.<String>of())) {
            assertThrows(IllegalArgumentException.class, () -> ex.rodar(cmd, dir, Duration.ofSeconds(5), null),
                    cmd.toString());
        }
    }

    @Test
    void recusaArgumentoComCaractereNulo() {
        assertThrows(IllegalArgumentException.class,
                () -> ex.rodar(List.of("git", "a\0b"), dir, Duration.ofSeconds(5), null));
    }

    @Test
    void rodaProgramaDaLista() throws Exception {
        assertEquals(0, ex.rodar(List.of("git", "--version"), dir, Duration.ofSeconds(10), null).codigo());
    }

    @Test
    void filhosNaoHerdamAsChavesDeApi() {
        java.util.Map<String, String> amb = new java.util.HashMap<>(java.util.Map.of("PATH", "/bin",
                "RECOGNITOR_OPENAI_KEY", "sk-x", "RECOGNITOR_ANTHROPIC_KEY", "y", "RECOGNITOR_OPENAI_MODELO", "m"));
        ProcessoExecutor.semChaves(amb);
        org.junit.jupiter.api.Assertions.assertEquals(java.util.Map.of("PATH", "/bin",
                "RECOGNITOR_OPENAI_MODELO", "m"), amb);
    }
}
