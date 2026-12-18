package dev.recognitor.lancador;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.recognitor.nucleo.Leitores;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

/** As aprovações: uma por árvore do git aprovada, por repositório. */
public final class Aprovacoes {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Path dados;

    /** Cria o registro na pasta de dados dada. */
    public Aprovacoes(Path dados) {
        this.dados = dados;
    }

    /** Grava que a árvore foi aprovada, com o caminho do relatório. */
    public void gravar(Path repo, String arvore, Path relatorio) throws IOException {
        Path f = arquivo(repo, arvore);
        Files.createDirectories(f.getParent());
        Files.writeString(f, JSON.createObjectNode().put("repositorio", repo.toRealPath().toString())
                .put("arvore", arvore).put("relatorio", relatorio.toString()).put("quando", Instant.now().toString())
                .toString() + "\n");
    }

    /** Verdadeiro se a árvore foi aprovada neste repositório. */
    public boolean existe(Path repo, String arvore) throws IOException {
        return Files.isRegularFile(arquivo(repo, arvore));
    }

    private Path arquivo(Path repo, String arvore) throws IOException {
        if (!arvore.matches("[0-9a-f]{40,64}")) {
            throw new IllegalArgumentException("árvore inválida: " + arvore);
        }
        return dados.resolve("aprovacoes").resolve(Leitores.sha256(repo.toRealPath().toString()))
                .resolve(arvore + ".json");
    }
}
