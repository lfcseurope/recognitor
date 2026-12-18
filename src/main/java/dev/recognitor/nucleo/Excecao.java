package dev.recognitor.nucleo;

/**
 * Um achado de segurança, configuração ou bug aceito pelo dono: vale só para esse arquivo e essa regra.
 *
 * @param arquivo caminho exato, sem curingas
 * @param regra o identificador da regra
 * @param motivo por que foi aceito
 */
public record Excecao(String arquivo, String regra, String motivo) {

    /** Verdadeiro se a exceção cobre o achado (a regra pode vir com o prefixo do caminho das regras). */
    public boolean cobre(Achado a) {
        return arquivo.equals(a.arquivo()) && (regra.equals(a.regra()) || a.regra().endsWith("." + regra));
    }
}
