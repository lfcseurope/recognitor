package dev.recognitor.publicacao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import dev.recognitor.comum.Executor;
import dev.recognitor.comum.ProcessoExecutor;
import dev.recognitor.lancador.Aprovacoes;
import dev.recognitor.lancador.Git;
import dev.recognitor.lancador.Historico;
import dev.recognitor.lancador.Lancador;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A publicação: só commit por padrão; push e PR só com permissão e sempre depois da aprovação. */
class PublicacaoTest {

    @TempDir
    Path tmp;
    Path repo;
    final Executor real = new ProcessoExecutor();

    /** Executor com git de verdade e gh falso, que responde com a permissão escolhida. */
    final class GhFalso implements Executor {
        final List<List<String>> gh = new ArrayList<>();
        String permissao = "WRITE";

        @Override
        public Resultado rodar(List<String> comando, Path dir, Duration prazo, Path stdout) throws IOException {
            if ("gh".equals(comando.get(0))) {
                gh.add(comando);
                if (stdout != null) {
                    String saida = comando.contains("viewerPermission") ? permissao
                            : "https://github.com/x/y/pull/7";
                    Files.writeString(stdout, saida + "\n");
                }
                return new Resultado(0, false, "");
            }
            if ("git".equals(comando.get(0)) && comando.contains("push")) {
                gh.add(comando);
                return new Resultado(0, false, "");
            }
            return real.rodar(comando, dir, prazo, stdout);
        }
    }

    void git(String... args) throws IOException {
        List<String> cmd = new ArrayList<>(List.of("git"));
        cmd.addAll(List.of(args));
        assertEquals(0, real.rodar(cmd, repo, Duration.ofSeconds(30), null).codigo());
    }

    @BeforeEach
    void preparar() throws IOException {
        repo = Files.createDirectories(tmp.resolve("p"));
        git("init", "-q", "-b", "main");
        git("config", "user.name", "t");
        git("config", "user.email", "t@t");
        git("config", "core.hooksPath", "/dev/null");
        Files.writeString(repo.resolve("a.txt"), "a\n");
        git("add", "a.txt");
    }

    Path dados() {
        return tmp.resolve("dados");
    }

    void aprovar() throws IOException {
        new Aprovacoes(dados()).gravar(repo, new Git(real).arvoreDoIndex(repo), tmp.resolve("relatorio.md"));
    }

    JsonNode ultimaPublicacao() {
        return new Historico(dados(), Lancador.nomeDoProjeto(repo)).ultimo("publicacao").orElseThrow();
    }

    @Test
    void semAprovacaoNaoPublica() throws IOException {
        GhFalso f = new GhFalso();
        Publicacao.Resultado r = new Publicacao(f, dados()).publicar(repo, Publicacao.Modo.COMMIT, "msg", "painel");
        assertFalse(r.ok());
        assertTrue(r.mensagem().contains("aprovad"), r.mensagem());
        assertFalse(new Git(real).temCommits(repo), "nada foi commitado");
    }

    @Test
    void commitPadraoGravaNoHistorico() throws IOException {
        aprovar();
        GhFalso f = new GhFalso();
        Publicacao.Resultado r = new Publicacao(f, dados()).publicar(repo, Publicacao.Modo.COMMIT, "primeiro",
                "painel");
        assertTrue(r.ok(), r.mensagem());
        assertEquals(40, r.commit().length());
        assertTrue(f.gh.isEmpty(), "só commit não chama push nem gh");
        assertEquals("commit", ultimaPublicacao().path("modo").asText());
        assertEquals(r.commit(), ultimaPublicacao().path("commit").asText());
    }

    @Test
    void pushSemPermissaoEhRecusado() throws IOException {
        aprovar();
        GhFalso f = new GhFalso();
        f.permissao = "READ";
        Publicacao p = new Publicacao(f, dados());
        assertFalse(p.podePublicarRemoto(repo));
        Publicacao.Resultado r = p.publicar(repo, Publicacao.Modo.PUSH, "msg", "painel");
        assertFalse(r.ok());
        assertTrue(r.mensagem().contains("permissão"), r.mensagem());
        assertFalse(new Git(real).temCommits(repo), "nada foi commitado");
    }

    @Test
    void prChamaGh() throws IOException {
        aprovar();
        GhFalso f = new GhFalso();
        Publicacao.Resultado r = new Publicacao(f, dados()).publicar(repo, Publicacao.Modo.PR, "msg", "painel");
        assertTrue(r.ok(), r.mensagem());
        assertEquals("https://github.com/x/y/pull/7", r.pr());
        assertTrue(f.gh.stream().anyMatch(c -> c.contains("push")));
        assertTrue(f.gh.stream().anyMatch(c -> c.containsAll(List.of("pr", "create"))));
        assertEquals("https://github.com/x/y/pull/7", ultimaPublicacao().path("pr").asText());
    }
}
