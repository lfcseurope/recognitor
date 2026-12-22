package dev.recognitor.correcao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A passada mecânica acha a raiz do reator Maven de cada arquivo e roda as receitas fixas do OpenRewrite. */
class PassadaMecanicaTest {

    @TempDir
    Path projeto;

    void pom(String pasta, String modulos) throws IOException {
        Path dir = Files.createDirectories(projeto.resolve(pasta));
        Files.writeString(dir.resolve("pom.xml"), "<project><modules>" + modulos + "</modules></project>");
    }

    void java(String caminho) throws IOException {
        Path arq = projeto.resolve(caminho);
        Files.createDirectories(arq.getParent());
        Files.writeString(arq, "class A {}");
    }

    @Test
    void raizSobeAteAgregadorQueDeclaraModulo() throws IOException {
        pom(".", "<module>m</module>");
        pom("m", "");
        java("m/src/A.java");
        assertEquals(List.of(projeto.toAbsolutePath().normalize()),
                PassadaMecanica.raizes(projeto, List.of("m/src/A.java")));
    }

    @Test
    void paiQueNaoDeclaraNaoEhRaiz() throws IOException {
        pom(".", "<module>../outro</module>");
        pom("x", "<module>y</module>");
        pom("x/y", "");
        java("x/y/src/A.java");
        java("x/y/src/B.java");
        assertEquals(List.of(projeto.resolve("x").toAbsolutePath().normalize()),
                PassadaMecanica.raizes(projeto, List.of("x/y/src/A.java", "x/y/src/B.java")));
    }

    @Test
    void semPomNaoHaRaiz() throws IOException {
        java("src/A.java");
        assertTrue(PassadaMecanica.raizes(projeto, List.of("src/A.java")).isEmpty());
    }

    @Test
    void comandoUsaAsReceitasFixas() {
        List<String> cmd = PassadaMecanica.comando(Path.of("/proj/x"));
        assertEquals("mvn", cmd.get(0));
        assertTrue(cmd.contains("-Drewrite.activeRecipes=" + String.join(",", PassadaMecanica.RECEITAS)), cmd
                .toString());
        assertTrue(cmd.contains("/proj/x/pom.xml"), cmd.toString());
        assertTrue(cmd.stream().anyMatch(c -> c.contains("rewrite-maven-plugin:" + PassadaMecanica.VERSAO_PLUGIN
                + ":run")), cmd.toString());
    }
}
