package dev.recognitor.comum;

/** Para onde vão as linhas de texto para o dono (a tela, ou uma lista nos testes). */
@FunctionalInterface
public interface Saida {

    /** Escreve uma linha. */
    void println(String linha);
}
