package dev.recognitor.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recognitor.lancador.Lancador;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** As revisões pedidas pelo MCP: uma por vez, cada uma numa thread. */
final class Trabalhos {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> VEREDITOS = List.of("APROVADO", "REPROVADO", "INCOMPLETO", "ERRO");

    /** Uma revisão. */
    private static final class Trabalho implements Lancador.Progresso {
        final AtomicReference<String> estado = new AtomicReference<>("montando");
        final AtomicReference<Path> pasta = new AtomicReference<>();
        final AtomicInteger codigo = new AtomicInteger(-1);
        final ByteArrayOutputStream mensagens = new ByteArrayOutputStream();

        @Override
        public void fase(String fase) {
            estado.set(fase);
        }

        @Override
        public void saida(Path p) {
            pasta.set(p);
        }
    }

    private final ServidorMcp.Revisor revisor;
    private final Map<String, Trabalho> todos = new ConcurrentHashMap<>();
    private String emAndamento;

    Trabalhos(ServidorMcp.Revisor revisor) {
        this.revisor = revisor;
    }

    /** Começa uma revisão e devolve o id; recusa se outra estiver em andamento. */
    synchronized String comecar(Path projeto, Lancador.Opcoes o) {
        if (emAndamento != null) {
            throw new IllegalStateException("já há uma revisão em andamento: " + emAndamento);
        }
        String id = UUID.randomUUID().toString().substring(0, 8);
        Trabalho t = new Trabalho();
        todos.put(id, t);
        emAndamento = id;
        Thread.ofVirtual().name("recognitor-" + id).start(() -> rodar(id, t, projeto, o));
        return id;
    }

    private void rodar(String id, Trabalho t, Path projeto, Lancador.Opcoes o) {
        try (PrintStream out = new PrintStream(t.mensagens, true, StandardCharsets.UTF_8)) {
            int codigo = revisor.revisar(projeto, o, t, out);
            t.codigo.set(codigo);
            t.estado.set(codigo == 3 ? "erro" : "terminou");
        } catch (Exception e) {
            t.mensagens.writeBytes(("erro: " + e.getMessage()).getBytes(StandardCharsets.UTF_8));
            t.codigo.set(3);
            t.estado.set("erro");
        } finally {
            synchronized (this) {
                if (id.equals(emAndamento)) {
                    emAndamento = null;
                }
            }
        }
    }

    /** A situação de uma revisão. */
    ObjectNode situacao(String id) {
        Trabalho t = trabalho(id);
        ObjectNode r = JSON.createObjectNode().put("estado", t.estado.get());
        int codigo = t.codigo.get();
        if (codigo >= 0) {
            r.put("veredito", VEREDITOS.get(Math.min(codigo, 3)));
            r.put("resumo", t.mensagens.toString(StandardCharsets.UTF_8));
        }
        Path pasta = t.pasta.get();
        if (pasta != null) {
            r.put("relatorio", pasta.resolve("relatorio.md").toString());
        }
        return r;
    }

    /** A pasta do relatório de uma revisão; null se ainda não existe. */
    Path pasta(String id) {
        return trabalho(id).pasta.get();
    }

    private Trabalho trabalho(String id) {
        Trabalho t = todos.get(id);
        if (t == null) {
            throw new IllegalArgumentException("revisão desconhecida: " + id);
        }
        return t;
    }
}
