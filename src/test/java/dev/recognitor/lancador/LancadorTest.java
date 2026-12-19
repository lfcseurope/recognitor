package dev.recognitor.lancador;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.recognitor.comum.Executor;
import dev.recognitor.comum.ProcessoExecutor;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** O lançador no host, com git de verdade e um Docker falso. */
class LancadorTest {

    @TempDir
    Path tmp;

    /** Docker falso: registra os comandos, olha o que foi montado e grava o veredito pedido. */
    static final class DockerFalso implements Executor {
        final Executor real = new ProcessoExecutor();
        final List<List<String>> docker = new ArrayList<>();
        final List<String> arquivosVistos = new ArrayList<>();
        int codigoVeredito;

        @Override
        public Resultado rodar(List<String> comando, Path dir, Duration prazo, Path stdout) throws IOException {
            if (!"docker".equals(comando.get(0))) {
                return real.rodar(comando, dir, prazo, stdout);
            }
            docker.add(comando);
            if (stdout != null) {
                Files.writeString(stdout, comando.contains("cat") ? "{\"semgrep\":\"1.0\"}" : "sha256:x");
            }
            if ("run".equals(comando.get(1)) && !comando.contains("--entrypoint")) {
                Path projeto = montagem(comando, "/trabalho/projeto");
                try (Stream<Path> s = Files.walk(projeto)) {
                    s.filter(Files::isRegularFile).forEach(p -> arquivosVistos.add(projeto.relativize(p).toString()));
                }
                String estado = List.of("APROVADO", "REPROVADO", "INCOMPLETO").get(codigoVeredito);
                Path saida = montagem(comando, "/saida");
                Files.writeString(saida.resolve("veredito.json"),
                        "{\"estado\":\"" + estado + "\",\"codigo\":" + codigoVeredito + "}");
                Files.writeString(saida.resolve("relatorio.json"), "{\"veredito\":\"" + estado + "\",\"motivos\":[],"
                        + "\"execucoes\":[],\"novos\":[],\"antigos_por_utilitario\":{}}");
            }
            return new Resultado(0, false, "");
        }

        List<String> run() {
            return docker.stream().filter(c -> "run".equals(c.get(1)) && !c.contains("--entrypoint")).findFirst()
                    .orElseThrow();
        }

        static Path montagem(List<String> cmd, String destino) {
            for (String a : cmd) {
                if (a.startsWith("type=bind,") && a.contains(",dst=" + destino)) {
                    return Path.of(a.substring(a.indexOf("src=") + 4, a.indexOf(",dst=")));
                }
            }
            throw new AssertionError("sem montagem " + destino + " em " + cmd);
        }
    }

    final DockerFalso docker = new DockerFalso();
    final ByteArrayOutputStream mensagens = new ByteArrayOutputStream();

    Lancador lancador() {
        return new Lancador(docker, tmp.resolve("dados"), tmp.resolve("recognitor.jar"),
                new PrintStream(mensagens, true, StandardCharsets.UTF_8));
    }

    void git(Path repo, String... args) throws IOException {
        List<String> cmd = new ArrayList<>(List.of("git", "-c", "user.name=t", "-c", "user.email=t@t",
                "-c", "commit.gpgsign=false", "-c", "core.hooksPath=/dev/null"));
        cmd.addAll(List.of(args));
        Executor.Resultado r = new ProcessoExecutor().rodar(cmd, repo, Duration.ofSeconds(30), null);
        assertEquals(0, r.codigo(), r.stderrFim());
    }

    Path repo(String nome) throws IOException {
        Path r = Files.createDirectories(tmp.resolve(nome));
        git(r, "init", "-q", "-b", "main");
        Files.writeString(tmp.resolve("recognitor.jar"), "jar");
        return r;
    }

    Path repoComCommit(String nome) throws IOException {
        Path r = repo(nome);
        Files.writeString(r.resolve("a.txt"), "a\n");
        git(r, "add", "a.txt");
        git(r, "commit", "-q", "-m", "um");
        return r;
    }

    String arg(List<String> cmd, String opcao) {
        return cmd.get(cmd.indexOf(opcao) + 1);
    }

