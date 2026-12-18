package dev.recognitor.lancador;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.recognitor.comum.Executor;
import dev.recognitor.comum.ProcessoExecutor;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A situação de um projeto, para nenhuma IA pedir o que já foi feito. */
class SituacaoTest {

    @TempDir
    Path tmp;

    final Executor ex = new ProcessoExecutor();

    Path dados() {
        return tmp.resolve("dados");
    }

    void git(Path r, String... args) throws IOException {
        List<String> cmd = new ArrayList<>(List.of("git", "-c", "user.name=t", "-c", "user.email=t@t",
                "-c", "core.hooksPath=/dev/null"));
        cmd.addAll(List.of(args));
        assertEquals(0, ex.rodar(cmd, r, Duration.ofSeconds(30), null).codigo());
    }

    Path repo() throws IOException {
        Path r = Files.createDirectories(tmp.resolve("p"));
        git(r, "init", "-q", "-b", "main");
        Files.writeString(r.resolve("a.txt"), "a\n");
        git(r, "add", "a.txt");
        return r;
    }

    @Test
    void aprovadoAposRevisaoGravada() throws IOException {
        Path r = repo();
        new Aprovacoes(dados()).gravar(r, new Git(ex).arvoreDoIndex(r), tmp.resolve("relatorio.md"));
        new Historico(dados(), Lancador.nomeDoProjeto(r)).registrar("revisao", "painel",
                new ObjectMapper().createObjectNode().put("veredito", "APROVADO"));
        JsonNode s = Situacao.de(ex, dados(), r);
        assertTrue(s.path("preparado_aprovado").asBoolean(), s.toString());
        assertEquals("APROVADO", s.at("/ultima_revisao/veredito").asText());
        assertTrue(s.path("resumo").asText().contains("aprovado"), s.toString());
    }

    @Test
    void mudancaDepoisDaAprovacaoNaoEstaAprovada() throws IOException {
        Path r = repo();
        new Aprovacoes(dados()).gravar(r, new Git(ex).arvoreDoIndex(r), tmp.resolve("relatorio.md"));
        Files.writeString(r.resolve("a.txt"), "mudou\n");
        git(r, "add", "a.txt");
        assertFalse(Situacao.de(ex, dados(), r).path("preparado_aprovado").asBoolean());
    }

    @Test
    void contaCommitsNaoPublicados() throws IOException {
        Path r = repo();
        git(r, "commit", "-q", "-m", "um");
        Files.writeString(r.resolve("b.txt"), "b\n");
        git(r, "add", "b.txt");
        git(r, "commit", "-q", "-m", "dois");
        assertEquals(2, Situacao.de(ex, dados(), r).path("commits_nao_publicados").asInt());
    }
}
