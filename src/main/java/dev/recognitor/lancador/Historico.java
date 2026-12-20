package dev.recognitor.lancador;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recognitor.comum.Caminhos;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** O histórico de um projeto: cada revisão, correção e publicação, venha do terminal, do painel ou do MCP. */
public final class Historico {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Path arquivo;

    /** O histórico do projeto na pasta de dados. */
    public Historico(Path dados, String projeto) {
        this.arquivo = dados.resolve(projeto).resolve("historico.jsonl");
    }

    /**
     * Registra um acontecimento.
     *
     * @param tipo revisao, correcao ou publicacao
     * @param origem quem pediu (cli, painel, mcp, ou o solicitante)
     * @param campos os dados do acontecimento
     */
    public synchronized void registrar(String tipo, String origem, ObjectNode campos) {
        ObjectNode linha = JSON.createObjectNode().put("quando", Instant.now().toString()).put("tipo", tipo)
                .put("origem", origem);
        linha.setAll(campos);
        try {
            Files.createDirectories(Caminhos.pai(arquivo));
            Files.writeString(arquivo, linha + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException("não consegui gravar o histórico em " + arquivo, e);
        }
    }

    /** Todos os acontecimentos, do mais antigo ao mais novo; linhas ilegíveis são ignoradas. */
    public List<JsonNode> ler() {
        List<JsonNode> out = new ArrayList<>();
        if (!Files.isRegularFile(arquivo)) {
            return out;
        }
        try {
            for (String linha : Files.readAllLines(arquivo, StandardCharsets.UTF_8)) {
                try {
                    JsonNode n = JSON.readTree(linha);
                    if (n != null && n.isObject()) {
                        out.add(n);
                    }
                } catch (JsonProcessingException e) {
                    continue;
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }

    /** O último acontecimento do tipo. */
    public Optional<JsonNode> ultimo(String tipo) {
        List<JsonNode> todos = ler();
        for (int i = todos.size() - 1; i >= 0; i--) {
            if (tipo.equals(todos.get(i).path("tipo").asText())) {
                return Optional.of(todos.get(i));
            }
        }
        return Optional.empty();
    }
}
