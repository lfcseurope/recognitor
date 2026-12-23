package dev.recognitor.corretor;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * As chaves de API do agente de correção: da variável de ambiente ou do arquivo ~/.config/recognitor/chaves
 * (NOME=valor por linha, permissão 600). Quem preenche é o dono; os valores nunca vão para log, saída nem erro.
 */
public final class Chaves {

    /** O arquivo padrão. */
    public static final Path ARQUIVO = Path.of(System.getProperty("user.home"), ".config", "recognitor", "chaves");

    private static final Set<PosixFilePermission> ABERTAS = Set.of(PosixFilePermission.GROUP_READ,
            PosixFilePermission.GROUP_WRITE, PosixFilePermission.OTHERS_READ, PosixFilePermission.OTHERS_WRITE);

    private final Map<String, String> valores;

    private Chaves(Map<String, String> valores) {
        this.valores = Map.copyOf(valores);
    }

    /** As chaves do ambiente do processo e do arquivo padrão. */
    public static Chaves padrao() {
        return ler(System.getenv(), ARQUIVO);
    }

    /**
     * Lê as chaves; o ambiente vence o arquivo.
     *
     * @param ambiente as variáveis de ambiente
     * @param arquivo o arquivo de chaves (pode não existir)
     * @return as chaves
     * @throws IllegalStateException se o arquivo puder ser lido por outros usuários
     */
    public static Chaves ler(Map<String, String> ambiente, Path arquivo) {
        Map<String, String> v = new HashMap<>();
        if (Files.isRegularFile(arquivo)) {
            try {
                if (Files.getPosixFilePermissions(arquivo).stream().anyMatch(ABERTAS::contains)) {
                    throw new IllegalStateException(arquivo + " pode ser lido por outros: chmod 600 " + arquivo);
                }
                for (String linha : Files.readAllLines(arquivo, StandardCharsets.UTF_8)) {
                    int igual = linha.indexOf('=');
                    if (igual > 0 && !linha.strip().startsWith("#")) {
                        v.put(linha.substring(0, igual).strip(), linha.substring(igual + 1).strip());
                    }
                }
            } catch (IOException e) {
                throw new UncheckedIOException("não consegui ler " + arquivo, e);
            }
        }
        ambiente.forEach((k, val) -> {
            if (k.startsWith("RECOGNITOR_") && val != null && !val.isBlank()) {
                v.put(k, val);
            }
        });
        return new Chaves(v);
    }

    /** O valor da variável, se houver. */
    public Optional<String> de(String variavel) {
        return Optional.ofNullable(valores.get(variavel)).filter(s -> !s.isBlank());
    }

    @Override
    public String toString() {
        return "Chaves" + valores.keySet();
    }
}
