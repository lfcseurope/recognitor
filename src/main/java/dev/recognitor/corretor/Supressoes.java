package dev.recognitor.corretor;

import java.util.ArrayList;
import java.util.List;

/** Os comentários e anotações que calam um utilitário: o agente de correção não pode acrescentar nenhum. */
public final class Supressoes {

    /** Os marcadores reconhecidos. */
    public static final List<String> MARCADORES = List.of("nosemgrep", "NOPMD", "CHECKSTYLE:OFF", "CHECKSTYLE.OFF",
            "@SuppressWarnings", "@SuppressFBWarnings", "eslint-disable", "# noqa", "trivy:ignore", "bearer:disable");

    private Supressoes() {
    }

    /** Se o texto traz algum marcador. */
    public static boolean contem(String texto) {
        return MARCADORES.stream().anyMatch(texto::contains);
    }

    /** Os marcadores que aparecem mais vezes depois do que antes. */
    public static List<String> novas(String antes, String depois) {
        List<String> out = new ArrayList<>();
        for (String m : MARCADORES) {
            if (contar(depois, m) > contar(antes, m)) {
                out.add(m);
            }
        }
        return out;
    }

    static int contar(String texto, String trecho) {
        int n = 0;
        for (int i = texto.indexOf(trecho); i >= 0; i = texto.indexOf(trecho, i + trecho.length())) {
            n++;
        }
        return n;
    }
}
