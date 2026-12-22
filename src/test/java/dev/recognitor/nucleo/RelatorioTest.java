package dev.recognitor.nucleo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** O relatório para o dono e para as máquinas. */
class RelatorioTest {

    static final String RAW = "valor-falso-de-teste-que-nao-pode-vazar";

    @TempDir
    Path pasta;

    static final Relatorio.Cabecalho CAB = new Relatorio.Cabecalho("meu-projeto", "abc123",
            Instant.parse("2026-12-18T10:00:00Z"), "claude-code", false, false, "baixa (recognitor.yml)");

    static Achado segredo() {
        String linha = "{\"SourceMetadata\":{\"Data\":{\"Filesystem\":{\"file\":\"app.properties\",\"line\":4}}},"
                + "\"DetectorName\":\"Github\",\"Verified\":false,\"Raw\":\"" + RAW + "\"}";
        return Leitores.ler(Utilitario.TRUFFLEHOG, linha).get(0);
    }

    static Achado pmd() {
        return new Achado(Utilitario.PMD, "Error Prone/EmptyCatchBlock", "baixa", "ma_pratica", "src/A.java", 12,
                "Avoid empty catch blocks", "catch (E e) {}", null);
    }

    static Achado semgrep() {
        return new Achado(Utilitario.SEMGREP, "sql", "alta", "seguranca", "src/B.java", 3, "SQL concatenado", "", null);
    }

    static final List<Execucao> EX = List.of(
            new Execucao(Utilitario.PMD, Execucao.Estado.RODOU, "", Duration.ofSeconds(4), "7.9.0"),
            new Execucao(Utilitario.SPOTBUGS, Execucao.Estado.FALHOU, "dependência fora do cache", Duration.ZERO,
                    "4.9.8"));

    void escrever(List<Achado> novos, List<Achado> antigos, Veredito v) {
        Relatorio.escrever(pasta, CAB, v, EX, new LinhaDeBase.Separacao(novos, antigos), List.of());
    }

    @Test
    void mdTemAsSecoesNaOrdem() throws Exception {
        escrever(List.of(pmd(), semgrep()), List.of(pmd()),
                new Veredito(Veredito.Estado.REPROVADO, List.of("má prática em src/A.java:12")));
        String md = Files.readString(pasta.resolve("relatorio.md"));
        assertTrue(md.startsWith("# REPROVADO"), md);
        int anterior = -1;
        for (String secao : List.of("## Motivos", "## Refatorar agora", "## Novos achados",
                "## Utilitários que não rodaram", "## Falsos positivos aceitos", "## Dívida")) {
            int i = md.indexOf(secao);
            assertTrue(i > anterior, secao + " fora de ordem:\n" + md);
            anterior = i;
        }
        assertTrue(md.contains("src/A.java:12 — Error Prone/EmptyCatchBlock — Avoid empty catch blocks"), md);
        assertTrue(md.contains("pmd 7.9.0"), md);
        assertTrue(md.contains("dependência fora do cache"), md);
    }

    @Test
    void jsonListaOsAntigosComoOsNovos() throws Exception {
        escrever(List.of(semgrep()), List.of(pmd()), new Veredito(Veredito.Estado.APROVADO, List.of()));
        JsonNode j = new ObjectMapper().readTree(pasta.resolve("relatorio.json").toFile());
        assertEquals(1, j.path("antigos").size());
        assertEquals("src/A.java", j.path("antigos").get(0).path("arquivo").asText());
        assertEquals(1, j.path("antigos_por_utilitario").path("pmd").asInt());
    }

