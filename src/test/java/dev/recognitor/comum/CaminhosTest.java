package dev.recognitor.comum;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** Partes de um caminho sem null: na raiz, erro claro em vez de NullPointerException. */
class CaminhosTest {

    @Test
    void paiNomeDeUmCaminhoComum() {
        assertEquals(Path.of("/a/b"), Caminhos.pai(Path.of("/a/b/c.txt")));
        assertEquals("c.txt", Caminhos.nome(Path.of("/a/b/c.txt")));
        assertEquals("c.txt", Caminhos.nomeOuVazio(Path.of("/a/b/c.txt")));
    }

    @Test
    void raizNaoTemPaiNemNome() {
        Path raiz = Path.of("/");
        assertThrows(IllegalArgumentException.class, () -> Caminhos.pai(raiz));
        assertThrows(IllegalArgumentException.class, () -> Caminhos.nome(raiz));
        assertEquals("", Caminhos.nomeOuVazio(raiz));
    }
}
