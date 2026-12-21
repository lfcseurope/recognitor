package dev.recognitor.nucleo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A régua fixa decide o veredito. */
class ReguaTest {

    @TempDir
    Path projeto;

    static Achado achado(Utilitario u, String sev, String cat) {
        return new Achado(u, "regra", sev, cat, "src/A.java", 1, "msg", "x", null);
    }

    static Achado segredo(String arquivo, String hash) {
        return new Achado(Utilitario.TRUFFLEHOG, "Github", "alta", "segredo", arquivo, 1, "possível segredo", "", hash);
    }

    static List<Execucao> todasRodaram() {
        return List.of(new Execucao(Utilitario.SEMGREP, Execucao.Estado.RODOU, "", Duration.ofSeconds(1), "1.0"));
    }

    static Veredito julgar(List<Achado> novos, List<Achado> todos, Config c) {
        return Regua.julgar(novos, todos, todasRodaram(), c);
    }

    @Test
    void segredoAntigoReprova() {
        Veredito v = julgar(List.of(), List.of(segredo("a.txt", "h1")), Config.padrao());
        assertEquals(Veredito.Estado.REPROVADO, v.estado());
        assertEquals(1, v.codigoSaida());
    }

    @Test
    void falsoPositivoListadoNaoReprova() throws Exception {
        Files.writeString(projeto.resolve("recognitor.yml"),
                "falsos_positivos:\n  - { arquivo: a.txt, hash: h1, motivo: \"chave de teste\" }\n");
        Veredito v = julgar(List.of(), List.of(segredo("a.txt", "h1")), Config.ler(projeto));
        assertEquals(Veredito.Estado.APROVADO, v.estado());
    }

    @Test
    void falsoPositivoComHashDiferenteReprova() throws Exception {
        Files.writeString(projeto.resolve("recognitor.yml"),
                "falsos_positivos:\n  - { arquivo: a.txt, hash: h1, motivo: \"chave de teste\" }\n");
        Veredito v = julgar(List.of(), List.of(segredo("a.txt", "h2")), Config.ler(projeto));
        assertEquals(Veredito.Estado.REPROVADO, v.estado());
    }

    Config comGravidade(String sev) throws Exception {
        Files.writeString(projeto.resolve("recognitor.yml"), "reprova_a_partir_de: " + sev + "\n");
        return Config.ler(projeto);
    }

    @Test
    void gravidadeBaixaReprovaAvisosDeTodasAsCategorias() throws Exception {
        Config c = comGravidade("baixa");
        for (Achado a : List.of(achado(Utilitario.BEARER, "media", "seguranca"),
                achado(Utilitario.TRIVY, "baixa", "configuracao"), achado(Utilitario.SPOTBUGS, "media", "bug"),
                achado(Utilitario.TRIVY, "media", "dependencia"))) {
            assertEquals(Veredito.Estado.REPROVADO, julgar(List.of(a), List.of(a), c).estado(), a.toString());
        }
    }

    @Test
    void gravidadeCriticaSoBarraCritico() throws Exception {
        Config c = comGravidade("critica");
        Achado alta = achado(Utilitario.SEMGREP, "alta", "seguranca");
        Achado critica = achado(Utilitario.SEMGREP, "critica", "seguranca");
        assertEquals(Veredito.Estado.APROVADO, julgar(List.of(alta), List.of(alta), c).estado());
        assertEquals(Veredito.Estado.REPROVADO, julgar(List.of(critica), List.of(critica), c).estado());
    }

    @Test
    void maPraticaReprovaSempreQualquerQueSejaGravidade() throws Exception {
        Achado pmd = achado(Utilitario.PMD, "baixa", "ma_pratica");
        assertEquals(Veredito.Estado.REPROVADO, julgar(List.of(pmd), List.of(pmd), comGravidade("critica")).estado());
    }

    @Test
    void dependenciaCriticaAntigaReprovaMesmoComGravidadeCritica() throws Exception {
        Achado dep = achado(Utilitario.TRIVY, "critica", "dependencia");
        Veredito v = julgar(List.of(dep), List.of(dep), comGravidade("critica"));
        assertEquals(Veredito.Estado.REPROVADO, v.estado());
        assertEquals(1, v.motivos().size(), "o mesmo achado não pode aparecer duas vezes: " + v.motivos());
    }

    @Test
    void dependenciaCriticaAntigaReprova() {
        Achado dep = achado(Utilitario.TRIVY, "critica", "dependencia");
        assertEquals(Veredito.Estado.REPROVADO, julgar(List.of(), List.of(dep), Config.padrao()).estado());
    }

    @Test
    void dependenciaAltaNaoReprova() {
        Achado dep = achado(Utilitario.TRIVY, "alta", "dependencia");
        assertEquals(Veredito.Estado.APROVADO, julgar(List.of(dep), List.of(dep), Config.padrao()).estado());
    }

    @Test
    void segurancaNovaAltaReprovaMediaNao() {
        Achado alta = achado(Utilitario.SEMGREP, "alta", "seguranca");
        Achado media = achado(Utilitario.BEARER, "media", "seguranca");
        assertEquals(Veredito.Estado.REPROVADO, julgar(List.of(alta), List.of(alta), Config.padrao()).estado());
        assertEquals(Veredito.Estado.APROVADO, julgar(List.of(media), List.of(media), Config.padrao()).estado());
    }

    @Test
    void segurancaAntigaNaoReprova() {
        Achado alta = achado(Utilitario.SEMGREP, "alta", "seguranca");
        assertEquals(Veredito.Estado.APROVADO, julgar(List.of(), List.of(alta), Config.padrao()).estado());
    }

