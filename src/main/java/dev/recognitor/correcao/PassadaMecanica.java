package dev.recognitor.correcao;

import dev.recognitor.comum.Caminhos;
import dev.recognitor.comum.Executor;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * A correção determinística do que é mecânico (chaves, declarações, comparações), pelo OpenRewrite, com o Maven do
 * próprio projeto. Roda no host porque precisa das dependências do projeto; as receitas e as versões ficam fixas aqui.
 */
public final class PassadaMecanica {

    /** Versão do rewrite-maven-plugin. */
    public static final String VERSAO_PLUGIN = "6.46.1";

    /** Versão das receitas de análise estática. */
    public static final String VERSAO_RECEITAS = "2.41.1";

    /** As receitas, na ordem em que rodam. */
    public static final List<String> RECEITAS = List.of(
            "org.openrewrite.staticanalysis.NeedBraces",
            "org.openrewrite.staticanalysis.MultipleVariableDeclarations",
            "org.openrewrite.staticanalysis.EqualsAvoidsNull");

    /** Prazo de cada raiz. */
    static final Duration PRAZO = Duration.ofMinutes(30);

    private final Executor ex;

    /** Cria a passada. */
    public PassadaMecanica(Executor ex) {
        this.ex = ex;
    }

    /**
     * As raízes de reator Maven dos arquivos: o pom.xml mais próximo de cada um, subindo enquanto o pom do pai
     * declara a pasta como módulo. Arquivos sem pom ficam de fora.
     */
    public static List<Path> raizes(Path projeto, Collection<String> arquivosJava) throws IOException {
        Path raizProjeto = projeto.toAbsolutePath().normalize();
        Set<Path> raizes = new TreeSet<>();
        for (String f : arquivosJava) {
            Path dir = pomMaisProximo(raizProjeto, raizProjeto.resolve(f).normalize());
            if (dir == null) {
                continue;
            }
            while (!dir.equals(raizProjeto) && declaraModulo(Caminhos.pai(dir), Caminhos.nome(dir))) {
                dir = Caminhos.pai(dir);
            }
            raizes.add(dir);
        }
        return List.copyOf(raizes);
    }

    /** A pasta do pom.xml mais próximo do arquivo, sem sair do projeto; null se não houver. */
    private static Path pomMaisProximo(Path raizProjeto, Path arquivo) {
        Path dir = Caminhos.pai(arquivo);
        while (dir.startsWith(raizProjeto)) {
            if (Files.isRegularFile(dir.resolve("pom.xml"))) {
                return dir;
            }
            if (dir.equals(raizProjeto)) {
                return null;
            }
            dir = Caminhos.pai(dir);
        }
        return null;
    }

    private static boolean declaraModulo(Path pai, String nome) throws IOException {
        Path pom = pai.resolve("pom.xml");
        return Files.isRegularFile(pom)
                && Files.readString(pom, StandardCharsets.UTF_8).contains("<module>" + nome + "</module>");
    }

    /** O comando do Maven para uma raiz. */
    public static List<String> comando(Path raiz) {
        return List.of("mvn", "-B", "-q",
                "org.openrewrite.maven:rewrite-maven-plugin:" + VERSAO_PLUGIN + ":run",
                "-Drewrite.recipeArtifactCoordinates=org.openrewrite.recipe:rewrite-static-analysis:"
                        + VERSAO_RECEITAS,
                "-Drewrite.activeRecipes=" + String.join(",", RECEITAS),
                "-f", raiz.resolve("pom.xml").toString());
    }

    /**
     * Roda as receitas em cada raiz.
     *
     * @return verdadeiro se todas terminaram bem
     */
    public boolean rodar(Path projeto, List<Path> raizes, Path log) throws IOException {
        boolean ok = true;
        List<String> saidas = new ArrayList<>();
        for (Path raiz : raizes) {
            Path parcial = Files.createTempFile("recognitor-rewrite", ".log");
            try {
                Executor.Resultado r = ex.rodar(comando(raiz), raiz, PRAZO, parcial);
                ok &= !r.estourou() && r.codigo() == 0;
                saidas.add("== " + raiz + " (código " + r.codigo() + (r.estourou() ? ", estourou o prazo" : "")
                        + ")\n" + Files.readString(parcial, StandardCharsets.UTF_8) + r.stderrFim());
            } finally {
                Files.deleteIfExists(parcial);
            }
        }
        Files.writeString(log, String.join("\n", saidas), StandardCharsets.UTF_8);
        return ok;
    }
}
