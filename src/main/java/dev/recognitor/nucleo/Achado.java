package dev.recognitor.nucleo;

/**
 * Um achado normalizado de qualquer utilitário.
 *
 * @param utilitario quem achou
 * @param regra identificador da regra no utilitário
 * @param severidade critica, alta, media, baixa ou info
 * @param categoria segredo, seguranca, dependencia, configuracao, ma_pratica ou bug
 * @param arquivo caminho do arquivo (relativo ao projeto depois do runner)
 * @param linha linha, ou 0 quando não se aplica
 * @param mensagem descrição legível, nunca com o valor de um segredo
 * @param trecho a linha de código, ou pacote@versao nas dependências; vazio se não houver
 * @param hashSegredo SHA-256 do valor, só nos segredos; null nos demais
 */
public record Achado(Utilitario utilitario, String regra, String severidade, String categoria, String arquivo,
        int linha, String mensagem, String trecho, String hashSegredo) {

    /** Uma cópia com outro arquivo e outro trecho (usada pelo runner ao relativizar caminhos). */
    public Achado com(String novoArquivo, String novoTrecho) {
        return new Achado(utilitario, regra, severidade, categoria, novoArquivo, linha, mensagem, novoTrecho,
                hashSegredo);
    }
}
