package dev.recognitor.lancador;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recognitor.comum.Executor;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;

/** A situação de um projeto: o que já foi revisado, corrigido e publicado. */
public final class Situacao {

    private static final ObjectMapper JSON = new ObjectMapper();

    private Situacao() {
    }

    /**
     * Monta a situação.
     *
     * @param ex quem roda o git
     * @param dados a pasta de dados do Recognitor
     * @param projeto a raiz do projeto
     * @return preparado_aprovado, arvore, ultima_revisao, ultima_correcao, ultima_publicacao,
     *     commits_nao_publicados e resumo
     */
    public static ObjectNode de(Executor ex, Path dados, Path projeto) throws IOException {
        Path p = projeto.toAbsolutePath().normalize();
        Git git = new Git(ex);
        ObjectNode s = JSON.createObjectNode().put("projeto", p.toString());
        boolean temGit = git.raiz(p).isPresent();
        boolean aprovado = false;
        int naoPublicados = 0;
        if (temGit) {
            String arvore = git.arvoreDoIndex(p);
            aprovado = new Aprovacoes(dados).existe(p, arvore);
            s.put("arvore", arvore);
            naoPublicados = git.commitsNaoPublicados(p);
        }
        s.put("preparado_aprovado", aprovado);
        s.put("commits_nao_publicados", naoPublicados);
        Historico h = new Historico(dados, Lancador.nomeDoProjeto(p));
        Optional<JsonNode> revisao = h.ultimo("revisao");
        Optional<JsonNode> correcao = h.ultimo("correcao");
        Optional<JsonNode> publicacao = h.ultimo("publicacao");
        revisao.ifPresent(r -> s.set("ultima_revisao", r));
        correcao.ifPresent(c -> s.set("ultima_correcao", c));
        publicacao.ifPresent(c -> s.set("ultima_publicacao", c));
        StringBuilder resumo = new StringBuilder();
        if (!temGit) {
            resumo.append("sem git");
        } else {
            resumo.append(aprovado ? "conteúdo preparado aprovado" : "conteúdo preparado NÃO aprovado");
        }
        revisao.ifPresent(r -> resumo.append("; última revisão: ").append(r.path("veredito").asText()).append(" em ")
                .append(r.path("quando").asText()));
        publicacao.ifPresent(r -> resumo.append("; última publicação: ").append(r.path("commit").asText())
                .append(" em ").append(r.path("quando").asText()));
        resumo.append("; commits não publicados: ").append(naoPublicados);
        s.put("resumo", resumo.toString());
        return s;
    }
}
