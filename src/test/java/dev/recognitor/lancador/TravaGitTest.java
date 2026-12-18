package dev.recognitor.lancador;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.recognitor.comum.Executor;
import dev.recognitor.comum.ProcessoExecutor;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A trava no git: nenhum commit (nem push) de conteúdo que não foi aprovado. */
class TravaGitTest {

    @TempDir
    Path tmp;
    Path dados;
    Path repo;
    Path remoto;
    List<String> recognitor;
    final Executor ex = new ProcessoExecutor();

    @BeforeEach
    void preparar() throws IOException {
        dados = tmp.resolve("dados");
        Path script = Files.createDirectories(tmp.resolve("bin")).resolve("recognitor");
        Files.writeString(script, "#!/bin/sh\nRECOGNITOR_DADOS='" + dados + "' exec java -cp '"
                + System.getProperty("java.class.path") + "' dev.recognitor.Recognitor \"$@\"\n");
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
        recognitor = List.of(script.toString());
        repo = novoRepo("Meu Projeto Ação");
    }

    Path novoRepo(String nome) throws IOException {
        Path r = Files.createDirectories(tmp.resolve(nome));
        git(r, 0, "init", "-q", "-b", "main");
        return r;
    }

    Executor.Resultado git(Path r, int esperado, String... args) throws IOException {
        List<String> cmd = new ArrayList<>(List.of("git", "-c", "user.name=t", "-c", "user.email=t@t",
                "-c", "commit.gpgsign=false"));
        cmd.addAll(List.of(args));
        Executor.Resultado res = ex.rodar(cmd, r, Duration.ofSeconds(60), null);
        if (esperado >= 0) {
            assertEquals(esperado, res.codigo(), res.stderrFim());
        }
        return res;
    }

    String arvore() throws IOException {
        return new Git(ex).arvoreDoIndex(repo);
    }

    void aprovar() throws IOException {
        new Aprovacoes(dados).gravar(repo, arvore(), tmp.resolve("relatorio.md"));
    }

    void prepararArquivo(String arquivo, String conteudo) throws IOException {
        Files.writeString(repo.resolve(arquivo), conteudo);
        git(repo, 0, "add", arquivo);
    }

    @Test
    void commitSemAprovacaoEhRecusado() throws IOException {
        TravaGit.instalar(repo, recognitor);
        prepararArquivo("a.txt", "a\n");
        Executor.Resultado r = git(repo, -1, "commit", "-q", "-m", "x");
        assertNotEquals(0, r.codigo());
        assertTrue(r.stderrFim().contains("este conteúdo não foi revisado"), r.stderrFim());
    }

    @Test
    void commitComAprovacaoDaMesmaArvorePassa() throws IOException {
        TravaGit.instalar(repo, recognitor);
        prepararArquivo("a.txt", "a\n");
        aprovar();
        git(repo, 0, "commit", "-q", "-m", "x");
    }

    @Test
    void mudancaDepoisDaRevisaoExigeNovaRevisao() throws IOException {
        TravaGit.instalar(repo, recognitor);
        prepararArquivo("a.txt", "a\n");
        aprovar();
        prepararArquivo("a.txt", "a mudado\n");
        assertNotEquals(0, git(repo, -1, "commit", "-q", "-m", "x").codigo());
    }

    @Test
    void pushDeCommitFeitoComNoVerifyEhRecusado() throws IOException {
        remoto = tmp.resolve("remoto.git");
        git(tmp, 0, "init", "-q", "--bare", remoto.toString());
        git(repo, 0, "remote", "add", "origin", remoto.toString());
        TravaGit.instalar(repo, recognitor);
        prepararArquivo("a.txt", "a\n");
        aprovar();
        git(repo, 0, "commit", "-q", "-m", "aprovado");
        prepararArquivo("b.txt", "b\n");
        git(repo, 0, "commit", "-q", "--no-verify", "-m", "pulou a trava");
        Executor.Resultado r = git(repo, -1, "push", "-q", "origin", "main");
        assertNotEquals(0, r.codigo());
        assertTrue(r.stderrFim().contains("este conteúdo não foi revisado"), r.stderrFim());
    }

    @Test
    void pushDeCommitsAprovadosPassa() throws IOException {
        remoto = tmp.resolve("remoto.git");
        git(tmp, 0, "init", "-q", "--bare", remoto.toString());
        git(repo, 0, "remote", "add", "origin", remoto.toString());
        TravaGit.instalar(repo, recognitor);
        prepararArquivo("a.txt", "a\n");
        aprovar();
        git(repo, 0, "commit", "-q", "-m", "aprovado");
        git(repo, 0, "push", "-q", "origin", "main");
    }

    @Test
    void naoSobrescreveGanchoAlheio() throws IOException {
        Path gancho = repo.resolve(".git/hooks/pre-commit");
        Files.writeString(gancho, "#!/bin/sh\necho meu gancho\n");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> TravaGit.instalar(repo, recognitor));
        assertTrue(e.getMessage().contains("pre-commit"), e.getMessage());
        assertEquals("#!/bin/sh\necho meu gancho\n", Files.readString(gancho, StandardCharsets.UTF_8));
    }

    @Test
    void reinstalarAtualizaProprioGancho() throws IOException {
        TravaGit.instalar(repo, recognitor);
        TravaGit.instalar(repo, recognitor);
        assertTrue(Files.readString(repo.resolve(".git/hooks/pre-push")).contains("# recognitor"));
    }

    @Test
    void conferirLevaMenosDeUmSegundo() throws IOException {
        prepararArquivo("a.txt", "a\n");
        aprovar();
        List<String> cmd = new ArrayList<>(recognitor);
        cmd.addAll(List.of("conferir", "--index"));
        ex.rodar(cmd, repo, Duration.ofSeconds(10), null);
        long t = System.nanoTime();
        Executor.Resultado r = ex.rodar(cmd, repo, Duration.ofSeconds(10), null);
        long ms = (System.nanoTime() - t) / 1_000_000;
        assertEquals(0, r.codigo(), r.stderrFim());
        assertTrue(ms < 1000, "conferir levou " + ms + " ms");
    }
}
