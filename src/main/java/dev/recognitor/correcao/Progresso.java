package dev.recognitor.correcao;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;

/** Os lotes já corrigidos de um relatório, para retomar uma correção interrompida. */
public final class Progresso {

    /** O arquivo, na pasta do relatório. */
    public static final String ARQUIVO = "correcao-progresso.json";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Path arquivo;
    private final Set<String> feitos;

    private Progresso(Path arquivo, Set<String> feitos) {
        this.arquivo = arquivo;
        this.feitos = feitos;
    }

    /** Lê o progresso da pasta do relatório; sem arquivo, nada foi feito. */
    public static Progresso ler(Path pastaRelatorio) throws IOException {
        Path arq = pastaRelatorio.resolve(ARQUIVO);
        Set<String> feitos = new LinkedHashSet<>();
        if (Files.isRegularFile(arq)) {
            for (JsonNode n : JSON.readTree(arq.toFile()).path("feitos")) {
                feitos.add(n.asText());
            }
        }
        return new Progresso(arq, feitos);
    }

    /** Verdadeiro se o lote já foi corrigido. */
    public boolean feito(Lotes.Lote lote) {
        return feitos.contains(lote.assinatura());
    }

    /** Verdadeiro se nenhum lote foi marcado ainda (primeira rodada). */
    public boolean vazio() {
        return feitos.isEmpty();
    }

    /** Marca o lote como corrigido e grava na hora. */
    public void marcar(Lotes.Lote lote) throws IOException {
        feitos.add(lote.assinatura());
        ObjectNode raiz = JSON.createObjectNode();
        ArrayNode lista = raiz.putArray("feitos");
        feitos.forEach(lista::add);
        Files.writeString(arquivo, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(raiz) + "\n");
    }
}
