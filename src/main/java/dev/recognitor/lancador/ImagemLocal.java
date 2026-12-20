package dev.recognitor.lancador;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.recognitor.comum.Executor;
import dev.recognitor.comum.Saida;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * A imagem guardada. Os utilitários só mudam no recognitor atualizar; a revisão usa a imagem que existe e refaz
 * apenas a camada do jar, quando o próprio Recognitor muda.
 */
public final class ImagemLocal {

    /**
     * O que se sabe da imagem atual.
     *
     * @param quando quando os utilitários foram montados (ISO-8601)
     * @param jar o hash do jar na camada do Recognitor
     * @param versoes as versões dos utilitários dentro da imagem
     */
    public record Estado(String quando, String jar, JsonNode versoes) {
    }

    private static final int ERRO = 3;
    private static final Duration PRAZO_BUILD = Duration.ofMinutes(40);
    private static final Duration PRAZO_CURTO = Duration.ofMinutes(2);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final Executor ex;
    private final Path dados;
    private final Path jar;
    private final Saida out;
    private final String repositorio;

    /**
     * Cria o acesso à imagem.
     *
     * @param repositorio o nome das imagens (recognitor; outro nos testes de integração)
     */
    public ImagemLocal(Executor ex, Path dados, Path jar, PrintStream out, String repositorio) {
        this.ex = ex;
        this.dados = dados;
        this.jar = jar;
        this.out = out::println;
        this.repositorio = repositorio;
    }

    /** A imagem dos utilitários. */
    public String base() {
        return repositorio + "-utilitarios:atual";
    }

    /** A imagem da revisão: a dos utilitários mais o jar. */
    public String revisao() {
        return repositorio + ":atual";
    }

    private Path arquivo() {
        return dados.resolve("imagem-" + repositorio + ".json");
    }

    /** O estado gravado no último atualizar; vazio se nunca houve. */
    public Optional<Estado> estado() throws IOException {
        if (!Files.isRegularFile(arquivo())) {
            return Optional.empty();
        }
        JsonNode n = JSON.readTree(arquivo().toFile());
        return Optional.of(new Estado(n.path("quando").asText(), n.path("jar").asText(), n.path("versoes")));
    }

    private void gravar(Estado e) throws IOException {
        Files.createDirectories(dados);
        var n = JSON.createObjectNode().put("quando", e.quando()).put("jar", e.jar());
        n.set("versoes", e.versoes());
        Files.writeString(arquivo(), n.toPrettyString() + "\n", StandardCharsets.UTF_8);
    }

    /**
     * A imagem para uma revisão. Monta os utilitários só se ainda não houver imagem; refaz a camada do jar se o
     * Recognitor mudou.
     *
     * @return a etiqueta da imagem, ou nulo se não deu para montar
     */
    public String paraRevisao() throws IOException {
        Optional<Estado> e = estado();
        if (e.isEmpty() || !existe(base())) {
            out.println("Recognitor: ainda não há imagem dos utilitários; montando com as últimas versões"
                    + " (o mesmo que recognitor atualizar)");
            return atualizar() == 0 ? revisao() : null;
        }
        String hash = Imagem.hashDoJar(jar);
        if (!e.get().jar().equals(hash) || !existe(revisao())) {
            if (!montarRevisao()) {
                return null;
            }
            gravar(new Estado(e.get().quando(), hash, e.get().versoes()));
        }
        return revisao();
    }

    /**
     * Monta a imagem dos utilitários com as últimas versões, mostra o que mudou e apaga a anterior. Se falhar, a
     * anterior continua.
     *
     * @return 0 se atualizou, 3 se não
     */
    public int atualizar() throws IOException {
        String nova = repositorio + "-utilitarios:nova";
        Path ctx = Files.createTempDirectory("recognitor-utilitarios");
        try {
            Imagem.prepararContextoUtilitarios(ctx);
            out.println("Recognitor: montando a imagem dos utilitários com as últimas versões (leva alguns minutos)…");
            Executor.Resultado r = ex.rodar(Imagem.comandoBuild(nova, ctx), ctx, PRAZO_BUILD, null);
            if (r.estourou() || r.codigo() != 0) {
                docker(ctx, "rmi", nova);
                out.println("Recognitor: a imagem nova não montou; a anterior continua: " + r.stderrFim().strip());
                return ERRO;
            }
            String anteriorTag = repositorio + "-utilitarios:anterior";
            docker(ctx, "tag", base(), anteriorTag);
            docker(ctx, "tag", nova, base());
            docker(ctx, "rmi", nova);
            if (!montarRevisao()) {
                return ERRO;
            }
            JsonNode versoes = versoesDa(base(), ctx);
            Optional<Estado> anterior = estado();
            gravar(new Estado(Instant.now().toString(), Imagem.hashDoJar(jar), versoes));
            diferencas(anterior.map(Estado::versoes).orElse(null), versoes);
            docker(ctx, "rmi", anteriorTag);
            removerAntigas(ctx);
            return 0;
        } finally {
            apagar(ctx);
        }
    }

