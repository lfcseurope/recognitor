package dev.recognitor.corretor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recognitor.comum.Executor;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * As propostas de arquivo novo de uma correção, em propostas/N.json na pasta do relatório. Nenhum arquivo novo
 * entra no projeto sem o dono aprovar (decisão do dono, 22/12/2026).
 */
public final class Propostas {

    /** A pasta das propostas dentro da pasta do relatório. */
    public static final String PASTA = "propostas";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Path dir;

    /** As propostas da pasta do relatório. */
    public Propostas(Path pastaRelatorio) {
        this.dir = pastaRelatorio.resolve(PASTA);
    }

    /**
     * Guarda uma proposta nova, pendente.
     *
     * @return o número dela
     */
    public int salvar(String caminho, String conteudo, String motivo, String agente, int lote) throws IOException {
        Files.createDirectories(dir);
        int n = todas().stream().mapToInt(Proposta::numero).max().orElse(0) + 1;
        gravar(new Proposta(n, caminho, conteudo, motivo, agente, lote, "pendente"));
        return n;
    }

    /** Todas as propostas, em ordem. */
    public List<Proposta> todas() throws IOException {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        List<Proposta> out = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            for (Path f : s.filter(x -> x.toString().endsWith(".json")).toList()) {
                JsonNode j = JSON.readTree(f.toFile());
                out.add(new Proposta(j.path("numero").asInt(), j.path("caminho").asText(),
                        j.path("conteudo").asText(), j.path("motivo").asText(), j.path("agente").asText(),
                        j.path("lote").asInt(1), j.path("estado").asText("pendente")));
            }
        }
        out.sort(Comparator.comparingInt(Proposta::numero));
        return out;
    }

    /** As que esperam a decisão do dono. */
    public List<Proposta> pendentes() throws IOException {
        return todas().stream().filter(p -> "pendente".equals(p.estado())).toList();
    }

    /**
     * Cria o arquivo da proposta e o prepara para o commit.
     *
     * @throws IllegalArgumentException se o caminho sair do projeto ou a proposta não estiver pendente
     * @throws IllegalStateException se o arquivo já existir
     */
    public Proposta aprovar(int numero, Path projeto, Executor ex) throws IOException {
        Proposta p = pendente(numero);
        Path raiz = projeto.toAbsolutePath().normalize();
        Path alvo;
        try {
            alvo = alvoNovo(raiz, p.caminho());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("proposta " + numero + ": " + e.getMessage(), e);
        }
        if (Files.exists(alvo, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalStateException("proposta " + numero + ": " + p.caminho() + " já existe");
        }
        Path pai = alvo.getParent();
        if (pai != null) {
            Files.createDirectories(pai);
        }
        Files.writeString(alvo, p.conteudo(), StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
        Executor.Resultado r = ex.rodar(List.of("git", "-C", raiz.toString(), "add", "--",
                raiz.relativize(alvo).toString()), raiz, Duration.ofMinutes(1), null);
        if (r.codigo() != 0) {
            Files.deleteIfExists(alvo);
            throw new IllegalStateException("proposta " + numero + ": git add falhou: " + r.stderrFim().strip());
        }
        Proposta feita = com(p, "aprovada");
        gravar(feita);
        return feita;
    }

    /**
     * O caminho de um arquivo novo dentro do projeto, conferido de verdade: sem sair por "..", por caminho absoluto
     * ou por pasta que é link para fora, e nunca dentro de .git.
     *
     * @throws IllegalArgumentException se o caminho não serve
     */
    public static Path alvoNovo(Path raiz, String caminho) throws IOException {
        Path alvo = raiz.resolve(caminho).normalize();
        if (Path.of(caminho).isAbsolute() || !alvo.startsWith(raiz) || alvo.equals(raiz)) {
            throw new IllegalArgumentException(caminho + " fica fora do projeto");
        }
        if (".git".equals(raiz.relativize(alvo).getName(0).toString())) {
            throw new IllegalArgumentException(caminho + " fica dentro de .git");
        }
        Path existente = alvo.getParent();
        while (existente != null && !Files.exists(existente)) {
            existente = existente.getParent();
        }
        if (existente == null || !existente.toRealPath().startsWith(raiz.toRealPath())) {
            throw new IllegalArgumentException(caminho + " aponta para fora do projeto");
        }
        return alvo;
    }

    /** Descarta a proposta. */
    public Proposta recusar(int numero) throws IOException {
        Proposta feita = com(pendente(numero), "recusada");
        gravar(feita);
        return feita;
    }

    private Proposta pendente(int numero) throws IOException {
        return pendentes().stream().filter(p -> p.numero() == numero).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("não há proposta pendente " + numero));
    }

    private static Proposta com(Proposta p, String estado) {
        return new Proposta(p.numero(), p.caminho(), p.conteudo(), p.motivo(), p.agente(), p.lote(), estado);
    }

    private void gravar(Proposta p) throws IOException {
        ObjectNode j = JSON.createObjectNode().put("numero", p.numero()).put("caminho", p.caminho())
                .put("conteudo", p.conteudo()).put("motivo", p.motivo()).put("agente", p.agente())
                .put("lote", p.lote()).put("estado", p.estado());
        Files.writeString(dir.resolve(p.numero() + ".json"), JSON.writerWithDefaultPrettyPrinter()
                .writeValueAsString(j) + "\n");
    }
}
