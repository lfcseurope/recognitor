package dev.recognitor.nucleo;

import java.time.Duration;

/**
 * Como foi a execução de um utilitário.
 *
 * @param u o utilitário
 * @param estado rodou, não se aplica ou falhou
 * @param motivo por que não rodou ou falhou; vazio quando rodou
 * @param duracao quanto tempo levou
 * @param versao a versão do utilitário
 */
public record Execucao(Utilitario u, Estado estado, String motivo, Duration duracao, String versao) {

    /** O resultado da execução. */
    public enum Estado { RODOU, NAO_SE_APLICA, FALHOU }
}
