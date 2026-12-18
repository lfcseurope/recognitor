package dev.recognitor.lancador;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** O histórico de cada projeto: revisões, correções e publicações. */
class HistoricoTest {

    @TempDir
    Path dados;

    @Test
    void registraDepoisLe() {
        Historico h = new Historico(dados, "proj");
        h.registrar("revisao", "cli", new ObjectMapper().createObjectNode().put("veredito", "REPROVADO"));
        h.registrar("revisao", "painel", new ObjectMapper().createObjectNode().put("veredito", "APROVADO"));
        h.registrar("publicacao", "painel", new ObjectMapper().createObjectNode().put("commit", "abc"));
        assertEquals(3, h.ler().size());
        assertEquals("APROVADO", h.ultimo("revisao").orElseThrow().path("veredito").asText());
        assertEquals("painel", h.ultimo("publicacao").orElseThrow().path("origem").asText());
        assertTrue(h.ultimo("correcao").isEmpty());
        assertTrue(h.ultimo("revisao").orElseThrow().hasNonNull("quando"));
    }

    @Test
    void linhaCorrompidaEhIgnorada() throws Exception {
        Historico h = new Historico(dados, "proj");
        h.registrar("revisao", "cli", new ObjectMapper().createObjectNode().put("veredito", "APROVADO"));
        Files.writeString(dados.resolve("proj/historico.jsonl"), "{quebrada\n", StandardOpenOption.APPEND);
        h.registrar("correcao", "cli", new ObjectMapper().createObjectNode().put("agente", "local"));
        assertEquals(2, h.ler().size());
    }
}
