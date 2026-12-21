package dev.recognitor.correcao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Milhares de achados viram lotes de arquivos inteiros, e o que já foi feito não se repete. */
class LotesTest {

    static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path tmp;

    static JsonNode achado(String arquivo) {
        return JSON.createObjectNode().put("arquivo", arquivo).put("linha", 1).put("regra", "r");
    }

    static List<JsonNode> achados(String... arquivos) {
        List<JsonNode> l = new ArrayList<>();
        for (String a : arquivos) {
            l.add(achado(a));
        }
        return l;
    }

    @Test
    void agrupaPorArquivoEmOrdemDeCaminho() {
        List<Lotes.Lote> lotes = Lotes.dividir(achados("B.java", "A.java", "A.java"), 150);
        assertEquals(1, lotes.size());
        assertEquals(List.of("A.java", "B.java"), lotes.get(0).arquivos());
        assertEquals(3, lotes.get(0).achados().size());
    }

    @Test
    void naoPassaDoMaximoSemPartirArquivo() {
        List<Lotes.Lote> lotes = Lotes.dividir(achados("A.java", "A.java", "B.java", "B.java"), 3);
        assertEquals(2, lotes.size());
        assertEquals(List.of("A.java"), lotes.get(0).arquivos());
        assertEquals(List.of("B.java"), lotes.get(1).arquivos());
    }

    @Test
    void arquivoMaiorQueMaximoViraLoteSozinho() {
        List<Lotes.Lote> lotes = Lotes.dividir(achados("A.java", "A.java", "A.java", "A.java", "A.java"), 3);
        assertEquals(1, lotes.size());
        assertEquals(5, lotes.get(0).achados().size());
    }

    @Test
    void semAchadosNaoHaLote() {
        assertTrue(Lotes.dividir(List.of(), 150).isEmpty());
    }

    @Test
    void progressoSobreviveReleitura() throws Exception {
        Lotes.Lote lote = Lotes.dividir(achados("A.java"), 150).get(0);
        Progresso p = Progresso.ler(tmp);
        assertFalse(p.feito(lote));
        p.marcar(lote);
        assertTrue(Progresso.ler(tmp).feito(lote));
        assertTrue(Files.isRegularFile(tmp.resolve(Progresso.ARQUIVO)));
    }

    @Test
    void progressoIgnoraAssinaturaDesconhecida() throws Exception {
        Files.writeString(tmp.resolve(Progresso.ARQUIVO), "{\"feitos\":[\"nao-existe\"]}");
        Progresso p = Progresso.ler(tmp);
        assertFalse(p.feito(Lotes.dividir(achados("A.java"), 150).get(0)));
        assertFalse(p.vazio());
    }
}
