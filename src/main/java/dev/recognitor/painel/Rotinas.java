package dev.recognitor.painel;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.List;

/** O que o painel aciona. Cada ação longa devolve um texto curto com o resultado. */
public interface Rotinas {

    /** A situação do projeto (ver Situacao). */
    ObjectNode situacao() throws IOException;

    /** O histórico do projeto, do mais antigo ao mais novo. */
    List<JsonNode> historico();

    /** Os agentes que podem corrigir: os próprios com chave (a IA local sempre) e os CLIs instalados. */
    List<String> agentes();

    /** Verdadeiro se o arquivo de chaves não pôde ser lido (permissão errada): os agentes com chave ficam fora. */
    default boolean chavesComErro() {
        return false;
    }

    /** Verdadeiro se o usuário pode fazer push e abrir PR. */
    boolean podePublicarRemoto();

    /** Revisa o conteúdo preparado. */
    String revisar(boolean reusar, boolean respeitarSupressoes) throws IOException;

    /**
     * Entrega o último relatório ao agente e, se ele corrigir, revisa de novo.
     *
     * @param agente quem corrige
     * @param antigos verdadeiro para incluir os achados antigos (a dívida), em lotes
     */
    String corrigir(String agente, boolean antigos) throws IOException;

    /** Publica o conteúdo aprovado. */
    String publicar(String modo, String mensagem) throws IOException;

    /** Os arquivos novos propostos pelas correções, esperando a decisão do dono. */
    List<JsonNode> propostas() throws IOException;

    /**
     * Aprova (cria e prepara) ou recusa um arquivo novo proposto.
     *
     * @return o resultado, para mostrar
     */
    String decidirProposta(int numero, boolean aprovar) throws IOException;
}
