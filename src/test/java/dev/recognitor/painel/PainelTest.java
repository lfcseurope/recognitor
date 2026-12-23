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

        @Override
        public boolean chavesComErro() {
            return true;
        }

        @Override
        public List<JsonNode> propostas() {
            return List.of(JSON.createObjectNode().put("numero", 1).put("caminho", "src/Novo.java")
                    .put("motivo", "o achado pede uma classe").put("agente", "local"));
        }

        @Override
        public String decidirProposta(int numero, boolean aprovar) {
            if (numero == 9) {
                throw new IllegalStateException("proposta 9: src/X.java já existe");
            }
            decisoes.add(numero + (aprovar ? " aprovada" : " recusada"));
            return "proposta " + numero + (aprovar ? " aprovada" : " recusada");
        }
    }

    final List<String> decisoes = new java.util.concurrent.CopyOnWriteArrayList<>();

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
    void painelAceitaOsAgentesNovos() throws Exception {
        for (String a : List.of("openai", "gemini", "anthropic", "codex", "agy")) {
            assertEquals(202, post("/corrigir", "{\"agente\":\"" + a + "\"}", token, null).statusCode(), a);
            esperarTerminar();
        }
    }

    @Test
    void painelRecusaAgenteDesconhecido() throws Exception {
        assertTrue(post("/corrigir", "{\"agente\":\"hermes\"}", token, null).statusCode() >= 400);
    }

    @Test
    void painelListaPropostas() throws Exception {
        JsonNode e = JSON.readTree(get("/estado?t=" + token).body());
        assertEquals("src/Novo.java", e.at("/propostas/0/caminho").asText());
        assertEquals("src/Novo.java", JSON.readTree(get("/propostas?t=" + token).body()).at("/0/caminho").asText());
        assertEquals(403, get("/propostas").statusCode());
        String html = get("/?t=" + token).body();
        assertTrue(html.contains("id=\"propostas\""), "a caixa das propostas");
        assertTrue(html.contains("value=\"openai\"") && html.contains("value=\"anthropic\""), "agentes novos");
    }

    @Test
    void painelAprovaRecusaProposta() throws Exception {
        HttpResponse<String> r = post("/proposta", "{\"numero\":1,\"aprovar\":true}", token, null);
        assertEquals(200, r.statusCode());
        assertTrue(r.body().contains("aprovada"), r.body());
        assertEquals(200, post("/proposta", "{\"numero\":2,\"aprovar\":false}", token, null).statusCode());
        assertEquals(List.of("1 aprovada", "2 recusada"), decisoes);
        assertEquals(403, post("/proposta", "{\"numero\":1,\"aprovar\":true}", "errado", null).statusCode());
    }

    void esperarTerminar() throws Exception {
        for (int i = 0; i < 100; i++) {
            if ("terminou".equals(JSON.readTree(get("/trabalho?t=" + token).body()).path("estado").asText())) {
                return;
            }
            Thread.sleep(50);
        }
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

    @Test
    void propostaQueJaExisteResponde409ComMensagem() throws Exception {
        HttpResponse<String> r = post("/proposta", "{\"numero\":9,\"aprovar\":true}", token, null);
        assertEquals(409, r.statusCode());
        assertTrue(r.body().contains("já existe"), r.body());
    }

    @Test
    void painelAvisaChavesComPermissaoErrada() throws Exception {
        JsonNode e = JSON.readTree(get("/estado?t=" + token).body());
        assertTrue(e.path("chaves_com_erro").asBoolean(), e.toString());
        assertTrue(get("/?t=" + token).body().contains("chaves com permissão errada"));
    }

    @Test
    void agentesPropriosSemLerChavesQuebradas() {
        RotinasPadrao.Disponiveis d = RotinasPadrao.proprios(() -> {
            throw new IllegalStateException("chmod 600");
        });
        assertEquals(List.of("local"), d.ids());
        assertTrue(d.chavesComErro());
        RotinasPadrao.Disponiveis ok = RotinasPadrao.proprios(() -> dev.recognitor.corretor.Chaves.ler(
                java.util.Map.of("RECOGNITOR_OPENAI_KEY", "k"), tmp.resolve("nao-existe")));
        assertEquals(List.of("local", "openai"), ok.ids());
        assertFalse(ok.chavesComErro());
    }
}