    @Test
    void exportaSomenteIndex() throws IOException {
        Path r = repoComCommit("p");
        Files.writeString(r.resolve("b.txt"), "preparado\n");
        git(r, "add", "b.txt");
        Files.writeString(r.resolve("c.txt"), "não preparado\n");
        Files.writeString(r.resolve("a.txt"), "mudado e não preparado\n");
        assertEquals(0, lancador().revisar(r, new Lancador.Opcoes("dono", false, null, false)));
        assertTrue(docker.arquivosVistos.containsAll(List.of("a.txt", "b.txt")), docker.arquivosVistos.toString());
        assertFalse(docker.arquivosVistos.contains("c.txt"));
    }

    @Test
    void semRemotoUsaHistoricoInteiro() throws IOException {
        Path r = repoComCommit("p");
        lancador().revisar(r, new Lancador.Opcoes("dono", false, null, false));
        List<String> run = docker.run();
        assertEquals("", arg(run, "--base"));
        assertEquals("/repo", arg(run, "--repo-git"));
    }

    @Test
    void semCommitsAnalisaIndex() throws IOException {
        Path r = repo("p");
        Files.writeString(r.resolve("x.txt"), "x\n");
        git(r, "add", "x.txt");
        assertEquals(0, lancador().revisar(r, new Lancador.Opcoes("dono", false, null, false)));
        assertEquals(List.of("x.txt"), docker.arquivosVistos);
        assertFalse(docker.run().contains("--repo-git"), "sem commits não há histórico para o TruffleHog");
    }

    @Test
    void semGitAnalisaPastaComAviso() throws IOException {
        Path p = Files.createDirectories(tmp.resolve("solto"));
        Files.writeString(p.resolve("y.txt"), "y\n");
        Files.writeString(tmp.resolve("recognitor.jar"), "jar");
        assertEquals(0, lancador().revisar(p, new Lancador.Opcoes("dono", false, null, false)));
        assertEquals(List.of("y.txt"), docker.arquivosVistos);
        assertEquals("sem-git", arg(docker.run(), "--arvore"));
        assertTrue(mensagens.toString(StandardCharsets.UTF_8).contains("sem git"));
    }

    @Test
    void caminhoComEspacoAcento() throws IOException {
        Path r = repoComCommit("Meu Projeto Ação");
        assertEquals(0, lancador().revisar(r, new Lancador.Opcoes("dono", false, null, false)));
        assertTrue(docker.arquivosVistos.contains("a.txt"));
        assertTrue(arg(docker.run(), "--nome").contains("Meu-Projeto-Ação"), docker.run().toString());
    }

    @Test
    void comandoDockerTemAsTravas() throws IOException {
        Path r = repoComCommit("p");
        lancador().revisar(r, new Lancador.Opcoes("dono", false, null, false));
        String run = String.join(" ", docker.run());
        assertTrue(run.contains("--network none"), run);
        assertTrue(run.contains("--cap-drop ALL"), run);
        assertTrue(run.contains("no-new-privileges"), run);
        assertTrue(run.contains(",dst=/trabalho/projeto,readonly"), run);
        assertTrue(run.contains(",dst=/repo/.git,readonly"), run);
        for (String proibido : List.of(".ssh", ".claude", "docker.sock", ".env", ".config/gh")) {
            assertFalse(run.contains(proibido), proibido + " em " + run);
        }
    }

    @Test
    void segundaRevisaoAoMesmoTempoEhRecusada() throws Exception {
        Path r = repoComCommit("p");
        try (TravaUnica _ = TravaUnica.adquirir(tmp.resolve("dados"), "outro-projeto")) {
            assertEquals(3, lancador().revisar(r, new Lancador.Opcoes("dono", false, null, false)));
        }
        assertTrue(docker.docker.isEmpty());
        assertTrue(mensagens.toString(StandardCharsets.UTF_8).contains("outro-projeto"),
                mensagens.toString(StandardCharsets.UTF_8));
    }

    @Test
    void codigoDeSaidaVemDoVeredito() throws IOException {
        Path r = repoComCommit("p");
        docker.codigoVeredito = 1;
        assertEquals(1, lancador().revisar(r, new Lancador.Opcoes("dono", false, null, false)));
        String m = mensagens.toString(StandardCharsets.UTF_8);
        assertTrue(m.contains("Veredito: REPROVADO") && m.contains("relatorio.md"), m);
    }

