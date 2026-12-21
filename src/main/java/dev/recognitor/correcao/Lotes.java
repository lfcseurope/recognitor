package dev.recognitor.correcao;

import com.fasterxml.jackson.databind.JsonNode;
import dev.recognitor.nucleo.Leitores;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Divide muitos achados em lotes de arquivos inteiros, para caberem numa chamada do agente. */
public final class Lotes {

    /** O máximo de achados de um lote (um arquivo com mais vira um lote sozinho). */
    public static final int MAXIMO = 150;

    private Lotes() {
    }

    /**
     * Um lote: arquivos inteiros e os achados deles.
     *
     * @param arquivos os arquivos, em ordem de caminho
     * @param achados os achados desses arquivos
     */
    public record Lote(List<String> arquivos, List<JsonNode> achados) {

        /** Guarda cópias imutáveis. */
        public Lote {
            arquivos = List.copyOf(arquivos);
            achados = List.copyOf(achados);
        }

        /** Identifica o lote entre rodadas: depende só dos arquivos. */
        public String assinatura() {
            return Leitores.sha256(String.join("\n", arquivos));
        }
    }

    /** Agrupa os achados por arquivo, em ordem de caminho, sem passar de {@code maximo} por lote. */
    public static List<Lote> dividir(List<JsonNode> achados, int maximo) {
        Map<String, List<JsonNode>> porArquivo = new TreeMap<>();
        for (JsonNode a : achados) {
            porArquivo.computeIfAbsent(a.path("arquivo").asText(), k -> new ArrayList<>()).add(a);
        }
        List<Lote> lotes = new ArrayList<>();
        List<String> arquivos = new ArrayList<>();
        List<JsonNode> doLote = new ArrayList<>();
        for (Map.Entry<String, List<JsonNode>> e : porArquivo.entrySet()) {
            if (!doLote.isEmpty() && doLote.size() + e.getValue().size() > maximo) {
                lotes.add(new Lote(arquivos, doLote));
                arquivos = new ArrayList<>();
                doLote = new ArrayList<>();
            }
            arquivos.add(e.getKey());
            doLote.addAll(e.getValue());
        }
        if (!doLote.isEmpty()) {
            lotes.add(new Lote(arquivos, doLote));
        }
        return lotes;
    }
}
