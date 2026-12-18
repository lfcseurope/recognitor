package dev.recognitor.nucleo;

import java.util.List;

/** As severidades normalizadas, da mais grave para a mais leve. */
public final class Severidade {

    /** Todas, em ordem de gravidade. */
    public static final List<String> TODAS = List.of("critica", "alta", "media", "baixa", "info");

    private Severidade() {
    }

    /** Posição na ordem de gravidade: 0 é a mais grave; desconhecida vale como info. */
    public static int ordem(String sev) {
        int i = TODAS.indexOf(sev);
        return i < 0 ? TODAS.size() - 1 : i;
    }

    /** Verdadeiro se sev é tão grave quanto limite ou mais. */
    public static boolean peloMenos(String sev, String limite) {
        return ordem(sev) <= ordem(limite);
    }
}
