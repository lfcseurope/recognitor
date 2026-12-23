package dev.recognitor.corretor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** O {@link Modelo} de verdade: POST em {url}/chat/completions, o formato que todos os provedores aceitam. */
public final class ClienteChat implements Modelo {

    /** Prazo de uma chamada: a IA local pode levar minutos para ler o prompt. */
    static final Duration PRAZO = Duration.ofMinutes(10);

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Provedor provedor;
    private final HttpClient http;

    /** Cria o cliente. */
    public ClienteChat(Provedor provedor, HttpClient http) {
        this.provedor = provedor;
        this.http = http;
    }

    @Override
    public Resposta responder(ArrayNode mensagens, ArrayNode ferramentas) throws IOException {
        ObjectNode corpo = JSON.createObjectNode().put("model", provedor.modelo());
        corpo.set("messages", mensagens);
        if (!ferramentas.isEmpty()) {
            corpo.set("tools", ferramentas);
            corpo.put("tool_choice", "auto");
        }
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(provedor.url() + "/chat/completions"))
                .timeout(PRAZO).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(corpo)));
        if (!provedor.chave().isEmpty()) {
            req.header("Authorization", "Bearer " + provedor.chave());
        }
        HttpResponse<String> r;
        try {
            r = http.send(req.build(), HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(provedor.id() + ": chamada interrompida", e);
        }
        if (r.statusCode() != 200) {
            String b = r.body() == null ? "" : r.body();
            if (!provedor.chave().isEmpty()) {
                b = b.replace(provedor.chave(), "***");
            }
            throw new IOException(provedor.id() + " respondeu " + r.statusCode() + ": "
                    + b.substring(0, Math.min(300, b.length())));
        }
        JsonNode d = JSON.readTree(r.body());
        JsonNode m = d.at("/choices/0/message");
        if (!m.isObject()) {
            throw new IOException(provedor.id() + " respondeu sem mensagem");
        }
        List<Chamada> chamadas = new ArrayList<>();
        for (JsonNode c : m.path("tool_calls")) {
            chamadas.add(new Chamada(c.path("id").asText(), c.at("/function/name").asText(),
                    c.at("/function/arguments").asText("{}")));
        }
        ObjectNode mensagem = (ObjectNode) m;
        mensagem.put("role", "assistant");
        return new Resposta(mensagem, chamadas, d.at("/usage/prompt_tokens").asLong(0),
                d.at("/usage/completion_tokens").asLong(0));
    }
}
