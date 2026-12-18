package dev.recognitor.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** O servidor MCP assíncrono, com um lançador falso. */
class ServidorMcpTest {

    static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path dados;

    final CountDownLatch solta = new CountDownLatch(1);

    ServidorMcp servidor(int codigo) {
        return new ServidorMcp((projeto, o, progresso, out) -> {
            Path pasta = dados.resolve("p/2026-12-18-1000");
            Files.createDirectories(pasta);
            Files.writeString(pasta.resolve("relatorio.json"), "{\"veredito\":\"REPROVADO\",\"novos\":["
                    + "{\"utilitario\":\"semgrep\",\"severidade\":\"alta\",\"arquivo\":\"A.java\"},"
                    + "{\"utilitario\":\"pmd\",\"severidade\":\"baixa\",\"arquivo\":\"B.java\"}]}");
            progresso.saida(pasta);
            progresso.fase("analisando");
            out.println("Veredito: REPROVADO");
            solta.await(10, TimeUnit.SECONDS);
            return codigo;
        }, dados);
    }

    static JsonNode chamar(ServidorMcp s, int id, String metodo, String params) throws Exception {
        String resposta = s.tratar("{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"method\":\"" + metodo + "\",\"params\":"
                + params + "}");
        return JSON.readTree(resposta);
    }

    static JsonNode ferramenta(ServidorMcp s, String nome, String args) throws Exception {
        JsonNode r = chamar(s, 9, "tools/call", "{\"name\":\"" + nome + "\",\"arguments\":" + args + "}");
        return r.path("result");
    }

    static JsonNode texto(JsonNode resultado) throws Exception {
        return JSON.readTree(resultado.path("content").get(0).path("text").asText());
    }

    @Test
    void initializeListaQuatroFerramentas() throws Exception {
        ServidorMcp s = servidor(0);
        JsonNode init = chamar(s, 1, "initialize", "{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{}}");
        assertEquals("2025-06-18", init.at("/result/protocolVersion").asText());
        assertEquals("recognitor", init.at("/result/serverInfo/name").asText());
        assertTrue(init.at("/result/capabilities/tools").isObject());
        assertEquals(null, s.tratar("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}"));
        JsonNode lista = chamar(s, 2, "tools/list", "{}");
        assertEquals(4, lista.at("/result/tools").size());
        assertEquals("recognitor.situacao_projeto", lista.at("/result/tools/3/name").asText());
        assertEquals("recognitor.revisar", lista.at("/result/tools/0/name").asText());
    }

    @Test
    void revisarDevolveIdNaHora() throws Exception {
        ServidorMcp s = servidor(0);
        long t = System.nanoTime();
        JsonNode r = ferramenta(s, "recognitor.revisar", "{\"caminho\":\"/x\"}");
        assertTrue((System.nanoTime() - t) / 1_000_000 < 1000);
        assertTrue(texto(r).path("id").asText().length() > 4, r.toString());
        solta.countDown();
    }

    @Test
    void situacaoMostraVeredito() throws Exception {
        ServidorMcp s = servidor(1);
        String id = texto(ferramenta(s, "recognitor.revisar", "{\"caminho\":\"/x\"}")).path("id").asText();
        solta.countDown();
        JsonNode sit = null;
        for (int i = 0; i < 50; i++) {
            sit = texto(ferramenta(s, "recognitor.situacao", "{\"id\":\"" + id + "\"}"));
            if ("terminou".equals(sit.path("estado").asText())) {
                break;
            }
            Thread.sleep(50);
        }
        assertEquals("terminou", sit.path("estado").asText(), sit.toString());
        assertEquals("REPROVADO", sit.path("veredito").asText());
        assertTrue(sit.path("relatorio").asText().endsWith("relatorio.md"));
        assertTrue(sit.path("resumo").asText().contains("Veredito: REPROVADO"));
    }

    @Test
    void segundoRevisarRecusadoComIdEmAndamento() throws Exception {
        ServidorMcp s = servidor(0);
        String id = texto(ferramenta(s, "recognitor.revisar", "{\"caminho\":\"/x\"}")).path("id").asText();
        JsonNode r = ferramenta(s, "recognitor.revisar", "{\"caminho\":\"/y\"}");
        assertTrue(r.path("isError").asBoolean(), r.toString());
        assertTrue(r.path("content").get(0).path("text").asText().contains(id));
        solta.countDown();
    }

    @Test
    void relatorioFiltraPorGravidade() throws Exception {
        ServidorMcp s = servidor(0);
        solta.countDown();
        String id = texto(ferramenta(s, "recognitor.revisar", "{\"caminho\":\"/x\"}")).path("id").asText();
        Thread.sleep(200);
        JsonNode r = texto(ferramenta(s, "recognitor.relatorio",
                "{\"id\":\"" + id + "\",\"gravidade_minima\":\"media\"}"));
        assertEquals(1, r.path("novos").size());
        assertEquals("A.java", r.path("novos").get(0).path("arquivo").asText());
        JsonNode porPasta = texto(ferramenta(s, "recognitor.relatorio",
                "{\"pasta\":\"" + dados.resolve("p/2026-12-18-1000") + "\",\"utilitario\":\"pmd\"}"));
        assertEquals(1, porPasta.path("novos").size());
    }

    @Test
    void relatorioForaDaPastaDeDadosEhRecusado() throws Exception {
        ServidorMcp s = servidor(0);
        Path fora = Files.createTempDirectory("fora");
        Files.writeString(fora.resolve("relatorio.json"), "{}");
        JsonNode r = ferramenta(s, "recognitor.relatorio", "{\"pasta\":\"" + fora + "\"}");
        assertTrue(r.path("isError").asBoolean(), r.toString());
    }

    @Test
    void metodoDesconhecidoDaErroJsonRpc() throws Exception {
        assertEquals(-32601, chamar(servidor(0), 3, "nada", "{}").at("/error/code").asInt());
    }

    @Test
    void situacaoDoProjetoSemGitResponde() throws Exception {
        Path solto = Files.createDirectories(dados.resolve("solto"));
        JsonNode r = texto(ferramenta(servidor(0), "recognitor.situacao_projeto", "{\"caminho\":\"" + solto + "\"}"));
        assertEquals("sem git; commits não publicados: 0", r.path("resumo").asText());
    }
}
