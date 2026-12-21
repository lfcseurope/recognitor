package dev.recognitor.nucleo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/** Os achados antigos que o dono aceitou como dívida, por impressão digital. */
public final class LinhaDeBase {

    /** Caminho da linha de base dentro do projeto. */
    public static final String CAMINHO = ".recognitor/linha-de-base.json";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Set<String> impressoes;
    private final Set<String> removidas;

    private LinhaDeBase(Set<String> impressoes, Set<String> removidas) {
        this.impressoes = impressoes;
        this.removidas = removidas;
    }

    /**
     * A separação dos achados.
     *
     * @param novos os que não estão na linha de base
     * @param antigos os que estão
     */
    public record Separacao(List<Achado> novos, List<Achado> antigos) {

        /** Guarda cópias imutáveis: o resultado da régua não muda depois de pronto. */
        public Separacao {
            novos = List.copyOf(novos);
            antigos = List.copyOf(antigos);
        }
    }

    /** A impressão digital de um achado: não depende da linha, para sobreviver a código que se move. */
    public static String impressao(Achado a) {
        String trecho = a.trecho() == null ? "" : a.trecho().strip().replaceAll("\\s+", " ");
        return Leitores.sha256(a.utilitario().id() + "|" + a.regra() + "|" + a.arquivo() + "|" + trecho);
    }

    /** Lê a linha de base; um arquivo ausente dá uma base vazia. */
    public static LinhaDeBase ler(Path arquivo) {
        Set<String> imp = new HashSet<>();
        Set<String> rem = new HashSet<>();
        if (Files.isRegularFile(arquivo)) {
            try {
                JsonNode raiz = JSON.readTree(arquivo.toFile());
                for (JsonNode n : raiz.path("impressoes")) {
                    imp.add(n.path("impressao").asText());
                }
                raiz.path("removidas").forEach(n -> rem.add(n.asText()));
            } catch (IOException e) {
                throw new UncheckedIOException("linha de base ilegível: " + arquivo, e);
            }
        }
        return new LinhaDeBase(imp, rem);
    }

    /**
     * Verdadeiro se o "segredo" é uma das impressões que o próprio arquivo da linha de base lista (atuais ou
     * removidas, que o histórico do git ainda mostra): um hash de 64 caracteres que um detector (como o Parsers do
     * TruffleHog) confundiu com chave. Qualquer outro valor nesse arquivo continua sendo segredo.
     */
    public boolean ehImpressaoPropria(Achado a) {
        return "segredo".equals(a.categoria()) && CAMINHO.equals(a.arquivo()) && a.hashSegredo() != null
                && Stream.concat(impressoes.stream(), removidas.stream())
                        .anyMatch(i -> Leitores.sha256(i).equals(a.hashSegredo()));
    }

    /** Separa os achados em novos e antigos. */
    public Separacao separar(List<Achado> achados) {
        List<Achado> novos = new ArrayList<>();
        List<Achado> antigos = new ArrayList<>();
        for (Achado a : achados) {
            (impressoes.contains(impressao(a)) ? antigos : novos).add(a);
        }
        return new Separacao(List.copyOf(novos), List.copyOf(antigos));
    }

    /** Grava uma proposta de linha de base com os achados dados, sem os segredos (esses nunca viram dívida). */
    public static void gravarProposta(List<Achado> achados, Path arquivo) {
        ObjectNode raiz = JSON.createObjectNode();
        raiz.put("versao", 1);
        ArrayNode lista = raiz.putArray("impressoes");
        for (Achado a : achados) {
            if ("segredo".equals(a.categoria())) {
                continue;
            }
            lista.addObject().put("impressao", impressao(a)).put("utilitario", a.utilitario().id())
                    .put("regra", a.regra()).put("arquivo", a.arquivo());
        }
        try {
            Files.writeString(arquivo, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(raiz) + "\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Tira da linha de base as impressões que já não aparecem na proposta (o retrato da última revisão). Nunca
     * acrescenta: o que é novo continua novo. As que saem vão para "removidas", que não contam como dívida: o
     * histórico do git ainda as mostra, e assim o TruffleHog não as toma por segredo.
     *
     * @param arquivo a linha de base do projeto
     * @param proposta a linha-de-base-proposta.json do último relatório
     * @return quantas impressões saíram
     */
    public static int encolher(Path arquivo, Path proposta) throws IOException {
        if (!Files.isRegularFile(arquivo)) {
            throw new IllegalArgumentException("o projeto não tem linha de base: " + arquivo);
        }
        Set<String> atuais = ler(proposta).impressoes;
        ObjectNode raiz = (ObjectNode) JSON.readTree(arquivo.toFile());
        ArrayNode mantidas = JSON.createArrayNode();
        Set<String> removidas = new TreeSet<>();
        raiz.path("removidas").forEach(n -> removidas.add(n.asText()));
        int saiu = 0;
        for (JsonNode n : raiz.path("impressoes")) {
            if (atuais.contains(n.path("impressao").asText())) {
                mantidas.add(n);
            } else {
                removidas.add(n.path("impressao").asText());
                saiu++;
            }
        }
        raiz.set("impressoes", mantidas);
        ArrayNode listaRemovidas = raiz.putArray("removidas");
        removidas.forEach(listaRemovidas::add);
        Files.writeString(arquivo, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(raiz) + "\n");
        return saiu;
    }
}
