package dev.recognitor.lancador;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** O recognitor versoes: as versões da imagem e as últimas publicadas, como um apt update. */
class UltimasVersoesTest {

    @Test
    void normalizaAsEtiquetasDeCadaProjeto() {
        assertEquals("0.68.1", UltimasVersoes.normalizar("v0.68.1"));
        assertEquals("7.20.0", UltimasVersoes.normalizar("pmd_releases/7.20.0"));
        assertEquals("12.3.0", UltimasVersoes.normalizar("checkstyle-12.3.0"));
        assertEquals("4.9.8", UltimasVersoes.normalizar("4.9.8"));
    }

    @Test
    void buscaPypiGithub() {
        Map<String, String> v = UltimasVersoes.buscar(url -> url.contains("pypi")
                ? "{\"info\":{\"version\":\"1.150.0\"}}"
                : url.contains("pmd/pmd") ? "{\"tag_name\":\"pmd_releases/7.21.0\"}" : "{\"tag_name\":\"v9.9.9\"}");
        assertEquals("1.150.0", v.get("semgrep"));
        assertEquals("7.21.0", v.get("pmd"));
        assertEquals("9.9.9", v.get("trivy"));
        assertEquals(UltimasVersoes.UTILITARIOS, v.keySet().stream().toList());
    }

    @Test
    void semRespostaFicaInterrogacao() {
        Map<String, String> v = UltimasVersoes.buscar(url -> {
            throw new IOException("sem rede");
        });
        assertEquals("?", v.get("trivy"));
    }

    String mostrar(Optional<ImagemLocal.Estado> atual, Map<String, String> disponiveis) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        UltimasVersoes.mostrar(atual, disponiveis, new PrintStream(b, true, StandardCharsets.UTF_8));
        return b.toString(StandardCharsets.UTF_8);
    }

    @Test
    void mostraAtualDisponivelQuantasAtualizacoes() throws IOException {
        var versoes = new ObjectMapper().readTree("{\"semgrep\":\"1.0\",\"trivy\":\"0.60\",\"pmd\":\"7.0\"}");
        var estado = new ImagemLocal.Estado(Instant.now().toString(), "h", versoes);
        String m = mostrar(Optional.of(estado), Map.of("semgrep", "1.1", "trivy", "0.60", "pmd", "?"));
        assertTrue(m.contains("semgrep") && m.contains("1.0") && m.contains("1.1") && m.contains("← nova"), m);
        assertTrue(m.contains("1 atualização disponível"), m);
        assertTrue(m.contains("recognitor atualizar"), m);
    }

    @Test
    void tudoEmDiaDiz() throws IOException {
        var versoes = new ObjectMapper().readTree("{\"semgrep\":\"1.0\"}");
        String m = mostrar(Optional.of(new ImagemLocal.Estado(Instant.now().toString(), "h", versoes)),
                Map.of("semgrep", "1.0"));
        assertTrue(m.contains("na última versão"), m);
    }

    @Test
    void semImagemAvisa() {
        String m = mostrar(Optional.empty(), Map.of("semgrep", "1.0"));
        assertTrue(m.contains("ainda não há imagem"), m);
    }
}
