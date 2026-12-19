package dev.recognitor.lancador;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.recognitor.comum.Executor;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A imagem guardada: montada só no recognitor atualizar, com a camada do jar refeita quando o jar muda. */
class ImagemLocalTest {

    @TempDir
    Path tmp;

    final List<List<String>> comandos = new ArrayList<>();
    final ByteArrayOutputStream saida = new ByteArrayOutputStream();
    String versoes = "{\"semgrep\":\"1.0\",\"trivy\":\"0.60\"}";
    int codigoBuild;
    String imagens = "";

    /** Docker falso: o build devolve o código pedido; cat devolve as versões; images devolve a lista. */
    final Executor docker = (comando, dir, prazo, stdout) -> {
        comandos.add(comando);
        String resposta = "";
        int codigo = 0;
        if ("build".equals(comando.get(1))) {
            codigo = codigoBuild;
        } else if (comando.contains("cat")) {
            resposta = versoes;
        } else if ("images".equals(comando.get(1))) {
            resposta = imagens;
        } else if (comando.contains("inspect")) {
            resposta = "sha256:" + comando.get(comando.size() - 1);
        }
        if (stdout != null) {
            Files.writeString(stdout, resposta);
        }
        return new Executor.Resultado(codigo, false, "");
    };

    ImagemLocal imagem() throws IOException {
        Path jar = tmp.resolve("recognitor.jar");
        if (!Files.exists(jar)) {
            Files.writeString(jar, "jar");
        }
        return new ImagemLocal(docker, tmp.resolve("dados"), jar, new PrintStream(saida, true, StandardCharsets.UTF_8),
                "recognitor");
    }

    String mensagens() {
        return saida.toString(StandardCharsets.UTF_8);
    }

    @Test
    void atualizarGuardaVersoesMostraDiferencas() throws IOException {
        assertEquals(0, imagem().atualizar());
        assertEquals("1.0", imagem().estado().orElseThrow().versoes().path("semgrep").asText());
        versoes = "{\"semgrep\":\"1.1\",\"trivy\":\"0.60\"}";
        saida.reset();
        assertEquals(0, imagem().atualizar());
        String m = mensagens();
        assertTrue(m.contains("semgrep: 1.0 → 1.1"), m);
        assertTrue(m.contains("trivy: 0.60 (igual)"), m);
        assertEquals("1.1", imagem().estado().orElseThrow().versoes().path("semgrep").asText());
    }

    @Test
    void atualizarQueFalhaMantemImagemAnterior() throws IOException {
        imagem().atualizar();
        comandos.clear();
        codigoBuild = 1;
        String antes = imagem().estado().orElseThrow().quando();
        assertEquals(3, imagem().atualizar());
        assertEquals(antes, imagem().estado().orElseThrow().quando());
        assertTrue(comandos.stream().noneMatch(c -> "tag".equals(c.get(1))), comandos.toString());
        assertTrue(mensagens().contains("a anterior continua"), mensagens());
    }

    @Test
    void atualizarApagaImagensAntigasDeCadaRevisao() throws IOException {
        imagens = "recognitor:20261218143744\nrecognitor:atual\nrecognitor:20261219000501\noutra:1\n";
        imagem().atualizar();
        List<String> rmi = comandos.stream().filter(c -> "rmi".equals(c.get(1))).map(c -> c.get(c.size() - 1))
                .toList();
        assertTrue(rmi.containsAll(List.of("recognitor:20261218143744", "recognitor:20261219000501")), rmi.toString());
        assertFalse(rmi.contains("recognitor:atual") || rmi.contains("outra:1"), rmi.toString());
    }

    @Test
    void semEstadoNaoHaVersoes() throws IOException {
        assertTrue(imagem().estado().isEmpty());
    }

    @Test
    void comandoDaCamadaDoJarUsaBaseLocal() {
        List<String> c = Imagem.comandoBuildRevisao("recognitor:atual", "recognitor-utilitarios:atual", Path.of("/c"));
        assertTrue(c.contains("BASE=recognitor-utilitarios:atual"), c.toString());
        assertFalse(c.contains("--pull") || c.contains("--no-cache"), c.toString());
    }
}
