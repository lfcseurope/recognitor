package dev.recognitor.corretor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.recognitor.comum.Executor;
import dev.recognitor.comum.ProcessoExecutor;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Arquivo novo de uma correção só é criado com a aprovação do dono. */
class PropostasTest {

    @TempDir
    Path tmp;
    Path repo;
    Path pasta;
    final Executor ex = new ProcessoExecutor();

    String git(String... args) throws IOException {
        Path out = tmp.resolve("git.out");
        List<String> cmd = new ArrayList<>(List.of("git", "-C", repo.toString(), "-c", "user.name=t", "-c",
                "user.email=t@t", "-c", "core.hooksPath=/dev/null"));
        cmd.addAll(List.of(args));
        assertEquals(0, ex.rodar(cmd, repo, Duration.ofSeconds(30), out).codigo());
        return Files.readString(out, StandardCharsets.UTF_8).strip();
    }

    @BeforeEach
    void preparar() throws IOException {
        repo = Files.createDirectories(tmp.resolve("p"));
        git("init", "-q", "-b", "main");
        Files.writeString(repo.resolve("A.java"), "class A {}\n");
        git("add", "-A");
        git("commit", "-q", "-m", "um");
        pasta = Files.createDirectories(tmp.resolve("rel"));
    }

    @Test
    void salvarNumeraEmOrdem() throws IOException {
        Propostas p = new Propostas(pasta);
        assertEquals(1, p.salvar("src/B.java", "class B {}\n", "achado pede classe nova", "local", 1));
        assertEquals(2, p.salvar("src/C.java", "class C {}\n", "outro", "codex", 2));
        Proposta b = p.pendentes().get(0);
        assertEquals("src/B.java", b.caminho());
        assertEquals("achado pede classe nova", b.motivo());
        assertEquals("local", b.agente());
        assertEquals("pendente", b.estado());
    }

    @Test
    void aprovarCriaPrepara() throws IOException {
        Propostas p = new Propostas(pasta);
        int n = p.salvar("src/B.java", "class B {}\n", "m", "local", 1);
        p.aprovar(n, repo, ex);
        assertEquals("class B {}\n", Files.readString(repo.resolve("src/B.java")));
        assertTrue(git("diff", "--cached", "--name-only").contains("src/B.java"));
        assertTrue(p.pendentes().isEmpty());
    }

    @Test
    void aprovarRecusaSeJaExiste() throws IOException {
        Propostas p = new Propostas(pasta);
        int n = p.salvar("A.java", "outro\n", "m", "local", 1);
        assertThrows(IllegalStateException.class, () -> p.aprovar(n, repo, ex));
        assertEquals("class A {}\n", Files.readString(repo.resolve("A.java")));
    }

    @Test
    void recusarNaoCria() throws IOException {
        Propostas p = new Propostas(pasta);
        int n = p.salvar("src/B.java", "class B {}\n", "m", "local", 1);
        p.recusar(n);
        assertFalse(Files.exists(repo.resolve("src/B.java")));
        assertTrue(p.pendentes().isEmpty());
        assertEquals("recusada", p.todas().get(0).estado());
    }

    @Test
    void pendentesSoListaAsPendentes() throws IOException {
        Propostas p = new Propostas(pasta);
        p.salvar("src/B.java", "b", "m", "local", 1);
        int c = p.salvar("src/C.java", "c", "m", "local", 1);
        p.recusar(c);
        assertEquals(List.of("src/B.java"), p.pendentes().stream().map(Proposta::caminho).toList());
    }

    @Test
    void aprovarRecusaCaminhoForaDoProjeto() throws IOException {
        Propostas p = new Propostas(pasta);
        int n = p.salvar("../fora.txt", "x", "m", "local", 1);
        assertThrows(IllegalArgumentException.class, () -> p.aprovar(n, repo, ex));
        assertFalse(Files.exists(tmp.resolve("fora.txt")));
    }

    @Test
    void aprovarRecusaPastaLinkParaFora() throws IOException {
        Path outro = Files.createDirectories(tmp.resolve("outro"));
        Files.createSymbolicLink(repo.resolve("docs"), outro);
        Propostas p = new Propostas(pasta);
        int n = p.salvar("docs/x.md", "x", "m", "local", 1);
        int g = p.salvar(".git/hooks/pre-commit", "x", "m", "local", 1);
        assertThrows(IllegalArgumentException.class, () -> p.aprovar(n, repo, ex));
        assertThrows(IllegalArgumentException.class, () -> p.aprovar(g, repo, ex));
        assertFalse(Files.exists(outro.resolve("x.md")));
        assertFalse(Files.exists(repo.resolve(".git/hooks/pre-commit")));
    }

    @Test
    void aprovarRecusaLinkPendente() throws IOException {
        Files.createSymbolicLink(repo.resolve("L.java"), tmp.resolve("nao-existe.java"));
        Propostas p = new Propostas(pasta);
        int n = p.salvar("L.java", "x", "m", "local", 1);
        assertThrows(IllegalStateException.class, () -> p.aprovar(n, repo, ex));
        assertFalse(Files.exists(tmp.resolve("nao-existe.java")));
    }

    @Test
    void binarioGuardadoEmBase64VoltaIgual() throws IOException {
        Propostas p = new Propostas(pasta);
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0, (byte) 0xff, 0, 1};
        int n = p.salvarBytes("img/logo.png", png, "m", "codex", 1);
        String json = Files.readString(pasta.resolve(Propostas.PASTA).resolve(n + ".json"));
        assertTrue(json.contains("\"base64\" : true"), json);
        assertEquals(png.length, p.pendentes().get(0).bytes().length);
        p.aprovar(n, repo, ex);
        assertTrue(java.util.Arrays.equals(png, Files.readAllBytes(repo.resolve("img/logo.png"))));
    }

    @Test
    void textoContinuaTexto() throws IOException {
        Propostas p = new Propostas(pasta);
        int n = p.salvarBytes("src/B.java", "class B {}\n".getBytes(StandardCharsets.UTF_8), "m", "codex", 1);
        assertEquals("class B {}\n", p.pendentes().get(0).conteudo());
        String json = Files.readString(pasta.resolve(Propostas.PASTA).resolve(n + ".json"));
        assertFalse(json.contains("\"base64\" : true"), json);
    }
}
