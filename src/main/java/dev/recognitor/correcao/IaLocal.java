package dev.recognitor.correcao;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Onde está a IA local (InferSSD, compatível com a API da OpenAI) e qual modelo usar.
 *
 * @param url a URL base, terminada em /v1
 * @param modelo o id do modelo
 */
public record IaLocal(String url, String modelo) {

    /** A URL padrão do InferSSD do Tantum (sobe o modelo sob demanda). */
    public static final String URL_PADRAO = "http://172.17.0.1:8792/v1";

    /**
     * A IA local configurada: RECOGNITOR_IA_LOCAL_URL e RECOGNITOR_IA_LOCAL_MODELO; sem o modelo, pergunta ao servidor
     * (/v1/models), o que sobe o modelo se ele estiver parado.
     */
    public static IaLocal padrao() {
        String url = valor("RECOGNITOR_IA_LOCAL_URL", URL_PADRAO);
        String modelo = valor("RECOGNITOR_IA_LOCAL_MODELO", "");
        if (modelo.isEmpty()) {
            modelo = perguntarModelo(url);
        }
        return new IaLocal(url, modelo);
    }

    private static String perguntarModelo(String url) {
        try (HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()) {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url + "/models")).timeout(Duration.ofMinutes(5))
                    .build();
            String corpo = http.send(req, HttpResponse.BodyHandlers.ofString()).body();
            return new ObjectMapper().readTree(corpo).at("/data/0/id").asText("");
        } catch (IOException e) {
            throw new IllegalStateException("a IA local não respondeu em " + url + ": " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrompido", e);
        }
    }

    private static String valor(String env, String padrao) {
        String v = System.getenv(env);
        return v == null || v.isBlank() ? padrao : v.strip();
    }
}
