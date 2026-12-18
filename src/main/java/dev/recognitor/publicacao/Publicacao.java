package dev.recognitor.publicacao;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recognitor.comum.Executor;
import dev.recognitor.lancador.Aprovacoes;
import dev.recognitor.lancador.Git;
import dev.recognitor.lancador.Historico;
import dev.recognitor.lancador.Lancador;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Publica o conteúdo aprovado: só commit (padrão), commit e push, ou commit, push e PR. */
public final class Publicacao {

    /** Como publicar. */
    public enum Modo {
        COMMIT, PUSH, PR;

        /** O modo pelo nome (commit, push, pr). */
        public static Modo de(String s) {
            return valueOf(s.toUpperCase(Locale.ROOT));
        }
    }

    /**
     * O resultado.
     *
     * @param ok verdadeiro se publicou
     * @param commit o commit criado (vazio se não publicou)
     * @param pr o link do PR (vazio se não houve)
     * @param mensagem o que aconteceu, para o desenvolvedor
     */
    public record Resultado(boolean ok, String commit, String pr, String mensagem) {
    }

    private static final Set<String> PODE_ESCREVER = Set.of("WRITE", "MAINTAIN", "ADMIN");
    private static final Duration PRAZO = Duration.ofMinutes(5);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final Executor ex;
    private final Path dados;

    /** Cria a publicação. */
    public Publicacao(Executor ex, Path dados) {
        this.ex = ex;
        this.dados = dados;
    }

    /** Verdadeiro se o usuário do gh pode escrever no repositório (push e PR). */
    public boolean podePublicarRemoto(Path projeto) {
        try {
            Saida s = rodar(projeto, List.of("gh", "repo", "view", "--json", "viewerPermission", "-q",
                    ".viewerPermission"));
            return s.codigo() == 0 && PODE_ESCREVER.contains(s.texto());
        } catch (IOException | IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Publica.
     *
     * @param projeto a raiz do repositório
     * @param modo commit, push ou pr
     * @param mensagem a mensagem do commit
     * @param origem quem pediu
     * @return o resultado
     */
    public Resultado publicar(Path projeto, Modo modo, String mensagem, String origem) throws IOException {
        Path p = projeto.toAbsolutePath().normalize();
        Git git = new Git(ex);
        String arvore = git.arvoreDoIndex(p);
        if (!new Aprovacoes(dados).existe(p, arvore)) {
            return new Resultado(false, "", "", "o conteúdo preparado não está aprovado pelo Recognitor: revise antes");
        }
        if (mensagem == null || mensagem.isBlank()) {
            return new Resultado(false, "", "", "a mensagem do commit está vazia");
        }
        if (modo != Modo.COMMIT && !podePublicarRemoto(p)) {
            return new Resultado(false, "", "", "sem permissão de escrita no repositório remoto (gh): use só commit");
        }
        Saida c = rodar(p, List.of("git", "commit", "-m", mensagem));
        if (c.codigo() != 0) {
            return new Resultado(false, "", "", "o commit falhou: " + c.erro());
        }
        String commit = rodar(p, List.of("git", "rev-parse", "HEAD")).texto();
        String pr = "";
        String falha = null;
        if (modo != Modo.COMMIT) {
            String branch = rodar(p, List.of("git", "branch", "--show-current")).texto();
            Saida push = rodar(p, List.of("git", "push", "-u", "origin", branch));
            if (push.codigo() != 0) {
                falha = "commit feito, mas o push falhou: " + push.erro();
            } else if (modo == Modo.PR) {
                Saida s = rodar(p, List.of("gh", "pr", "create", "--fill"));
                if (s.codigo() == 0) {
                    pr = s.texto();
                } else {
                    falha = "commit e push feitos, mas o PR falhou: " + s.erro();
                }
            }
        }
        ObjectNode campos = JSON.createObjectNode().put("modo", modo.name().toLowerCase(Locale.ROOT))
                .put("commit", commit).put("arvore", arvore).put("pr", pr).put("ok", falha == null);
        if (falha != null) {
            campos.put("falha", falha);
        }
        new Historico(dados, Lancador.nomeDoProjeto(p)).registrar("publicacao", origem, campos);
        return new Resultado(falha == null, commit, pr, falha == null ? "publicado (" + campos.path("modo").asText()
                + ")" : falha);
    }

    private record Saida(int codigo, String texto, String erro) {
    }

    private Saida rodar(Path p, List<String> cmd) throws IOException {
        Path out = Files.createTempFile("recognitor-pub", ".txt");
        try {
            List<String> c = new ArrayList<>(cmd);
            Executor.Resultado r = ex.rodar(c, p, PRAZO, out);
            return new Saida(r.codigo(), Files.readString(out, StandardCharsets.UTF_8).strip(),
                    r.estourou() ? "passou do prazo" : r.stderrFim().strip());
        } finally {
            Files.deleteIfExists(out);
        }
    }
}
