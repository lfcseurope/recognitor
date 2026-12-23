package dev.recognitor.corretor;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Um arquivo novo que uma correção quer criar, esperando a decisão do dono.
 *
 * @param numero o número da proposta na pasta do relatório
 * @param caminho o caminho relativo ao projeto
 * @param conteudo o conteúdo do arquivo (em base64 quando ele é binário)
 * @param motivo por que o agente precisa dele
 * @param agente quem propôs
 * @param lote o lote da correção (1 quando não há lotes)
 * @param estado pendente, aprovada ou recusada
 * @param base64 se o conteúdo está em base64 (arquivo binário)
 */
public record Proposta(int numero, String caminho, String conteudo, String motivo, String agente, int lote,
        String estado, boolean base64) {

    /** Os bytes do arquivo, como ele será criado. */
    public byte[] bytes() {
        return base64 ? Base64.getDecoder().decode(conteudo) : conteudo.getBytes(StandardCharsets.UTF_8);
    }
}
