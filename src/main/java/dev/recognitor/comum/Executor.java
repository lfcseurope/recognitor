package dev.recognitor.comum;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/** Roda um comando externo, sem shell. */
public interface Executor {

    /**
     * O resultado de um comando.
     *
     * @param codigo o código de saída (-1 se estourou o prazo)
     * @param estourou verdadeiro se passou do prazo e foi morto
     * @param stderrFim o fim da saída de erro, para diagnóstico
     */
    record Resultado(int codigo, boolean estourou, String stderrFim) {
    }

    /**
     * Roda o comando.
     *
     * @param comando o programa e os argumentos
     * @param dir a pasta de trabalho
     * @param prazo o tempo máximo
     * @param stdout para onde vai a saída padrão; null descarta
     * @return o resultado
     * @throws IOException se o programa não pôde ser iniciado
     */
    Resultado rodar(List<String> comando, Path dir, Duration prazo, Path stdout) throws IOException;
}
