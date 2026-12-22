package dev.recognitor.corretor;

/**
 * Um arquivo novo que uma correção quer criar, esperando a decisão do dono.
 *
 * @param numero o número da proposta na pasta do relatório
 * @param caminho o caminho relativo ao projeto
 * @param conteudo o conteúdo do arquivo
 * @param motivo por que o agente precisa dele
 * @param agente quem propôs
 * @param lote o lote da correção (1 quando não há lotes)
 * @param estado pendente, aprovada ou recusada
 */
public record Proposta(int numero, String caminho, String conteudo, String motivo, String agente, int lote,
        String estado) {
}