    @Test
    void commitExistenteAnalisaArvoreDele() throws IOException {
        Path r = repoComCommit("p");
        Files.writeString(r.resolve("b.txt"), "b\n");
        git(r, "add", "b.txt");
        lancador().revisar(r, new Lancador.Opcoes("dono", false, "HEAD", false));
        assertEquals(List.of("a.txt"), docker.arquivosVistos);
    }

    @Test
    void respeitarSupressoesChegaAoRunner() throws IOException {
        Path r = repoComCommit("p");
        lancador().revisar(r, new Lancador.Opcoes("dono", false, null, true));
        assertEquals("sim", arg(docker.run(), "--respeitar-supressoes"));
    }

    @Test
    void worktreeUsaGitComumAprovaNoPrincipal() throws IOException {
        Path principal = repoComCommit("principal");
        Path wt = tmp.resolve("pasta-do-worktree");
        git(principal, "worktree", "add", "-q", "-b", "outra", wt.toString());
        assertEquals(0, lancador().revisar(wt, new Lancador.Opcoes("dono", false, null, false)));
        Path montado = DockerFalso.montagem(docker.run(), "/repo/.git");
        assertEquals(principal.resolve(".git").toRealPath(), montado.toRealPath());
        String arvore = new Git(new ProcessoExecutor()).arvoreDoIndex(wt);
        assertTrue(new Aprovacoes(tmp.resolve("dados")).existe(principal, arvore), "a aprovação vale no principal");
        assertEquals(Lancador.nomeDoProjeto(principal), Lancador.nomeDoProjeto(wt));
    }

    @Test
    void revisaoRegistraCaminhoDoProjeto() throws IOException {
        Path r = repoComCommit("p");
        lancador().revisar(r, new Lancador.Opcoes("dono", false, null, false));
        List<Projetos.Item> lista = Projetos.listar(tmp.resolve("dados"));
        assertEquals(1, lista.size(), lista.toString());
        assertEquals(r.toRealPath().toString(), lista.get(0).caminho());
        assertEquals("APROVADO", lista.get(0).ultimoVeredito());
    }

    List<List<String>> builds() {
        return docker.docker.stream().filter(c -> "build".equals(c.get(1))).toList();
    }

    @Test
    void primeiraRevisaoMontaUtilitariosDepoisCamadaDoJar() throws IOException {
        Path r = repoComCommit("p");
        lancador().revisar(r, new Lancador.Opcoes("dono", false, null, false));
        List<List<String>> b = builds();
        assertEquals(2, b.size(), b.toString());
        assertTrue(b.get(0).containsAll(List.of("--pull", "--no-cache")), b.get(0).toString());
        assertTrue(b.get(1).contains("BASE=recognitor-utilitarios:atual"), b.get(1).toString());
        assertFalse(b.get(1).contains("--pull"), "a base é local: nada a puxar");
        assertTrue(docker.run().contains("recognitor:atual"), docker.run().toString());
    }

    @Test
    void revisaoNaoApagaImagem() throws IOException {
        Path r = repoComCommit("p");
        lancador().revisar(r, new Lancador.Opcoes("dono", false, null, false));
        assertTrue(docker.docker.stream().noneMatch(c -> c.contains("rmi") && c.contains("recognitor:atual")),
                docker.docker.toString());
    }

    @Test
    void segundaRevisaoNaoMontaNada() throws IOException {
        Path r = repoComCommit("p");
        lancador().revisar(r, new Lancador.Opcoes("dono", false, null, false));
        lancador().revisar(r, new Lancador.Opcoes("dono", false, null, false));
        assertEquals(2, builds().size(), "os utilitários só mudam com recognitor atualizar");
    }

    @Test
    void jarMudadoSoRemontaCamadaDoJar() throws IOException {
        Path r = repoComCommit("p");
        lancador().revisar(r, new Lancador.Opcoes("dono", false, null, false));
        Files.writeString(tmp.resolve("recognitor.jar"), "jar novo, com correções");
        lancador().revisar(r, new Lancador.Opcoes("dono", false, null, false));
        List<List<String>> b = builds();
        assertEquals(3, b.size(), b.toString());
        assertFalse(b.get(2).contains("--no-cache"), "os utilitários ficam como estão");
        assertTrue(b.get(2).contains("BASE=recognitor-utilitarios:atual"), b.get(2).toString());
    }
}
