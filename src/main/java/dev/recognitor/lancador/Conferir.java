package dev.recognitor.lancador;

import dev.recognitor.comum.Executor;
import dev.recognitor.comum.Saida;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** O que os ganchos chamam: confere se o conteúdo foi aprovado, sem rodar a revisão. */
public final class Conferir {

    private static final String ZERO = "0000000000000000000000000000000000000000";
    private static final String RECUSA = "Recognitor: este conteúdo não foi revisado. Rode: recognitor ";

    private final Executor ex;
    private final Aprovacoes aprovacoes;
    private final Saida err;

    /** Cria o conferente. */
    public Conferir(Executor ex, Aprovacoes aprovacoes, PrintStream err) {
        this.ex = ex;
        this.aprovacoes = aprovacoes;
        this.err = err::println;
    }

    /** O pre-commit: o que está preparado foi aprovado? 0 libera, 1 recusa. */
    public int index(Path repo) throws IOException {
        String arvore = new Git(ex).arvoreDoIndex(repo);
        if (aprovacoes.existe(repo, arvore)) {
            return 0;
        }
        err.println(RECUSA + repo);
        return 1;
    }

    /** O pre-push: cada commit novo tem a árvore aprovada? Lê as linhas do git na entrada. */
    public int push(Path repo, BufferedReader entrada) throws IOException {
        List<String> faltam = new ArrayList<>();
        for (String linha = entrada.readLine(); linha != null; linha = entrada.readLine()) {
            String[] p = linha.strip().split("\\s+");
            if (p.length < 4 || ZERO.equals(p[1])) {
                continue;
            }
            List<String> intervalo = ZERO.equals(p[3])
                    ? List.of(p[1], "--not", "--remotes")
                    : List.of(p[3] + ".." + p[1]);
            for (String commit : linhas(repo, "rev-list", intervalo)) {
                String arvore = linhas(repo, "rev-parse", List.of(commit + "^{tree}")).get(0);
                if (!aprovacoes.existe(repo, arvore)) {
                    faltam.add(commit.substring(0, 12));
                }
            }
        }
        if (faltam.isEmpty()) {
            return 0;
        }
        err.println(RECUSA + repo + " (commits sem aprovação: " + String.join(", ", faltam) + ")");
        return 1;
    }

    private List<String> linhas(Path repo, String sub, List<String> args) throws IOException {
        Path out = Files.createTempFile("recognitor-conferir", ".txt");
        try {
            List<String> cmd = new ArrayList<>(List.of("git", "-C", repo.toString(), sub));
            cmd.addAll(args);
            Executor.Resultado r = ex.rodar(cmd, repo, Duration.ofMinutes(1), out);
            if (r.codigo() != 0) {
                throw new IOException("git " + sub + " falhou: " + r.stderrFim());
            }
            return Files.readAllLines(out, StandardCharsets.UTF_8).stream().filter(s -> !s.isBlank()).toList();
        } finally {
            Files.deleteIfExists(out);
        }
    }
}
