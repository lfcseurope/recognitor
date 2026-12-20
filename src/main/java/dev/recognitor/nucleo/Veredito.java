package dev.recognitor.nucleo;

import java.util.List;

/**
 * O veredito da régua.
 *
 * @param estado aprovado, reprovado ou incompleto
 * @param motivos por que reprovou ou ficou incompleto
 */
public record Veredito(Estado estado, List<String> motivos) {

    /** Guarda uma cópia imutável dos motivos. */
    public Veredito {
        motivos = List.copyOf(motivos);
    }

    /** Os três vereditos possíveis. */
    public enum Estado { APROVADO, REPROVADO, INCOMPLETO }

    /** Código de saída do comando: 0 aprovado, 1 reprovado, 2 incompleto. */
    public int codigoSaida() {
        return switch (estado) {
            case APROVADO -> 0;
            case REPROVADO -> 1;
            case INCOMPLETO -> 2;
        };
    }
}
