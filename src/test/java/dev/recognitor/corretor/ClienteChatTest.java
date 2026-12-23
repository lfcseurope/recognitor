package dev.recognitor.corretor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** O cliente do chat no formato da OpenAI, contra um servidor falso local. */
class ClienteChatTest {

    static final ObjectMapper JSON = new ObjectMapper();
    static final String RESPOSTA = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":null,"
            + "\"tool_calls\":[{\"id\":\"c1\",\"type\":\"function\",\"function\":{\"name\":\"ler\","
            + "\"arguments\":\"{\\\"arquivo\\\":\\\"A.java\\\"}\"}}]}}],"
            + "\"usage\":{\"prompt_tokens\":120,\"completion_tokens\":7}}";

    HttpServer servidor;
    final List<JsonNode> corpos = new ArrayList<>();
    final List<String> autorizacoes = new ArrayList<>();
    int status = 200;
    String resposta = RESPOSTA;

    @BeforeEach
    void subir() throws IOException {
        servidor = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        servidor.createContext("/v1/chat/completions", x -> {
            corpos.add(JSON.readTree(x.getRequestBody()));
            autorizacoes.add(x.getRequestHeaders().getFirst("Authorization"));
            byte[] b = resposta.getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(status, b.length);
            x.getResponseBody().write(b);
            x.close();
        });
        servidor.start();
    }

    @AfterEach
    void descer() {
        servidor.stop(0);
    }

    ClienteChat cliente(String chave) {
        String url = "http://" + InetAddress.getLoopbackAddress().getHostAddress() + ":"
                + servidor.getAddress().getPort() + "/v1";
        return new ClienteChat(new Provedor("openai", url, "modelo-x", chave), HttpClient.newHttpClient());
    }

    ArrayNode mensagens() {
        ArrayNode m = JSON.createArrayNode();
        m.addObject().put("role", "user").put("content", "corrija");
        return m;
    }

    ArrayNode ferramentas() {
        ArrayNode f = JSON.createArrayNode();
        f.addObject().put("type", "function").putObject("function").put("name", "ler");
        return f;
    }

    @Test
    void mandaModeloMensagensFerramentas() throws IOException {
        cliente("k").responder(mensagens(), ferramentas());
        JsonNode c = corpos.get(0);
        assertEquals("modelo-x", c.path("model").asText());
        assertEquals("corrija", c.at("/messages/0/content").asText());
        assertEquals("ler", c.at("/tools/0/function/name").asText());
        assertEquals("Bearer k", autorizacoes.get(0));
    }

    @Test
    void leChamadasTokens() throws IOException {
        Modelo.Resposta r = cliente("k").responder(mensagens(), ferramentas());
        assertEquals(1, r.chamadas().size());
        assertEquals("c1", r.chamadas().get(0).id());
        assertEquals("ler", r.chamadas().get(0).nome());
        assertEquals("{\"arquivo\":\"A.java\"}", r.chamadas().get(0).argumentos());
        assertEquals(120, r.tokensEntrada());
        assertEquals(7, r.tokensSaida());
        assertEquals("assistant", r.mensagem().path("role").asText());
    }

    @Test
    void semChaveNaoMandaAuthorization() throws IOException {
        cliente("").responder(mensagens(), ferramentas());
        assertNull(autorizacoes.get(0));
    }

    @Test
    void erroNaoMostraChave() {
        status = 401;
        resposta = "{\"error\":\"chave invalida\"}";
        IOException e = assertThrows(IOException.class, () -> cliente("sk-segredo").responder(mensagens(),
                ferramentas()));
        assertTrue(e.getMessage().contains("401"), e.getMessage());
        assertFalse(e.getMessage().contains("sk-segredo"), e.getMessage());
    }
}
