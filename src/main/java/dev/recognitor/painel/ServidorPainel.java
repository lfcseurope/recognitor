package dev.recognitor.painel;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * O servidor do painel: só em 127.0.0.1, com token aleatório por sessão. Toda ação exige o token no cabeçalho e
 * vem da própria página (Origin ausente ou igual ao painel); o Host precisa ser o do painel (contra DNS rebinding).
 */
public final class ServidorPainel {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CABECALHO_TOKEN = "X-Recognitor-Token";
    private static final Set<String> AGENTES = Set.of("local", "openai", "gemini", "anthropic", "claude", "codex",
            "agy");
    private static final Set<String> MODOS = Set.of("commit", "push", "pr");
    private static final String RODANDO = "rodando";
    private static final SecureRandom ALEATORIO = new SecureRandom();

    private final String projeto;
    private final Path dados;
    private final Rotinas rotinas;
    private final int portaPedida;
    private final String token;
    private final AtomicReference<ObjectNode> trabalho = new AtomicReference<>(JSON.createObjectNode()
            .put("estado", "parado"));
    private HttpServer http;
    private ExecutorService threads;
    private URI uri;

    /**
     * Cria o servidor.
     *
     * @param projeto o nome do projeto
     * @param dados a pasta de dados do Recognitor (a página é gravada em dados/projeto/painel.html)
     * @param rotinas o que as ações acionam
     * @param porta a porta; 0 escolhe uma livre
     */
    public ServidorPainel(String projeto, Path dados, Rotinas rotinas, int porta) {
        this.projeto = projeto;
        this.dados = dados;
        this.rotinas = rotinas;
        this.portaPedida = porta;
        byte[] b = new byte[32];
        ALEATORIO.nextBytes(b);
        this.token = HexFormat.of().formatHex(b);
    }

