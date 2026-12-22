package dev.recognitor.nucleo;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Escreve o relatório: relatorio.md para o dono, relatorio.json para as máquinas e a proposta de linha de base. */
public final class Relatorio {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String NENHUM = "- nenhum\n";

    private Relatorio() {
    }

    /**
     * O cabeçalho do relatório.
     *
     * @param projeto nome do projeto
     * @param arvore hash da árvore do git analisada (ou "sem-git")
     * @param quando quando a revisão começou
     * @param solicitante quem pediu (dono, claude-code, tantum…)
     * @param imagemReusada verdadeiro se a imagem não foi montada na hora
     * @param supressoesRespeitadas verdadeiro se os comentários de supressão (nosemgrep) foram respeitados
     * @param gravidade a partir de que gravidade a revisão reprova, em palavras
     */
    public record Cabecalho(String projeto, String arvore, Instant quando, String solicitante,
            boolean imagemReusada, boolean supressoesRespeitadas, String gravidade) {
    }

    /** Escreve os três arquivos na pasta. */
    public static void escrever(Path pasta, Cabecalho c, Veredito v, List<Execucao> ex, LinhaDeBase.Separacao s,
            List<Achado> falsosPositivosAceitos) {
        escrever(pasta, c, v, ex, s, falsosPositivosAceitos, List.of());
    }

    /** Escreve os três arquivos na pasta, com as exceções aceitas. */
    public static void escrever(Path pasta, Cabecalho c, Veredito v, List<Execucao> ex, LinhaDeBase.Separacao s,
            List<Achado> falsosPositivosAceitos, List<Achado> excecoesAceitas) {
        try {
            Files.createDirectories(pasta);
            Files.writeString(pasta.resolve("relatorio.md"), markdown(c, v, ex, s, falsosPositivosAceitos,
                    excecoesAceitas));
            Files.writeString(pasta.resolve("relatorio.json"), JSON.writerWithDefaultPrettyPrinter()
                    .writeValueAsString(json(c, v, ex, s, falsosPositivosAceitos, excecoesAceitas)) + "\n");
            List<Achado> todos = new ArrayList<>(s.novos());
            todos.addAll(s.antigos());
            LinhaDeBase.gravarProposta(todos, pasta.resolve("linha-de-base-proposta.json"));
        } catch (IOException e) {
            throw new UncheckedIOException("não consegui escrever o relatório em " + pasta, e);
        }
    }

    private static String markdown(Cabecalho c, Veredito v, List<Execucao> ex, LinhaDeBase.Separacao s,
            List<Achado> fp, List<Achado> excecoes) {
        StringBuilder md = new StringBuilder();
        md.append("# ").append(v.estado()).append(" — Recognitor\n\n");
        md.append("- Projeto: ").append(c.projeto()).append('\n');
        md.append("- Árvore: ").append(c.arvore()).append('\n');
        md.append("- Data: ").append(c.quando()).append('\n');
        md.append("- Solicitante: ").append(c.solicitante()).append('\n');
        md.append("- Reprova a partir de: ").append(c.gravidade())
                .append(" — má prática e segredo reprovam sempre\n");
        if (c.imagemReusada()) {
            md.append("- Atenção: imagem reusada; os utilitários podem não estar na última versão\n");
        }
        if (c.supressoesRespeitadas()) {
            md.append("- Atenção: comentários de supressão (nosemgrep) foram respeitados nesta revisão\n");
        }
        md.append("- Versões: ");
        md.append(String.join(", ", ex.stream().map(e -> e.u().id() + " " + e.versao()).toList())).append("\n\n");

        md.append("## Motivos\n\n");
        secao(md, v.motivos().stream().map(m -> "- " + m + "\n").toList());

        md.append("## Refatorar agora\n\n");
        secao(md, ordenados(s.novos()).stream().filter(a -> "ma_pratica".equals(a.categoria()))
                .map(Relatorio::linha).toList());

        md.append("## Novos achados\n\n");
        secao(md, ordenados(s.novos()).stream().map(a -> "- [" + a.severidade() + "] " + a.utilitario().id() + ": "
                + linha(a).substring(2)).toList());

        md.append("## Utilitários que não rodaram\n\n");
        secao(md, ex.stream().filter(e -> e.estado() != Execucao.Estado.RODOU)
                .map(e -> "- " + e.u().id() + " (" + e.estado() + "): " + e.motivo() + "\n").toList());

        md.append("## Falsos positivos aceitos\n\n");
        secao(md, fp.stream().map(Relatorio::linha).toList());

        md.append("## Exceções aceitas\n\n");
        secao(md, excecoes.stream().map(Relatorio::linha).toList());

        md.append("## Dívida\n\n");
        secao(md, antigosPorUtilitario(s.antigos()).entrySet().stream()
                .map(e -> "- " + e.getKey() + ": " + e.getValue() + "\n").toList());
        return md.toString();
    }

