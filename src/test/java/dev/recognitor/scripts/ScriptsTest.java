package dev.recognitor.scripts;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Os scripts que o painel e o desenvolvedor chamam: invólucros finos do recognitor, com o uso documentado. */
class ScriptsTest {

    static final List<String> SCRIPTS = List.of("revisar", "corrigir", "publicar", "situacao", "painel");

    @Test
    void cadaScriptMostraUsoSemArgumentos() throws IOException {
        for (String nome : SCRIPTS) {
            Path s = Path.of("scripts", nome + ".sh");
            String texto = Files.readString(s);
            assertTrue(texto.startsWith("#!/usr/bin/env bash\n"), nome);
            assertTrue(texto.lines().skip(2).findFirst().orElse("").startsWith("# Uso: scripts/" + nome + ".sh"),
                    nome + ": a terceira linha é o uso");
            assertTrue(texto.contains("set -euo pipefail"), nome);
            assertTrue(texto.contains("exit 64"), nome + ": sem argumentos sai com 64 e mostra o uso");
            assertTrue(texto.contains("/../bin/recognitor\""), nome + ": repassa ao recognitor");
            assertTrue(Files.getPosixFilePermissions(s).contains(PosixFilePermission.OWNER_EXECUTE), nome);
        }
    }
}