    /** Sobe o servidor, grava a página e devolve o endereço com o token. */
    public URI iniciar() throws IOException {
        http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), portaPedida), 0);
        threads = Executors.newVirtualThreadPerTaskExecutor();
        http.setExecutor(threads);
        http.createContext("/", this::tratar);
        http.start();
        uri = URI.create("http://127.0.0.1:" + http.getAddress().getPort() + "/?t=" + token);
        gravarPagina();
        return uri;
    }

    /** O endereço com o token. */
    public URI uri() {
        return uri;
    }

    /** Para o servidor. */
    public void parar() {
        if (http != null) {
            http.stop(0);
            threads.shutdownNow();
        }
    }

    private void gravarPagina() throws IOException {
        Path pasta = Files.createDirectories(dados.resolve(projeto));
        Path pagina = pasta.resolve("painel.html");
        Files.deleteIfExists(pagina);
        Files.createFile(pagina, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(pagina, Pagina.gerar(projeto, token));
    }

    private void tratar(HttpExchange x) throws IOException {
        try (x) {
            try {
                atender(x);
            } catch (IllegalArgumentException e) {
                responder(x, 400, "text/plain", e.getMessage());
            } catch (IllegalStateException e) {
                responder(x, 409, "text/plain", e.getMessage());
            }
        }
    }

    /**
     * Atende o pedido; o erro de entrada vira 400 e o conflito (como aprovar arquivo que já existe) vira 409, em
     * quem chama, antes de fechar a conexão.
     */
    private void atender(HttpExchange x) throws IOException {
        if (!hostValido(x)) {
            responder(x, 403, "text/plain", "host não permitido");
            return;
        }
        String metodo = x.getRequestMethod();
        String caminho = x.getRequestURI().getPath();
        Map<String, String> q = consulta(x.getRequestURI().getRawQuery());
        if ("GET".equals(metodo)) {
            get(x, caminho, q);
        } else if ("POST".equals(metodo)) {
            post(x, caminho);
        } else {
            responder(x, 405, "text/plain", "método não permitido");
        }
    }

    private void get(HttpExchange x, String caminho, Map<String, String> q) throws IOException {
        if (!igual(q.get("t")) && !igual(x.getRequestHeaders().getFirst(CABECALHO_TOKEN))) {
            responder(x, 403, "text/plain", "token ausente ou errado");
            return;
        }
        switch (caminho) {
            case "/" -> responder(x, 200, "text/html", Pagina.gerar(projeto, token));
            case "/estado" -> responder(x, 200, "application/json", estado().toString());
            case "/trabalho" -> responder(x, 200, "application/json", trabalho.get().toString());
            case "/propostas" -> responder(x, 200, "application/json",
                    JSON.createArrayNode().addAll(rotinas.propostas()).toString());
            case "/relatorio" -> relatorio(x, q.get("caminho"));
            default -> responder(x, 404, "text/plain", "não encontrado");
        }
    }

    private void post(HttpExchange x, String caminho) throws IOException {
        String origem = x.getRequestHeaders().getFirst("Origin");
        String propria = "http://127.0.0.1:" + http.getAddress().getPort();
        if (!igual(x.getRequestHeaders().getFirst(CABECALHO_TOKEN)) || origem != null && !propria.equals(origem)) {
            responder(x, 403, "text/plain", "pedido recusado: token ou origem");
            return;
        }
        JsonNode corpo = JSON.readTree(x.getRequestBody().readNBytes(64 * 1024));
        if (corpo == null) {
            corpo = JSON.createObjectNode();
        }
        final JsonNode c = corpo;
        if ("/proposta".equals(caminho)) {
            if (!c.path("numero").canConvertToInt() || !c.path("aprovar").isBoolean()) {
                throw new IllegalArgumentException("numero e aprovar (true ou false) são obrigatórios");
            }
            String r = rotinas.decidirProposta(c.path("numero").asInt(), c.path("aprovar").asBoolean());
            responder(x, 200, "application/json", JSON.createObjectNode().put("resultado", r).toString());
            return;
        }
        boolean comecou = switch (caminho) {
            case "/revisar" -> comecar("revisar", () -> rotinas.revisar(c.path("reusar").asBoolean(false),
                    c.path("respeitar_supressoes").asBoolean(false)));
            case "/corrigir" -> {
                String agente = c.path("agente").asText("local");
                if (!AGENTES.contains(agente)) {
                    throw new IllegalArgumentException("agente desconhecido: " + agente);
                }
                boolean antigos = c.path("antigos").asBoolean(false);
                yield comecar("corrigir", () -> rotinas.corrigir(agente, antigos));
            }
            case "/publicar" -> {
                String modo = c.path("modo").asText("commit");
                String mensagem = c.path("mensagem").asText("");
                if (!MODOS.contains(modo) || mensagem.isBlank()) {
                    throw new IllegalArgumentException("modo (commit, push, pr) e mensagem são obrigatórios");
                }
                yield comecar("publicar", () -> rotinas.publicar(modo, mensagem));
            }
            default -> {
                responder(x, 404, "text/plain", "não encontrado");
                yield true;
            }
        };
        if (x.getResponseCode() == -1) {
            responder(x, comecou ? 202 : 409, "application/json", trabalho.get().toString());
        }
    }

    /** Começa uma ação longa, se não houver outra em andamento. */
    private synchronized boolean comecar(String acao, Callable<String> tarefa) {
        if (RODANDO.equals(trabalho.get().path("estado").asText())) {
            return false;
        }
        trabalho.set(JSON.createObjectNode().put("acao", acao).put("estado", RODANDO)
                .put("inicio", Instant.now().toString()));
        threads.submit(() -> {
            ObjectNode fim = JSON.createObjectNode().put("acao", acao).put("estado", "terminou")
                    .put("inicio", trabalho.get().path("inicio").asText()).put("fim", "");
            try {
                fim.put("resultado", tarefa.call());
            } catch (Exception e) {
                fim.put("resultado", "erro: " + e.getMessage());
            }
            fim.put("fim", Instant.now().toString());
            trabalho.set(fim);
        });
        return true;
    }

    private ObjectNode estado() throws IOException {
        ObjectNode e = JSON.createObjectNode().put("projeto", projeto);
        e.set("situacao", rotinas.situacao());
        e.putArray("historico").addAll(rotinas.historico());
        var ag = e.putArray("agentes");
        rotinas.agentes().forEach(ag::add);
        e.put("pode_publicar_remoto", rotinas.podePublicarRemoto());
        e.put("chaves_com_erro", rotinas.chavesComErro());
        e.putArray("propostas").addAll(rotinas.propostas());
        e.set("trabalho", trabalho.get());
        return e;
    }

    private void relatorio(HttpExchange x, String caminho) throws IOException {
        if (caminho == null) {
            throw new IllegalArgumentException("falta o caminho");
        }
        Path base = dados.toRealPath();
        Path arq = Path.of(caminho).toAbsolutePath().normalize();
        if (!Files.isRegularFile(arq) || !arq.toRealPath().startsWith(base)) {
            responder(x, 404, "text/plain", "relatório não encontrado");
            return;
        }
        responder(x, 200, "text/plain", Files.readString(arq.toRealPath(), StandardCharsets.UTF_8));
    }

    private boolean hostValido(HttpExchange x) {
        String host = x.getRequestHeaders().getFirst("Host");
        int porta = http.getAddress().getPort();
        return List.of("127.0.0.1:" + porta, "localhost:" + porta).contains(host);
    }

    private boolean igual(String recebido) {
        return recebido != null && MessageDigest.isEqual(recebido.getBytes(StandardCharsets.UTF_8),
                token.getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, String> consulta(String q) {
        Map<String, String> m = new HashMap<>();
        if (q == null) {
            return m;
        }
        for (String par : q.split("&")) {
            int i = par.indexOf('=');
            if (i > 0) {
                m.put(URLDecoder.decode(par.substring(0, i), StandardCharsets.UTF_8),
                        URLDecoder.decode(par.substring(i + 1), StandardCharsets.UTF_8));
            }
        }
        return m;
    }

    private static void responder(HttpExchange x, int codigo, String tipo, String corpo) throws IOException {
        x.getResponseHeaders().set("Content-Type", tipo + "; charset=utf-8");
        x.getResponseHeaders().set("Cache-Control", "no-store");
        x.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        x.getResponseHeaders().set("Content-Security-Policy",
                "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'");
        byte[] b = corpo.getBytes(StandardCharsets.UTF_8);
        x.sendResponseHeaders(codigo, b.length);
        try (OutputStream o = x.getResponseBody()) {
            o.write(b);
        }
    }
}
