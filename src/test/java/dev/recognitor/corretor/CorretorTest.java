package dev.recognitor.corretor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recognitor.comum.ProcessoExecutor;
import dev.recognitor.nucleo.Config;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** O laço do agente de correção, com um modelo roteirizado. */
class CorretorTest {

    static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path tmp;
    Path repo;
    Ferramentas ferramentas;
    Path log;

    /** Modelo que devolve respostas prontas e guarda o que recebeu. */
    static final class Roteiro implements Modelo {
        final Deque<Resposta> respostas = new ArrayDeque<>();
        final List<ArrayNode> recebidas = new ArrayList<>();

        Roteiro chama(String nome, String argumentos, long entrada) {
            ObjectNode m = JSON.createObjectNode().put("role", "assistant");
            m.putArray("tool_calls").addObject().put("id", "c" + respostas.size()).put("type", "function")
                    .putObject("function").put("name", nome).put("arguments", argumentos);
            respostas.add(new Resposta(m, List.of(new Chamada("c" + respostas.size(), nome, argumentos)), entrada,
                    5));
            return this;
        }

        Roteiro fala(String texto) {
            respostas.add(new Resposta(JSON.createObjectNode().put("role", "assistant").put("content", texto),
                    List.of(), 10, 5));
            return this;
        }

        @Override
        public Resposta responder(ArrayNode mensagens, ArrayNode definicoes) {
            recebidas.add(mensagens.deepCopy());
            return respostas.isEmpty() ? new Resposta(JSON.createObjectNode().put("role", "assistant")
                    .put("content", "..."), List.of(), 1, 1) : respostas.poll();
        }
    }

    @BeforeEach
    void preparar() throws IOException {
        repo = Files.createDirectories(tmp.resolve("p"));
        ProcessoExecutor ex = new ProcessoExecutor();
        StringBuilder grande = new StringBuilder("class A {\n");
        for (int i = 0; i < 500; i++) {
            grande.append("    int campo").append(i).append(" = ").append(i).append(";\n");
        }
        Files.writeString(repo.resolve("A.java"), grande.append("}\n").toString());
        for (List<String> c : List.of(List.of("init", "-q", "-b", "main"), List.of("add", "-A"),
                List.of("commit", "-q", "-m", "um"))) {
            List<String> cmd = new ArrayList<>(List.of("git", "-C", repo.toString(), "-c", "user.name=t", "-c",
                    "user.email=t@t", "-c", "core.hooksPath=/dev/null"));
            cmd.addAll(c);
            assertEquals(0, ex.rodar(cmd, repo, Duration.ofSeconds(30), null).codigo());
        }
        ferramentas = new Ferramentas(repo, Set.of("A.java"), Config.ler(repo), ex,
                new Propostas(Files.createDirectories(tmp.resolve("rel"))), "local", 1);
        log = tmp.resolve("rel/lote.log");
    }

    @Test
    void terminaQuandoModeloChamaTerminar() throws IOException {
        Roteiro m = new Roteiro().chama("ler", "{\"arquivo\":\"A.java\",\"de\":1,\"ate\":3}", 100)
                .chama("trocar", "{\"arquivo\":\"A.java\",\"antigo\":\"int campo0 = 0;\","
                        + "\"novo\":\"private int campo0 = 0;\"}", 200)
                .chama("terminar", "{\"resumo\":\"pronto\"}", 300);
        Corretor.Resultado r = new Corretor(80, 400_000).corrigir("corrija", m, ferramentas, log);
        assertTrue(r.terminou(), r.toString());
        assertEquals(3, r.passos());
        assertEquals(600, r.tokensEntrada());
        assertEquals(15, r.tokensSaida());
        assertEquals("pronto", r.resumo());
        assertTrue(Files.readString(repo.resolve("A.java")).contains("private int campo0"));
    }

    @Test
    void paraNoLimiteDePassos() throws IOException {
        Roteiro m = new Roteiro();
        for (int i = 0; i < 10; i++) {
            m.chama("ler", "{\"arquivo\":\"A.java\"}", 10);
        }
        Corretor.Resultado r = new Corretor(4, 400_000).corrigir("corrija", m, ferramentas, log);
        assertFalse(r.terminou());
        assertEquals(4, r.passos());
        assertTrue(r.motivo().contains("passos"), r.motivo());
    }

    @Test
    void paraNoPrazoDoLote() throws IOException {
        Roteiro m = new Roteiro();
        for (int i = 0; i < 10; i++) {
            m.chama("ler", "{\"arquivo\":\"A.java\"}", 10);
        }
        Corretor.Resultado r = new Corretor(80, 400_000, Duration.ZERO).corrigir("corrija", m,
                ferramentas, log);
        assertFalse(r.terminou());
        assertEquals(1, r.passos());
        assertTrue(r.motivo().contains("prazo"), r.motivo());
    }

    @Test
    void paraNoLimiteDeTokens() throws IOException {
        Roteiro m = new Roteiro().chama("ler", "{\"arquivo\":\"A.java\"}", 900)
                .chama("ler", "{\"arquivo\":\"A.java\"}", 900).chama("ler", "{\"arquivo\":\"A.java\"}", 900);
        Corretor.Resultado r = new Corretor(80, 1000).corrigir("corrija", m, ferramentas, log);
        assertFalse(r.terminou());
        assertEquals(2, r.passos(), "para assim que a soma passa do teto");
        assertTrue(r.motivo().contains("tokens"), r.motivo());
    }

    @Test
    void tresRespostasSemFerramentaEncerram() throws IOException {
        Roteiro m = new Roteiro().fala("acho que").fala("talvez").fala("hum");
        Corretor.Resultado r = new Corretor(80, 400_000).corrigir("corrija", m, ferramentas, log);
        assertFalse(r.terminou());
        assertEquals(3, r.passos());
        assertTrue(r.motivo().contains("sem usar ferramenta"), r.motivo());
    }

    @Test
    void resultadoDaFerramentaVoltaAoModelo() throws IOException {
        Roteiro m = new Roteiro().chama("ler", "{\"arquivo\":\"A.java\",\"de\":1,\"ate\":1}", 10)
                .chama("terminar", "{\"resumo\":\"ok\"}", 10);
        new Corretor(80, 400_000).corrigir("corrija", m, ferramentas, log);
        ArrayNode segunda = m.recebidas.get(1);
        JsonNode ultima = segunda.get(segunda.size() - 1);
        assertEquals("tool", ultima.path("role").asText());
        assertEquals("c0", ultima.path("tool_call_id").asText());
        assertTrue(ultima.path("content").asText().contains("1: class A {"));
        assertEquals("system", segunda.get(0).path("role").asText());
        assertTrue(Corretor.INSTRUCOES.length() <= 1500, "instruções curtas");
    }

    @Test
    void logNaoTemConteudoInteiro() throws IOException {
        Roteiro m = new Roteiro().chama("ler", "{\"arquivo\":\"A.java\"}", 10).chama("terminar", "{}", 10);
        new Corretor(80, 400_000).corrigir("corrija", m, ferramentas, log);
        List<String> linhas = Files.readAllLines(log);
        assertEquals(2, linhas.size());
        JsonNode primeira = JSON.readTree(linhas.get(0));
        assertEquals("ler", primeira.path("ferramenta").asText());
        assertTrue(primeira.path("resultado").asText().length() <= 300);
        assertFalse(linhas.get(0).contains("campo399"));
    }
}
