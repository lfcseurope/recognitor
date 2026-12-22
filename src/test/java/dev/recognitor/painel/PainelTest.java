package dev.recognitor.painel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** O painel: só abre com o token, só aceita ações da própria página, e uma ação por vez. */
class PainelTest {

    static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path tmp;
    ServidorPainel servidor;
    URI base;
    String token;
    final HttpClient http = HttpClient.newHttpClient();
    final CountDownLatch soltar = new CountDownLatch(1);

    /** Rotinas falsas: revisar espera o teste soltar. */
    final class RotinasFalsas implements Rotinas {
        @Override
        public ObjectNode situacao() {
            return JSON.createObjectNode().put("resumo", "conteúdo preparado NÃO aprovado");
        }

        @Override
        public List<JsonNode> historico() {
            return List.of(JSON.createObjectNode().put("tipo", "revisao").put("veredito", "REPROVADO"));
        }

        @Override
        public List<String> agentes() {
            return List.of("local", "claude");
        }

        @Override
        public boolean podePublicarRemoto() {
            return false;
        }

        @Override
        public String revisar(boolean reusar, boolean respeitarSupressoes) throws IOException {
            try {
                soltar.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "APROVADO";
        }

        @Override
        public String corrigir(String agente, boolean antigos) {
            return "corrigido por " + agente + (antigos ? " com os antigos" : "");
        }

        @Override
        public String publicar(String modo, String mensagem) {
            return "publicado " + modo;
        }
    }

    @BeforeEach
    void iniciar() throws IOException {
        servidor = new ServidorPainel("proj", tmp, new RotinasFalsas(), 0);
        URI u = servidor.iniciar();
        token = u.getQuery().substring(2);
        base = URI.create("http://127.0.0.1:" + u.getPort());
    }

    @AfterEach
    void parar() {
        soltar.countDown();
        servidor.parar();
    }

    HttpResponse<String> get(String caminho) throws Exception {
        return http.send(HttpRequest.newBuilder(base.resolve(caminho)).build(), HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> post(String caminho, String corpo, String tokenUsado, String origem) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(base.resolve(caminho))
                .POST(HttpRequest.BodyPublishers.ofString(corpo)).header("Content-Type", "application/json");
        if (tokenUsado != null) {
            b.header("X-Recognitor-Token", tokenUsado);
        }
        if (origem != null) {
            b.header("Origin", origem);
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void paginaSoAbreComToken() throws Exception {
        assertEquals(403, get("/").statusCode());
        assertEquals(403, get("/?t=errado").statusCode());
        HttpResponse<String> r = get("/?t=" + token);
        assertEquals(200, r.statusCode());
        assertTrue(r.body().contains("Recognitor"));
        assertTrue(servidor.uri().toString().startsWith("http://127.0.0.1:"));
    }

    @Test
    void postSemTokenOuDeOutraOrigemEh403() throws Exception {
        assertEquals(403, post("/publicar", "{\"modo\":\"commit\",\"mensagem\":\"m\"}", null, null).statusCode());
        assertEquals(403, post("/publicar", "{\"modo\":\"commit\",\"mensagem\":\"m\"}", "errado", null).statusCode());
        assertEquals(403, post("/publicar", "{\"modo\":\"commit\",\"mensagem\":\"m\"}", token,
                "https://site-qualquer.example").statusCode());
        assertEquals(202, post("/publicar", "{\"modo\":\"commit\",\"mensagem\":\"m\"}", token,
                base.toString()).statusCode());
    }

    @Test
    void estadoTrazAgentesSituacao() throws Exception {
        HttpResponse<String> r = get("/estado?t=" + token);
        assertEquals(200, r.statusCode());
        JsonNode e = JSON.readTree(r.body());
        assertEquals("conteúdo preparado NÃO aprovado", e.at("/situacao/resumo").asText());
        assertEquals("local", e.at("/agentes/0").asText());
        assertFalse(e.path("pode_publicar_remoto").asBoolean());
        assertEquals("REPROVADO", e.at("/historico/0/veredito").asText());
        assertEquals(403, get("/estado").statusCode());
    }

    @Test
    void acaoEmAndamentoDa409() throws Exception {
        assertEquals(202, post("/revisar", "{\"reusar\":false,\"respeitar_supressoes\":false}", token, null)
                .statusCode());
        assertEquals(409, post("/corrigir", "{\"agente\":\"local\"}", token, null).statusCode());
        soltar.countDown();
        JsonNode t = null;
        for (int i = 0; i < 50; i++) {
            t = JSON.readTree(get("/trabalho?t=" + token).body());
            if ("terminou".equals(t.path("estado").asText())) {
                break;
            }
            Thread.sleep(100);
        }
        assertEquals("terminou", t.path("estado").asText(), t.toString());
        assertEquals("APROVADO", t.path("resultado").asText());
        assertEquals("revisar", t.path("acao").asText());
    }

    JsonNode esperarTrabalho() throws Exception {
        JsonNode t = null;
        for (int i = 0; i < 50; i++) {
            t = JSON.readTree(get("/trabalho?t=" + token).body());
            if ("terminou".equals(t.path("estado").asText())) {
                break;
            }
            Thread.sleep(100);
        }
        return t;
    }

    @Test
    void corrigirRepassaOsAntigos() throws Exception {
        assertEquals(202, post("/corrigir", "{\"agente\":\"claude\",\"antigos\":true}", token, null)
                .statusCode());
        assertEquals("corrigido por claude com os antigos", esperarTrabalho().path("resultado").asText());
    }

    @Test
    void corrigirSemAntigosContinuaSoComOsNovos() throws Exception {
        assertEquals(202, post("/corrigir", "{\"agente\":\"claude\"}", token, null).statusCode());
        assertEquals("corrigido por claude", esperarTrabalho().path("resultado").asText());
    }

    @Test
    void paginaTemPadroesMarcados() throws Exception {
        String html = get("/?t=" + token).body();
        assertTrue(html.contains("name=\"agente\" value=\"local\" checked"), "IA local marcada");
        assertTrue(html.contains("name=\"modo\" value=\"commit\" checked"), "só commit marcado");
        assertTrue(html.contains("id=\"respeitar\" type=\"checkbox\">"), "supressão desmarcada");
        assertTrue(html.contains("id=\"antigos\" type=\"checkbox\">"), "antigos desmarcado");
        assertFalse(html.contains("id=\"reusar\""), "a imagem só muda com recognitor atualizar");
        assertFalse(html.contains("{{"), "sem marcador sobrando");
    }
}