    @Test
    void checkstyleNovoBaixoReprovaPorPadrao() {
        Achado cs = achado(Utilitario.CHECKSTYLE, "baixa", "ma_pratica");
        Veredito v = julgar(List.of(cs), List.of(cs), Config.padrao());
        assertEquals(Veredito.Estado.REPROVADO, v.estado());
        assertTrue(v.motivos().get(0).contains("checkstyle"), v.motivos().toString());
    }

    @Test
    void checkstyleSoRelatorioNaoReprova() throws Exception {
        Files.writeString(projeto.resolve("recognitor.yml"), "checkstyle: { modo: so_relatorio }\n");
        Achado cs = achado(Utilitario.CHECKSTYLE, "baixa", "ma_pratica");
        assertEquals(Veredito.Estado.APROVADO, julgar(List.of(cs), List.of(cs), Config.ler(projeto)).estado());
    }

    @Test
    void pmdAntigoNaoReprova() {
        Achado pmd = achado(Utilitario.PMD, "media", "ma_pratica");
        assertEquals(Veredito.Estado.APROVADO, julgar(List.of(), List.of(pmd), Config.padrao()).estado());
    }

    @Test
    void spotbugsPrioridade2NaoReprova() {
        Achado media = achado(Utilitario.SPOTBUGS, "media", "bug");
        Achado alta = achado(Utilitario.SPOTBUGS, "alta", "bug");
        assertEquals(Veredito.Estado.APROVADO, julgar(List.of(media), List.of(media), Config.padrao()).estado());
        assertEquals(Veredito.Estado.REPROVADO, julgar(List.of(alta), List.of(alta), Config.padrao()).estado());
    }

    @Test
    void utilitarioQueFalhouDaIncompleto() {
        List<Execucao> ex = List.of(new Execucao(Utilitario.SPOTBUGS, Execucao.Estado.FALHOU,
                "dependência fora do cache", Duration.ZERO, ""));
        Veredito v = Regua.julgar(List.of(), List.of(), ex, Config.padrao());
        assertEquals(Veredito.Estado.INCOMPLETO, v.estado());
        assertEquals(2, v.codigoSaida());
        assertTrue(v.motivos().get(0).contains("dependência fora do cache"));
    }

    @Test
    void reprovadoVenceIncompleto() {
        List<Execucao> ex = List.of(new Execucao(Utilitario.SPOTBUGS, Execucao.Estado.FALHOU, "x", Duration.ZERO, ""));
        Achado cs = achado(Utilitario.CHECKSTYLE, "baixa", "ma_pratica");
        assertEquals(Veredito.Estado.REPROVADO, Regua.julgar(List.of(cs), List.of(cs), ex, Config.padrao()).estado());
    }

    @Test
    void naoSeAplicaNaoDaIncompleto() {
        List<Execucao> ex = List.of(new Execucao(Utilitario.PMD, Execucao.Estado.NAO_SE_APLICA, "sem Java",
                Duration.ZERO, ""));
        assertEquals(Veredito.Estado.APROVADO, Regua.julgar(List.of(), List.of(), ex, Config.padrao()).estado());
    }

    @Test
    void semAchadosAprova() {
        Veredito v = julgar(List.of(), List.of(), Config.padrao());
        assertEquals(Veredito.Estado.APROVADO, v.estado());
        assertEquals(0, v.codigoSaida());
    }

    @Test
    void excecaoListadaNaoReprova() throws Exception {
        Files.writeString(projeto.resolve("recognitor.yml"),
                "excecoes:\n  - { arquivo: src/A.java, regra: java.lang.audit.x, motivo: \"validado\" }\n");
        Achado a = new Achado(Utilitario.SEMGREP, "opt.recognitor.regras.java.lang.audit.x", "alta", "seguranca",
                "src/A.java", 1, "m", "x", null);
        assertEquals(Veredito.Estado.APROVADO, julgar(List.of(a), List.of(a), Config.ler(projeto)).estado());
    }

    @Test
    void excecaoNaoValeParaSegredo() throws Exception {
        Files.writeString(projeto.resolve("recognitor.yml"),
                "excecoes:\n  - { arquivo: a.txt, regra: Github, motivo: \"tentativa\" }\n");
        Achado s = segredo("a.txt", "h");
        assertEquals(Veredito.Estado.REPROVADO, julgar(List.of(s), List.of(s), Config.ler(projeto)).estado());
    }

    @Test
    void excecaoValeParaDependenciaSemCorrecao() throws Exception {
        Files.writeString(projeto.resolve("recognitor.yml"), "reprova_a_partir_de: baixa\n"
                + "excecoes:\n  - { arquivo: pom.xml, regra: CVE-2026-1, motivo: \"sem versão corrigida ainda\" }\n");
        Achado dep = new Achado(Utilitario.TRIVY, "CVE-2026-1", "media", "dependencia", "pom.xml", 0, "m",
                "lib@1.0", null);
        assertEquals(Veredito.Estado.APROVADO, julgar(List.of(dep), List.of(dep), Config.ler(projeto)).estado());
    }

    @Test
    void excecaoNaoValeParaDependenciaCritica() throws Exception {
        Files.writeString(projeto.resolve("recognitor.yml"),
                "excecoes:\n  - { arquivo: pom.xml, regra: CVE-2026-1, motivo: \"tentativa\" }\n");
        Achado dep = new Achado(Utilitario.TRIVY, "CVE-2026-1", "critica", "dependencia", "pom.xml", 0, "m",
                "lib@1.0", null);
        assertEquals(Veredito.Estado.REPROVADO, julgar(List.of(dep), List.of(dep), Config.ler(projeto)).estado());
    }
}
