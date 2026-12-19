package dev.recognitor.lancador;

import dev.recognitor.comum.Executor;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** O que o lançador precisa do git, por linha de comando. */
public final class Git {

    private static final Duration PRAZO = Duration.ofMinutes(5);

    private final Executor ex;

    /** Cria o acesso ao git com o executor dado. */
    public Git(Executor ex) {
        this.ex = ex;
    }

    /** A raiz do repositório que contém dir, se houver. */
    public Optional<Path> raiz(Path dir) throws IOException {
        return saidaOpcional(dir, "rev-parse", "--show-toplevel").map(Path::of);
    }

    /** O hash da árvore do que está preparado (git write-tree). */
    public String arvoreDoIndex(Path repo) throws IOException {
        return saida(repo, "write-tree");
    }

    /** O hash da árvore de um commit. */
    public String arvoreDoCommit(Path repo, String ref) throws IOException {
        return saida(repo, "rev-parse", "--verify", ref + "^{tree}");
    }

    /** Verdadeiro se o repositório já tem commits. */
    public boolean temCommits(Path repo) throws IOException {
        return saidaOpcional(repo, "rev-parse", "--verify", "-q", "HEAD").isPresent();
    }

    /** A pasta .git comum (absoluta): num git worktree, a do repositório principal, que tem os objetos. */
    public Path pastaGit(Path repo) throws IOException {
        return Path.of(saida(repo, "rev-parse", "--path-format=absolute", "--git-common-dir"));
    }

    /** O commit do remoto de onde o histórico ainda não publicado começa; vazio se não houver remoto. */
    public Optional<String> baseDoHistorico(Path repo) throws IOException {
        return saidaOpcional(repo, "rev-parse", "--verify", "-q", "@{upstream}");
    }

    /** Quantos commits ainda não foram para o remoto (todos, se não houver remoto). */
    public int commitsNaoPublicados(Path repo) throws IOException {
        if (!temCommits(repo)) {
            return 0;
        }
        String intervalo = baseDoHistorico(repo).map(b -> b + "..HEAD").orElse("HEAD");
        return Integer.parseInt(saida(repo, "rev-list", "--count", intervalo));
    }

    /** Extrai a árvore dada para a pasta destino (git archive). */
    public void exportar(Path repo, String arvore, Path destino) throws IOException {
        Path tar = Files.createTempFile("recognitor-export", ".tar");
        try {
            saida(repo, "archive", "--format=tar", "-o", tar.toString(), arvore);
            Files.createDirectories(destino);
            Executor.Resultado r = ex.rodar(List.of("tar", "-xf", tar.toString(), "-C", destino.toString()), repo,
                    PRAZO, null);
            if (r.codigo() != 0) {
                throw new IOException("tar falhou: " + r.stderrFim());
            }
        } finally {
            Files.deleteIfExists(tar);
        }
    }

    private String saida(Path repo, String... args) throws IOException {
        return saidaOpcional(repo, args)
                .orElseThrow(() -> new IOException("git " + String.join(" ", args) + " falhou em " + repo));
    }

    private Optional<String> saidaOpcional(Path repo, String... args) throws IOException {
        Path out = Files.createTempFile("recognitor-git", ".txt");
        try {
            List<String> cmd = new ArrayList<>(List.of("git", "-C", repo.toString()));
            cmd.addAll(List.of(args));
            Executor.Resultado r = ex.rodar(cmd, repo, PRAZO, out);
            if (r.codigo() != 0) {
                return Optional.empty();
            }
            return Optional.of(Files.readString(out, StandardCharsets.UTF_8).strip());
        } finally {
            Files.deleteIfExists(out);
        }
    }
}
