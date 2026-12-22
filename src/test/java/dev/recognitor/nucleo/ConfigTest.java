package dev.recognitor.nucleo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** O recognitor.yml do projeto, com as regras que não podem ser afrouxadas. */
class ConfigTest {

    @TempDir
    Path projeto;

    Config com(String yml) throws Exception {
        Files.writeString(projeto.resolve("recognitor.yml"), yml);
        return Config.ler(projeto);
    }

    @Test
    void padraoSemArquivo() {
        Config c = Config.ler(projeto);
        assertFalse(c.soRelatorio(Utilitario.CHECKSTYLE));
        assertFalse(c.soRelatorio(Utilitario.PMD));
        assertEquals("alta", c.severidadeQueReprova(Utilitario.SEMGREP, "seguranca"));
        assertEquals("rulesets/java/quickstart.xml", c.regras(Utilitario.PMD));
        assertEquals("p/default", c.regras(Utilitario.SEMGREP));
        assertEquals(List.of("node_modules", "target", "build", "dist", ".git"), c.ignorar());
        assertTrue(c.falsosPositivos().isEmpty());
    }

    @Test
    void leModosRegrasSeveridade() throws Exception {
        Config c = com("pmd: { modo: so_relatorio, regras: meu-pmd.xml }\nsemgrep: { reprova_a_partir_de: media }\n"
                + "ignorar: [vendor]\n");
        assertTrue(c.soRelatorio(Utilitario.PMD));
        assertEquals("meu-pmd.xml", c.regras(Utilitario.PMD));
        assertEquals("media", c.severidadeQueReprova(Utilitario.SEMGREP, "seguranca"));
        assertEquals(List.of("vendor"), c.ignorar());
    }

    @Test
    void gravidadeGeralValeParaTodosMasUtilitarioPassaNaFrente() throws Exception {
        Config c = com("reprova_a_partir_de: baixa\nsemgrep: { reprova_a_partir_de: alta }\n");
        assertEquals("baixa", c.severidadeQueReprova(Utilitario.BEARER, "seguranca"));
        assertEquals("baixa", c.severidadeQueReprova(Utilitario.SPOTBUGS, "bug"));
        assertEquals("baixa", c.severidadeQueReprova(Utilitario.TRIVY, "dependencia"));
        assertEquals("alta", c.severidadeQueReprova(Utilitario.SEMGREP, "seguranca"));
        assertEquals("baixa", c.gravidadeGeral().orElseThrow());
    }

    @Test
    void semGravidadeGeralFicaComoEra() {
        Config c = Config.ler(projeto);
        assertEquals("alta", c.severidadeQueReprova(Utilitario.BEARER, "seguranca"));
        assertEquals("alta", c.severidadeQueReprova(Utilitario.SPOTBUGS, "bug"));
        assertEquals("critica", c.severidadeQueReprova(Utilitario.TRIVY, "dependencia"));
        assertTrue(c.gravidadeGeral().isEmpty());
    }

    @Test
    void descreveGravidadeAplicada() throws Exception {
        assertEquals("alta; dependência só se crítica (padrão)", Config.ler(projeto).descricaoDaGravidade());
        assertEquals("baixa (recognitor.yml)", com("reprova_a_partir_de: baixa\n").descricaoDaGravidade());
    }

    @Test
    void recusaGravidadeGeralDesconhecida() {
        assertThrows(IllegalArgumentException.class, () -> com("reprova_a_partir_de: enorme\n"));
    }

    @Test
    void recusaAfrouxarSegredoDependencia() {
        for (String yml : List.of("segredos: so_relatorio\n", "trufflehog: { modo: so_relatorio }\n",
                "dependencia: { reprova_a_partir_de: alta }\n")) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> com(yml), yml);
            assertTrue(e.getMessage().contains("regra do dono"), e.getMessage());
        }
    }

    @Test
    void recusaCuringaNoFalsoPositivo() {
        assertThrows(IllegalArgumentException.class,
                () -> com("falsos_positivos:\n  - { arquivo: \"src/*.pem\", hash: abc, motivo: x }\n"));
        assertThrows(IllegalArgumentException.class,
                () -> com("falsos_positivos:\n  - { arquivo: a.pem, hash: \"\", motivo: x }\n"));
    }

    @Test
    void recusaModoGravidadeDesconhecidos() {
        assertThrows(IllegalArgumentException.class, () -> com("pmd: { modo: talvez }\n"));
        assertThrows(IllegalArgumentException.class, () -> com("semgrep: { reprova_a_partir_de: enorme }\n"));
        assertThrows(IllegalArgumentException.class, () -> com("semgrep: { modo: so_relatorio }\n"));
    }

    @Test
    void testesVemDoYml() throws Exception {
        assertEquals(java.util.Optional.of("mvn -q test"), com("testes: \"mvn -q test\"\n").testes());
    }

    @Test
    void semTestesEhVazio() {
        assertTrue(Config.padrao().testes().isEmpty());
    }

    @Test
    void testesVazioEhInvalido() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> com("testes: \"\"\n"));
        assertTrue(e.getMessage().contains("testes"), e.getMessage());
    }

    @Test
    void leExcecoes() throws Exception {
        Config c = com("excecoes:\n  - { arquivo: src/X.java, regra: java.regra.x, motivo: \"validado\" }\n");
        assertEquals(List.of(new Excecao("src/X.java", "java.regra.x", "validado")), c.excecoes());
    }

    @Test
    void recusaExcecaoComCuringaOuSemMotivo() {
        assertThrows(IllegalArgumentException.class,
                () -> com("excecoes:\n  - { arquivo: \"src/*.java\", regra: r, motivo: m }\n"));
        assertThrows(IllegalArgumentException.class,
                () -> com("excecoes:\n  - { arquivo: src/X.java, regra: r, motivo: \"\" }\n"));
    }
}