    @Test
    void jsonRelidoTemMesmoVeredito() throws Exception {
        escrever(List.of(semgrep()), List.of(), new Veredito(Veredito.Estado.REPROVADO, List.of("m")));
        JsonNode j = new ObjectMapper().readTree(pasta.resolve("relatorio.json").toFile());
        assertEquals("REPROVADO", j.path("veredito").asText());
        assertEquals(1, j.path("novos").size());
        assertEquals("meu-projeto", j.at("/cabecalho/projeto").asText());
        assertEquals("m", j.path("motivos").get(0).asText());
        assertTrue(Files.exists(pasta.resolve("linha-de-base-proposta.json")));
    }

    @Test
    void jsonMarcaAsExcecoesAceitasEntreOsNovos() throws Exception {
        Relatorio.escrever(pasta, CAB, new Veredito(Veredito.Estado.APROVADO, List.of()), EX,
                new LinhaDeBase.Separacao(List.of(pmd(), semgrep()), List.of()), List.of(), List.of(semgrep()));
        JsonNode novos = new ObjectMapper().readTree(pasta.resolve("relatorio.json").toFile()).path("novos");
        for (JsonNode a : novos) {
            boolean ehSemgrep = "semgrep".equals(a.path("utilitario").asText());
            assertEquals(ehSemgrep, a.path("excecao_aceita").asBoolean(false), a.toString());
        }
    }

    @Test
    void jsonMarcaOsFalsosPositivosAceitos() throws Exception {
        Achado s = segredo();
        Relatorio.escrever(pasta, CAB, new Veredito(Veredito.Estado.APROVADO, List.of()), EX,
                new LinhaDeBase.Separacao(List.of(s, pmd()), List.of()), List.of(s), List.of());
        JsonNode novos = new ObjectMapper().readTree(pasta.resolve("relatorio.json").toFile()).path("novos");
        for (JsonNode a : novos) {
            boolean ehSegredo = "segredo".equals(a.path("categoria").asText());
            assertEquals(ehSegredo, a.path("falso_positivo_aceito").asBoolean(false), a.toString());
        }
    }

    @Test
    void jsonMarcaAsExcecoesAceitasEntreOsAntigos() throws Exception {
        Relatorio.escrever(pasta, CAB, new Veredito(Veredito.Estado.APROVADO, List.of()), EX,
                new LinhaDeBase.Separacao(List.of(), List.of(semgrep())), List.of(), List.of(semgrep()));
        JsonNode antigos = new ObjectMapper().readTree(pasta.resolve("relatorio.json").toFile()).path("antigos");
        assertTrue(antigos.get(0).path("excecao_aceita").asBoolean(false), antigos.toString());
    }

    @Test
    void relatorioMostraGravidadeQueReprova() throws Exception {
        escrever(List.of(semgrep()), List.of(), new Veredito(Veredito.Estado.REPROVADO, List.of("m")));
        assertTrue(Files.readString(pasta.resolve("relatorio.md")).contains("- Reprova a partir de: baixa"));
        JsonNode j = new ObjectMapper().readTree(pasta.resolve("relatorio.json").toFile());
        assertEquals("baixa (recognitor.yml)", j.at("/cabecalho/reprova_a_partir_de").asText());
    }

    @Test
    void refatorarAgoraSoComMaPratica() throws Exception {
        escrever(List.of(semgrep()), List.of(), new Veredito(Veredito.Estado.REPROVADO, List.of("m")));
        String md = Files.readString(pasta.resolve("relatorio.md"));
        String refatorar = md.substring(md.indexOf("## Refatorar agora"), md.indexOf("## Novos achados"));
        assertFalse(refatorar.contains("src/B.java"), refatorar);
    }

    @Test
    void nenhumArquivoTemSegredo() throws Exception {
        Achado s = segredo();
        escrever(List.of(s), List.of(s), new Veredito(Veredito.Estado.REPROVADO, List.of("segredo")));
        try (Stream<Path> arquivos = Files.walk(pasta)) {
            for (Path p : arquivos.filter(Files::isRegularFile).toList()) {
                assertFalse(Files.readString(p).contains(RAW), "segredo vazou em " + p);
            }
        }
    }
}
