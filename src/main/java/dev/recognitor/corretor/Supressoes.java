package dev.recognitor.corretor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Os comentários e anotações que calam um utilitário: o agente de correção não pode acrescentar nenhum. */
public final class Supressoes {

    /** Os marcadores reconhecidos. */
    public static final List<String> MARCADORES = List.of("nosemgrep", "NOPMD", "CHECKSTYLE:OFF", "CHECKSTYLE.OFF",
            "@SuppressWarnings", "@SuppressFBWarnings", "eslint-disable", "# noqa", "trivy:ignore", "bearer:disable");

    /** As anotações também valem com o nome completo do pacote (@java.lang.SuppressWarnings). */
    private static final Map<String, Pattern> PADROES = Map.of(
            "@SuppressWarnings", Pattern.compile("@\\s*(?:[\\w$]+\\s*\\.\\s*)*SuppressWarnings\\b"),
            "@SuppressFBWarnings", Pattern.compile("@\\s*(?:[\\w$]+\\s*\\.\\s*)*SuppressFBWarnings\\b"));

    private Supressoes() {
    }

    /** Se o texto traz algum marcador. */
    public static boolean contem(String texto) {
        return MARCADORES.stream().anyMatch(m -> ocorrencias(texto, m) > 0);
    }

    /** Os marcadores que aparecem mais vezes depois do que antes. */
    public static List<String> novas(String antes, String depois) {
        List<String> out = new ArrayList<>();
        for (String m : MARCADORES) {
            if (ocorrencias(depois, m) > ocorrencias(antes, m)) {
                out.add(m);
            }
        }
        return out;
    }

    private static int ocorrencias(String texto, String marcador) {
        Pattern p = PADROES.get(marcador);
        if (p == null) {
            return contar(texto, marcador);
        }
        int n = 0;
        for (Matcher m = p.matcher(texto); m.find();) {
            n++;
        }
        return n;
    }

    static int contar(String texto, String trecho) {
        int n = 0;
        for (int i = texto.indexOf(trecho); i >= 0; i = texto.indexOf(trecho, i + trecho.length())) {
            n++;
        }
        return n;
    }
}
