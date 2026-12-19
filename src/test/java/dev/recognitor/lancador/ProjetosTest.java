package dev.recognitor.lancador;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A lista dos projetos que o Recognitor já revisou. */
class ProjetosTest {

    @TempDir
    Path tmp;

    Path dados() {
        return tmp.resolve("dados");
    }

    @Test
    void listaCaminhoUltimoVereditoQuando() throws Exception {
        Path proj = Files.createDirectories(tmp.resolve("a/proj"));
        Projetos.registrar(dados(), "a-proj", proj);
        new Historico(dados(), "a-proj").registrar("revisao", "cli",
                new ObjectMapper().createObjectNode().put("veredito", "REPROVADO"));
        new Historico(dados(), "a-proj").registrar("revisao", "cli",
                new ObjectMapper().createObjectNode().put("veredito", "APROVADO"));
        List<Projetos.Item> lista = Projetos.listar(dados());
        assertEquals(1, lista.size());
        Projetos.Item i = lista.get(0);
        assertEquals(proj.toRealPath().toString(), i.caminho());
        assertTrue(i.existe());
        assertEquals("APROVADO", i.ultimoVeredito());
        assertFalse(i.quando().isEmpty());
    }

    @Test
    void projetoApagadoApareceComoInexistente() throws Exception {
        Path proj = Files.createDirectories(tmp.resolve("b/sumiu"));
        Projetos.registrar(dados(), "b-sumiu", proj);
        Files.delete(proj);
        Projetos.Item i = Projetos.listar(dados()).get(0);
        assertFalse(i.existe());
        assertEquals("", i.ultimoVeredito());
    }

    @Test
    void pastaAntigaSemRegistroApareceSemCaminho() throws Exception {
        Files.createDirectories(dados().resolve("revisado-antes/2026-12-18-1000"));
        Files.createDirectories(dados().resolve("aprovacoes/abc"));
        Files.writeString(Files.createDirectories(dados()).resolve("trava.lock"), "");
        List<Projetos.Item> lista = Projetos.listar(dados());
        assertEquals(1, lista.size(), lista.toString());
        assertEquals("revisado-antes", lista.get(0).nome());
        assertNull(lista.get(0).caminho());
        assertFalse(lista.get(0).existe());
    }

    @Test
    void semPastaDeDadosListaVazia() {
        assertTrue(Projetos.listar(dados()).isEmpty());
    }
}
