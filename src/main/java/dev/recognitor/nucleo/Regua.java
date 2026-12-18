package dev.recognitor.nucleo;

import java.util.ArrayList;
import java.util.List;

/** A régua fixa: decide o veredito sem opinião de modelo. */
public final class Regua {

    private Regua() {
    }

    /**
     * Julga uma revisão.
     *
     * @param novos os achados que não estão na linha de base
     * @param todos todos os achados, novos e antigos
     * @param execucoes como foi cada utilitário
     * @param c a configuração do projeto
     * @return o veredito, com os motivos
     */
    public static Veredito julgar(List<Achado> novos, List<Achado> todos, List<Execucao> execucoes, Config c) {
        List<String> reprova = new ArrayList<>();
        for (Achado a : todos) {
            if ("segredo".equals(a.categoria()) && !aceito(a, c)) {
                reprova.add("segredo em " + onde(a) + " (" + a.utilitario().id() + " " + a.regra() + ")");
            }
            if ("dependencia".equals(a.categoria()) && "critica".equals(a.severidade())) {
                reprova.add("dependência crítica " + a.trecho() + " (" + a.regra() + ")");
            }
        }
        for (Achado a : novos) {
            if (excecaoAceita(a, c)) {
                continue;
            }
            String motivo = motivoNovo(a, c);
            if (motivo != null) {
                reprova.add(motivo);
            }
        }
        if (!reprova.isEmpty()) {
            return new Veredito(Veredito.Estado.REPROVADO, List.copyOf(reprova));
        }
        List<String> falhas = new ArrayList<>();
        for (Execucao e : execucoes) {
            if (e.estado() == Execucao.Estado.FALHOU) {
                falhas.add(e.u().id() + " não rodou: " + e.motivo());
            }
        }
        if (!falhas.isEmpty()) {
            return new Veredito(Veredito.Estado.INCOMPLETO, List.copyOf(falhas));
        }
        return new Veredito(Veredito.Estado.APROVADO, List.of());
    }

    private static String motivoNovo(Achado a, Config c) {
        return switch (a.categoria()) {
            case "seguranca", "configuracao" ->
                Severidade.peloMenos(a.severidade(), c.severidadeQueReprova(a.utilitario()))
                        ? a.categoria() + " " + a.severidade() + " em " + onde(a) + " (" + a.utilitario().id() + " "
                                + a.regra() + ")"
                        : null;
            case "ma_pratica" -> c.soRelatorio(a.utilitario())
                    ? null
                    : "má prática em " + onde(a) + " (" + a.utilitario().id() + " " + a.regra() + "): refatorar";
            case "bug" -> "alta".equals(a.severidade())
                    ? "bug provável em " + onde(a) + " (spotbugs " + a.regra() + ")"
                    : null;
            default -> null;
        };
    }

    /** Verdadeiro se o achado (segurança, configuração ou bug) está nas exceções do dono. */
    public static boolean excecaoAceita(Achado a, Config c) {
        return List.of("seguranca", "configuracao", "bug").contains(a.categoria())
                && c.excecoes().stream().anyMatch(e -> e.cobre(a));
    }

    private static boolean aceito(Achado a, Config c) {
        for (FalsoPositivo f : c.falsosPositivos()) {
            if (f.arquivo().equals(a.arquivo()) && f.hash().equals(a.hashSegredo())) {
                return true;
            }
        }
        return false;
    }

    private static String onde(Achado a) {
        return a.linha() > 0 ? a.arquivo() + ":" + a.linha() : a.arquivo();
    }
}
