package dev.recognitor.lancador;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.recognitor.comum.Caminhos;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/** Os projetos que o Recognitor já revisou, com o caminho de cada um gravado na primeira revisão. */
public final class Projetos {

    /** O arquivo, na pasta de dados do projeto, que guarda o caminho dele. */
    static final String ARQUIVO = "projeto.json";

    private static final ObjectMapper JSON = new ObjectMapper();

    private Projetos() {
    }

    /**
     * Um projeto revisado.
     *
     * @param nome o nome da pasta de dados
     * @param caminho o caminho do repositório; nulo se foi revisado antes de o caminho ser gravado
     * @param existe verdadeiro se o caminho ainda é uma pasta
     * @param ultimoVeredito o veredito da última revisão; vazio se não houver
     * @param quando quando foi a última revisão; vazio se não houver
     */
    public record Item(String nome, String caminho, boolean existe, String ultimoVeredito, String quando) {
    }

    /** Grava o caminho do projeto (o repositório principal, se for um worktree). */
    public static void registrar(Path dados, String nome, Path caminho) throws IOException {
        Path f = dados.resolve(nome).resolve(ARQUIVO);
        Files.createDirectories(Caminhos.pai(f));
        Files.writeString(f, JSON.createObjectNode().put("caminho", Aprovacoes.identidade(caminho).toString())
                + "\n", StandardCharsets.UTF_8);
    }

    /** Os projetos da pasta de dados, em ordem de nome. */
    public static List<Item> listar(Path dados) {
        List<Item> out = new ArrayList<>();
        if (!Files.isDirectory(dados)) {
            return out;
        }
        try (Stream<Path> s = Files.list(dados)) {
            for (Path pasta : s.filter(Files::isDirectory).sorted().toList()) {
                String nome = Caminhos.nome(pasta);
                if (!"aprovacoes".equals(nome)) {
                    out.add(item(dados, pasta, nome));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }

    private static Item item(Path dados, Path pasta, String nome) throws IOException {
        String caminho = null;
        Path f = pasta.resolve(ARQUIVO);
        if (Files.isRegularFile(f)) {
            JsonNode n = JSON.readTree(f.toFile());
            caminho = n.hasNonNull("caminho") ? n.path("caminho").asText() : null;
        }
        boolean existe = caminho != null && Files.isDirectory(Path.of(caminho));
        Optional<JsonNode> ultima = new Historico(dados, nome).ultimo("revisao");
        return new Item(nome, caminho, existe, ultima.map(u -> u.path("veredito").asText("")).orElse(""),
                ultima.map(u -> u.path("quando").asText("")).orElse(""));
    }
}
