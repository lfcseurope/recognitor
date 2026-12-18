package dev.recognitor.nucleo;

/**
 * Um segredo aceito pelo dono como falso positivo: vale só para esse arquivo e esse valor.
 *
 * @param arquivo caminho exato, sem curingas
 * @param hash SHA-256 do valor
 * @param motivo por que é falso positivo
 */
public record FalsoPositivo(String arquivo, String hash, String motivo) {
}
