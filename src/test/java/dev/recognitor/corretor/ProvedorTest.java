package dev.recognitor.corretor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.recognitor.correcao.IaLocal;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Os provedores do agente de correção e as chaves de API, que nunca aparecem em lugar nenhum. */
class ProvedorTest {

    static final IaLocal IA = new IaLocal("http://127.0.0.1:9/v1", "modelo-local");

    @TempDir
    Path tmp;

    Path arquivo(String conteudo, String permissao) throws IOException {
        Path a = tmp.resolve("chaves");
        Files.writeString(a, conteudo);
        Files.setPosixFilePermissions(a, PosixFilePermissions.fromString(permissao));
        return a;
    }

    @Test
    void ambienteVenceArquivo() throws IOException {
        Chaves c = Chaves.ler(Map.of("RECOGNITOR_OPENAI_KEY", "do-ambiente"),
                arquivo("RECOGNITOR_OPENAI_KEY=do-arquivo\nRECOGNITOR_GEMINI_KEY=g\n", "rw-------"));
        assertEquals("do-ambiente", c.de("RECOGNITOR_OPENAI_KEY").orElseThrow());
        assertEquals("g", c.de("RECOGNITOR_GEMINI_KEY").orElseThrow());
    }

    @Test
    void arquivoLegivelPorOutrosEhRecusado() throws IOException {
        Path a = arquivo("RECOGNITOR_OPENAI_KEY=x\n", "rw-r--r--");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> Chaves.ler(Map.of(), a));
        assertTrue(e.getMessage().contains("chmod 600"), e.getMessage());
        assertFalse(e.getMessage().contains("=x"), e.getMessage());
    }

    @Test
    void semArquivoSoAmbiente() {
        assertTrue(Chaves.ler(Map.of(), tmp.resolve("nao-existe")).de("RECOGNITOR_OPENAI_KEY").isEmpty());
    }

    @Test
    void semChaveDizQualVariavelFalta() {
        Chaves c = Chaves.ler(Map.of(), tmp.resolve("nao-existe"));
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> Provedor.de("gemini", c, Map.of("RECOGNITOR_GEMINI_MODELO", "m"), IA));
        assertTrue(e.getMessage().contains("RECOGNITOR_GEMINI_KEY"), e.getMessage());
        assertFalse(Provedor.disponivel("gemini", c));
    }

    @Test
    void toStringNaoMostraChave() {
        Chaves c = Chaves.ler(Map.of("RECOGNITOR_ANTHROPIC_KEY", "sk-segredo"), tmp.resolve("nao-existe"));
        Provedor p = Provedor.de("anthropic", c, Map.of(), IA);
        assertEquals("sk-segredo", p.chave());
        assertFalse(p.toString().contains("sk-segredo"), p.toString());
        assertTrue(Provedor.disponivel("anthropic", c));
    }

    @Test
    void urlModeloSobrescritos() {
        Chaves c = Chaves.ler(Map.of("RECOGNITOR_OPENAI_KEY", "k"), tmp.resolve("nao-existe"));
        Provedor p = Provedor.de("openai", c, Map.of("RECOGNITOR_OPENAI_URL", "http://x/v1",
                "RECOGNITOR_OPENAI_MODELO", "modelo-x"), IA);
        assertEquals("http://x/v1", p.url());
        assertEquals("modelo-x", p.modelo());
    }

    @Test
    void semModeloPadraoDizQualVariavelFalta() {
        Chaves c = Chaves.ler(Map.of("RECOGNITOR_OPENAI_KEY", "k"), tmp.resolve("nao-existe"));
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> Provedor.de("openai", c, Map.of(), IA));
        assertTrue(e.getMessage().contains("RECOGNITOR_OPENAI_MODELO"), e.getMessage());
    }

    @Test
    void localNaoPrecisaDeChave() {
        Provedor p = Provedor.de("local", Chaves.ler(Map.of(), tmp.resolve("nao-existe")), Map.of(), IA);
        assertEquals("http://127.0.0.1:9/v1", p.url());
        assertEquals("modelo-local", p.modelo());
        assertEquals("", p.chave());
        assertTrue(Provedor.disponivel("local", Chaves.ler(Map.of(), tmp.resolve("nao-existe"))));
    }

    @Test
    void localNaoLeAsChaves() {
        Provedor p = Provedor.de("local", () -> {
            throw new IllegalStateException("chaves com permissão errada");
        }, Map.of(), IA);
        assertEquals("modelo-local", p.modelo());
    }
}