    private boolean montarRevisao() throws IOException {
        Optional<String> antiga = id(revisao());
        Path ctx = Files.createTempDirectory("recognitor-revisao");
        try {
            Imagem.prepararContextoRevisao(jar, ctx);
            Executor.Resultado r = ex.rodar(Imagem.comandoBuildRevisao(revisao(), base(), ctx), ctx, PRAZO_BUILD,
                    null);
            if (r.estourou() || r.codigo() != 0) {
                out.println("Recognitor: a camada do Recognitor não montou: " + r.stderrFim().strip());
                return false;
            }
            if (antiga.isPresent() && !antiga.equals(id(revisao()))) {
                docker(ctx, "rmi", antiga.get());
            }
            return true;
        } finally {
            apagar(ctx);
        }
    }

    private JsonNode versoesDa(String tag, Path ctx) throws IOException {
        Path f = ctx.resolve("versoes-da-imagem.json");
        Executor.Resultado r = ex.rodar(List.of("docker", "run", "--rm", "--network", "none", "--entrypoint", "cat",
                tag, "/opt/recognitor/versoes.json"), ctx, PRAZO_CURTO, f);
        if (r.codigo() != 0 || !Files.isRegularFile(f)) {
            return JSON.createObjectNode();
        }
        return JSON.readTree(f.toFile());
    }

    /** Apaga as imagens que cada revisão montava antes desta versão (recognitor:aaaammddhhmmss). */
    private void removerAntigas(Path ctx) throws IOException {
        Path f = ctx.resolve("imagens.txt");
        ex.rodar(List.of("docker", "images", "--format", "{{.Repository}}:{{.Tag}}", repositorio), ctx, PRAZO_CURTO,
                f);
        if (!Files.isRegularFile(f)) {
            return;
        }
        for (String linha : Files.readAllLines(f, StandardCharsets.UTF_8)) {
            if (linha.strip().matches(java.util.regex.Pattern.quote(repositorio) + ":\\d{14}")) {
                docker(ctx, "rmi", linha.strip());
            }
        }
    }

    private void diferencas(JsonNode antes, JsonNode depois) {
        out.println("Recognitor: imagem dos utilitários atualizada; as revisões usam esta até o próximo"
                + " recognitor atualizar.");
        for (Iterator<Map.Entry<String, JsonNode>> it = depois.properties().iterator(); it.hasNext();) {
            Map.Entry<String, JsonNode> e = it.next();
            String agora = e.getValue().asText();
            String era = antes == null ? "" : antes.path(e.getKey()).asText("");
            if (era.isEmpty()) {
                out.println("  " + e.getKey() + ": " + agora);
            } else if (era.equals(agora)) {
                out.println("  " + e.getKey() + ": " + agora + " (igual)");
            } else {
                out.println("  " + e.getKey() + ": " + era + " → " + agora);
            }
        }
    }

    private boolean existe(String tag) throws IOException {
        return ex.rodar(List.of("docker", "image", "inspect", tag), dados(), PRAZO_CURTO, null).codigo() == 0;
    }

    private Optional<String> id(String tag) throws IOException {
        Path f = Files.createTempFile("recognitor-id", ".txt");
        try {
            Executor.Resultado r = ex.rodar(List.of("docker", "image", "inspect", "-f", "{{.Id}}", tag), dados(),
                    PRAZO_CURTO, f);
            String id = Files.readString(f, StandardCharsets.UTF_8).strip();
            return r.codigo() == 0 && !id.isEmpty() ? Optional.of(id) : Optional.empty();
        } finally {
            Files.deleteIfExists(f);
        }
    }

    private Path dados() throws IOException {
        return Files.createDirectories(dados);
    }

    private void docker(Path dir, String... args) throws IOException {
        List<String> cmd = new java.util.ArrayList<>(List.of("docker"));
        cmd.addAll(List.of(args));
        ex.rodar(cmd, dir, PRAZO_CURTO, null);
    }

    private static void apagar(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path p : s.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }
}
