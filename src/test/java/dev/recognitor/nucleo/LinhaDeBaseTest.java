package dev.recognitor.nucleo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A linha de base separa os achados novos dos que o dono já aceitou como dívida. */
class LinhaDeBaseTest {

    @TempDir
    Path dir;

    static Achado pmd(int linha, String trecho) {
        return new Achado(Utilitario.PMD, "Error Prone/EmptyCatchBlock", "baixa", "ma_pratica", "src/A.java", linha,
                "msg", trecho, null);
    }

    static Achado dep(String pacote) {
        return new Achado(Utilitario.TRIVY, "CVE-1", "alta", "dependencia", "pom.xml", 0, "m", pacote, null);
    }

    LinhaDeBase base(List<Achado> aceitos) throws Exception {
        Path arq = dir.resolve(".recognitor/linha-de-base.json");
        Files.createDirectories(arq.getParent());
        LinhaDeBase.gravarProposta(aceitos, arq);
        return LinhaDeBase.ler(arq);
    }

    @Test
    void mesmoAchadoEmOutraLinhaContinuaAntigo() throws Exception {
        LinhaDeBase b = base(List.of(pmd(10, "  catch (Exception e) {}")));
        LinhaDeBase.Separacao s = b.separar(List.of(pmd(42, "catch  (Exception e) {}  ")));
        assertTrue(s.novos().isEmpty());
        assertEquals(1, s.antigos().size());
    }

    @Test
    void trechoMudadoViraNovo() throws Exception {
        LinhaDeBase b = base(List.of(pmd(10, "catch (Exception e) {}")));
        assertEquals(1, b.separar(List.of(pmd(10, "catch (IOException e) {}"))).novos().size());
    }

    @Test
    void propostaNaoTemSegredo() throws Exception {
        Achado seg = new Achado(Utilitario.TRUFFLEHOG, "Github", "alta", "segredo", "a.txt", 1, "m", "", "h");
        Path arq = dir.resolve("p.json");
        LinhaDeBase.gravarProposta(List.of(seg, pmd(1, "x")), arq);
        String json = Files.readString(arq);
        assertFalse(json.contains("TRUFFLEHOG") || json.contains("trufflehog") || json.contains("a.txt"), json);
        assertTrue(json.contains("\"versao\":1") || json.contains("\"versao\" : 1"), json);
    }

    @Test
    void semArquivoTudoNovo() {
        LinhaDeBase b = LinhaDeBase.ler(dir.resolve("nao-existe.json"));
        assertEquals(1, b.separar(List.of(pmd(1, "x"))).novos().size());
    }

    @Test
    void dependenciaUsaPacoteVersao() throws Exception {
        LinhaDeBase b = base(List.of(dep("lib@1.0")));
        assertTrue(b.separar(List.of(dep("lib@1.0"))).novos().isEmpty());
        assertEquals(1, b.separar(List.of(dep("lib@1.1"))).novos().size());
    }

    @Test
    void impressaoDaPropriaBaseNaoEhSegredo() throws Exception {
        Achado divida = pmd(3, "x");
        LinhaDeBase b = base(List.of(divida));
        String imp = LinhaDeBase.impressao(divida);
        Achado confusao = new Achado(Utilitario.TRUFFLEHOG, "Parsers", "alta", "segredo", LinhaDeBase.CAMINHO, 5,
                "m", "", Leitores.sha256(imp));
        assertTrue(b.ehImpressaoPropria(confusao), "o valor é uma impressão listada no próprio arquivo");
        Achado segredoColado = new Achado(Utilitario.TRUFFLEHOG, "Github", "alta", "segredo", LinhaDeBase.CAMINHO,
                9, "m", "", Leitores.sha256("um-segredo-de-verdade"));
        assertFalse(b.ehImpressaoPropria(segredoColado), "segredo colado no arquivo continua segredo");
        Achado foraDoArquivo = new Achado(Utilitario.TRUFFLEHOG, "Parsers", "alta", "segredo", "outro.json", 5, "m",
                "", Leitores.sha256(imp));
        assertFalse(b.ehImpressaoPropria(foraDoArquivo), "só vale para o arquivo da linha de base");
    }

    static String baseJson(String... impressoes) {
        StringBuilder b = new StringBuilder("{\"versao\":1,\"impressoes\":[");
        for (int i = 0; i < impressoes.length; i++) {
            b.append(i > 0 ? "," : "").append("{\"impressao\":\"").append(impressoes[i]).append("\"}");
        }
        return b.append("]}").toString();
    }

    @Test
    void encolherSoRemove(@TempDir Path d) throws Exception {
        Path arq = d.resolve("base.json");
        Path proposta = d.resolve("proposta.json");
        Files.writeString(arq, baseJson("a", "b"));
        Files.writeString(proposta, baseJson("b", "c"));
        assertEquals(1, LinhaDeBase.encolher(arq, proposta));
        String impressoes = new ObjectMapper().readTree(arq.toFile()).path("impressoes").toString();
        assertTrue(impressoes.contains("\"b\""), impressoes);
        assertFalse(impressoes.contains("\"a\"") || impressoes.contains("\"c\""), impressoes);
        assertFalse(Files.readString(arq).contains("\"c\""), "nunca acrescenta");
    }

    @Test
    void encolherSemBaseFalha(@TempDir Path d) throws Exception {
        Files.writeString(d.resolve("proposta.json"), baseJson("b"));
        assertThrows(IllegalArgumentException.class,
                () -> LinhaDeBase.encolher(d.resolve("base.json"), d.resolve("proposta.json")));
        assertFalse(Files.exists(d.resolve("base.json")));
    }

    @Test
    void encolherGuardaAsRemovidasParaNaoViraremSegredo(@TempDir Path d) throws Exception {
        Path arq = d.resolve("base.json");
        Path proposta = d.resolve("proposta.json");
        Files.writeString(arq, baseJson("a", "b"));
        Files.writeString(proposta, baseJson("b"));
        LinhaDeBase.encolher(arq, proposta);
        LinhaDeBase b = LinhaDeBase.ler(arq);
        Achado noHistorico = new Achado(Utilitario.TRUFFLEHOG, "Parsers", "alta", "segredo", LinhaDeBase.CAMINHO,
                17_669, "m", "", Leitores.sha256("a"));
        assertTrue(b.ehImpressaoPropria(noHistorico), "a impressão que saiu continua sendo do próprio arquivo");
        Achado antigoNaDivida = new Achado(Utilitario.PMD, "r", "baixa", "ma_pratica", "A.java", 1, "m", "x", null);
        assertEquals(1, b.separar(List.of(antigoNaDivida)).novos().size(), "removida não conta como dívida");
        LinhaDeBase.encolher(arq, proposta);
        assertEquals(1, Files.readString(arq).split("\"a\"", -1).length - 1, "sem repetir a removida");
    }
}
