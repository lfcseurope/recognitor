package dev.recognitor.nucleo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Os leitores transformam a saída de cada utilitário em achados normalizados. */
class LeitoresTest {

    static String amostra(String nome) throws IOException {
        try (InputStream in = LeitoresTest.class.getResourceAsStream("/amostras/" + nome)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void semgrepViraSegurancaComSeveridadeNormalizada() throws IOException {
        List<Achado> achados = Leitores.ler(Utilitario.SEMGREP, amostra("semgrep.json"));
        assertEquals(1, achados.size());
        Achado a = achados.get(0);
        assertEquals("alta", a.severidade());
        assertEquals("seguranca", a.categoria());
        assertEquals(10, a.linha());
        assertEquals("java.lang.security.audit.formatted-sql-string", a.regra());
        assertTrue(a.trecho().contains("stmt.execute"));
        assertNull(a.hashSegredo());
    }

    @Test
    void trivySeparaDependenciaConfiguracaoSegredo() throws IOException {
        List<Achado> achados = Leitores.ler(Utilitario.TRIVY, amostra("trivy.json"));
        assertEquals(3, achados.size());
        Achado dep = achados.get(0);
        assertEquals("critica", dep.severidade());
        assertEquals("dependencia", dep.categoria());
        assertEquals("org.apache.logging.log4j:log4j-core@2.14.1", dep.trecho());
        assertEquals("configuracao", achados.get(1).categoria());
        Achado seg = achados.get(2);
        assertEquals("segredo", seg.categoria());
        assertTrue(seg.mensagem().endsWith("(valor omitido)"));
        assertEquals(64, seg.hashSegredo().length());
    }

    @Test
    void bearerViraSeguranca() throws IOException {
        List<Achado> achados = Leitores.ler(Utilitario.BEARER, amostra("bearer.json"));
        assertEquals(1, achados.size());
        assertEquals("alta", achados.get(0).severidade());
        assertEquals("seguranca", achados.get(0).categoria());
        assertEquals(22, achados.get(0).linha());
    }

    @Test
    void trufflehogNaoGuardaValor() throws IOException {
        List<Achado> fs = Leitores.ler(Utilitario.TRUFFLEHOG, amostra("trufflehog-fs.jsonl"));
        assertEquals(1, fs.size());
        String rawFs = "ghp_0123456789abcdefghijklmnopqrstuvwxyzAB";
        assertEquals(Leitores.sha256(rawFs), fs.get(0).hashSegredo());
        List<Achado> git = Leitores.ler(Utilitario.TRUFFLEHOG, amostra("trufflehog-git.jsonl"));
        assertEquals(1, git.size());
        String rawGit = "valor-falso-de-teste-sem-formato-de-token";
        assertEquals(Leitores.sha256(rawGit), git.get(0).hashSegredo());
        assertEquals("antigo/segredo.txt", git.get(0).arquivo());
        assertEquals(2, git.get(0).linha());
        for (Achado a : List.of(fs.get(0), git.get(0))) {
            assertEquals("segredo", a.categoria());
            assertFalse(a.toString().contains(rawFs));
            assertFalse(a.toString().contains(rawGit));
        }
    }

    @Test
    void pmdCheckstyleSaoMaPratica() throws IOException {
        Achado pmd = Leitores.ler(Utilitario.PMD, amostra("pmd.json")).get(0);
        assertEquals("ma_pratica", pmd.categoria());
        assertEquals("Error Prone/EmptyCatchBlock", pmd.regra());
        assertEquals(12, pmd.linha());
        Achado cs = Leitores.ler(Utilitario.CHECKSTYLE, amostra("checkstyle.xml")).get(0);
        assertEquals("ma_pratica", cs.categoria());
        assertEquals("LineLengthCheck", cs.regra());
        assertEquals(7, cs.linha());
    }

    @Test
    void spotbugsPrioridade1EhAlta() throws IOException {
        List<Achado> achados = Leitores.ler(Utilitario.SPOTBUGS, amostra("spotbugs.xml"));
        assertEquals(2, achados.size());
        assertEquals("alta", achados.get(0).severidade());
        assertEquals("bug", achados.get(0).categoria());
        assertEquals("CORRECTNESS/NP_ALWAYS_NULL", achados.get(0).regra());
        assertEquals("/tmp/copia/src/main/java/A.java", achados.get(0).arquivo());
        assertEquals("media", achados.get(1).severidade());
    }

    @Test
    void saidaVaziaDaListaVazia() {
        for (Utilitario u : Utilitario.values()) {
            assertTrue(Leitores.ler(u, "").isEmpty(), u.name());
        }
    }

    @Test
    void soJavaSaoOsTresDeJava() {
        assertTrue(Utilitario.CHECKSTYLE.soJava() && Utilitario.PMD.soJava() && Utilitario.SPOTBUGS.soJava());
        assertFalse(Utilitario.SEMGREP.soJava());
    }
}