    private static void secao(StringBuilder md, List<String> linhas) {
        if (linhas.isEmpty()) {
            md.append(NENHUM);
        } else {
            linhas.forEach(md::append);
        }
        md.append('\n');
    }

    private static String linha(Achado a) {
        String onde = a.linha() > 0 ? a.arquivo() + ":" + a.linha() : a.arquivo();
        return "- " + onde + " — " + a.regra() + " — " + a.mensagem() + "\n";
    }

    private static List<Achado> ordenados(List<Achado> achados) {
        return achados.stream().sorted(Comparator.comparingInt((Achado a) -> Severidade.ordem(a.severidade()))
                .thenComparing(Achado::arquivo).thenComparingInt(Achado::linha)).toList();
    }

    private static Map<String, Integer> antigosPorUtilitario(List<Achado> antigos) {
        Map<String, Integer> m = new TreeMap<>();
        antigos.forEach(a -> m.merge(a.utilitario().id(), 1, Integer::sum));
        return m;
    }

    private static ObjectNode json(Cabecalho c, Veredito v, List<Execucao> ex, LinhaDeBase.Separacao s,
            List<Achado> fp, List<Achado> excecoes) {
        ObjectNode raiz = JSON.createObjectNode();
        raiz.put("veredito", v.estado().name());
        raiz.put("codigo", v.codigoSaida());
        ObjectNode cab = raiz.putObject("cabecalho");
        cab.put("projeto", c.projeto()).put("arvore", c.arvore()).put("quando", c.quando().toString())
                .put("solicitante", c.solicitante()).put("imagem_reusada", c.imagemReusada())
                .put("supressoes_respeitadas", c.supressoesRespeitadas()).put("reprova_a_partir_de", c.gravidade());
        ArrayNode motivos = raiz.putArray("motivos");
        v.motivos().forEach(motivos::add);
        ArrayNode execucoes = raiz.putArray("execucoes");
        for (Execucao e : ex) {
            execucoes.addObject().put("utilitario", e.u().id()).put("estado", e.estado().name())
                    .put("motivo", e.motivo()).put("segundos", e.duracao().toSeconds()).put("versao", e.versao());
        }
        achados(raiz.putArray("novos"), ordenados(s.novos()), excecoes, fp);
        achados(raiz.putArray("antigos"), ordenados(s.antigos()), excecoes, fp);
        ObjectNode antigos = raiz.putObject("antigos_por_utilitario");
        antigosPorUtilitario(s.antigos()).forEach(antigos::put);
        achados(raiz.putArray("falsos_positivos_aceitos"), fp, List.of(), List.of());
        return raiz;
    }

    /**
     * Escreve os achados; os que o dono aceitou levam "excecao_aceita" ou "falso_positivo_aceito", para ninguém
     * corrigi-los.
     */
    private static void achados(ArrayNode lista, List<Achado> achados, List<Achado> excecoes, List<Achado> fp) {
        for (Achado a : achados) {
            ObjectNode o = lista.addObject();
            o.put("utilitario", a.utilitario().id()).put("regra", a.regra()).put("severidade", a.severidade())
                    .put("categoria", a.categoria()).put("arquivo", a.arquivo()).put("linha", a.linha())
                    .put("mensagem", a.mensagem());
            if (a.hashSegredo() != null) {
                o.put("hash_segredo", a.hashSegredo());
            }
            if (excecoes.contains(a)) {
                o.put("excecao_aceita", true);
            }
            if (fp.contains(a)) {
                o.put("falso_positivo_aceito", true);
            }
        }
    }
}
