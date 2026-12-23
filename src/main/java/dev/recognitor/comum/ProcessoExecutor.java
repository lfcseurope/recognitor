package dev.recognitor.comum;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * O executor de verdade: um processo por comando, sem shell, e só para os programas que o Recognitor usa.
 * Os argumentos vão para o programa como estão, sem interpretação; nenhum shell entra no caminho.
 */
public final class ProcessoExecutor implements Executor {

    private static final int FIM_STDERR = 2000;

    /** Os únicos programas que o Recognitor roda (pelo nome do arquivo, com ou sem caminho). */
    static final Set<String> PERMITIDOS = Set.of("git", "tar", "docker", "mvn", "java", "recognitor", "gh", "claude",
            "codex", "agy", "semgrep",
            "trivy", "bearer", "trufflehog", "checkstyle", "pmd", "spotbugs");

    /**
     * Confere o comando antes de rodar.
     *
     * @return uma cópia imutável do comando
     * @throws IllegalArgumentException se o programa não é permitido ou algum argumento tem caractere nulo
     */
    static List<String> validar(List<String> comando) {
        if (comando.isEmpty()) {
            throw new IllegalArgumentException("comando vazio");
        }
        String programa = Caminhos.nome(Path.of(comando.get(0)));
        if (!PERMITIDOS.contains(programa)) {
            throw new IllegalArgumentException("programa não permitido: " + programa);
        }
        for (String arg : comando) {
            if (arg.indexOf('\0') >= 0) {
                throw new IllegalArgumentException("argumento com caractere nulo");
            }
        }
        return List.copyOf(comando);
    }

    /**
     * Tira do ambiente as chaves de API do Recognitor (RECOGNITOR_*_KEY): nenhum programa filho (testes, git, CLIs)
     * as herda, então nem um teste editado pelo agente consegue imprimi-las.
     */
    static void semChaves(Map<String, String> ambiente) {
        ambiente.keySet().removeIf(k -> k.startsWith("RECOGNITOR_") && k.endsWith("_KEY"));
    }

    @Override
    public Resultado rodar(List<String> comando, Path dir, Duration prazo, Path stdout) throws IOException {
        List<String> seguro = validar(comando);
        Path erros = Files.createTempFile("recognitor-stderr", ".txt");
        try {
            ProcessBuilder pb = new ProcessBuilder(seguro).directory(dir.toFile())
                    .redirectError(erros.toFile())
                    .redirectOutput(stdout == null ? ProcessBuilder.Redirect.DISCARD
                            : ProcessBuilder.Redirect.to(stdout.toFile()))
                    .redirectInput(ProcessBuilder.Redirect.from(new File("/dev/null")));
            semChaves(pb.environment());
            Process p = pb.start();
            boolean terminou;
            try {
                terminou = p.waitFor(prazo.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                p.destroyForcibly();
                Thread.currentThread().interrupt();
                throw new IOException("interrompido", e);
            }
            if (!terminou) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
                return new Resultado(-1, true, fim(erros));
            }
            return new Resultado(p.exitValue(), false, fim(erros));
        } finally {
            Files.deleteIfExists(erros);
        }
    }

    private static String fim(Path erros) throws IOException {
        String s = Files.readString(erros, StandardCharsets.UTF_8);
        return s.length() <= FIM_STDERR ? s : s.substring(s.length() - FIM_STDERR);
    }
}
