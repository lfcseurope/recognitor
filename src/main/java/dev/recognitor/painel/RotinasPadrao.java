package dev.recognitor.painel;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recognitor.comum.Executor;
import dev.recognitor.correcao.Agente;
import dev.recognitor.correcao.Correcao;
import dev.recognitor.correcao.IaLocal;
import dev.recognitor.lancador.Historico;
import dev.recognitor.lancador.Lancador;
import dev.recognitor.lancador.Situacao;
import dev.recognitor.publicacao.Publicacao;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/** As rotinas de verdade: o lançador, a correção e a publicação, sobre um projeto. */
public final class RotinasPadrao implements Rotinas {

    private static final String ORIGEM = "painel";

    private final Executor ex;
    private final Path projeto;
    private final Path dados;
    private final List<String> agentes;
    private final boolean podeRemoto;

    /** As rotinas do projeto. Os agentes instalados e a permissão no remoto são consultados uma vez. */
    public RotinasPadrao(Executor ex, Path projeto, Path dados) {
        this.ex = ex;
        this.projeto = projeto.toAbsolutePath().normalize();
        this.dados = dados;
        this.agentes = Agente.instalados(ex, this.projeto).stream().map(Agente::id).toList();
        this.podeRemoto = new Publicacao(ex, dados).podePublicarRemoto(this.projeto);
    }

    @Override
    public ObjectNode situacao() throws IOException {
        return Situacao.de(ex, dados, projeto);
    }

    @Override
    public List<JsonNode> historico() {
        return historicoDoProjeto().ler();
    }

    @Override
    public List<String> agentes() {
        return List.copyOf(agentes);
    }

    @Override
    public boolean podePublicarRemoto() {
        return podeRemoto;
    }

    @Override
    public String revisar(boolean reusar, boolean respeitarSupressoes) {
        int codigo = Lancador.padrao().revisar(projeto, new Lancador.Opcoes(ORIGEM, reusar, null,
                respeitarSupressoes));
        return switch (codigo) {
            case 0 -> "APROVADO";
            case 1 -> "REPROVADO";
            case 2 -> "INCOMPLETO";
            default -> "erro na revisão (código " + codigo + ")";
        };
    }

    @Override
    public String corrigir(String agente) throws IOException {
        Agente a = Agente.de(agente);
        Path relatorio = Correcao.ultimoRelatorio(dados, projeto);
        boolean respeitar = historicoDoProjeto().ultimo("revisao")
                .map(r -> r.path("supressoes_respeitadas").asBoolean(false)).orElse(false);
        IaLocal ia = a == Agente.LOCAL ? IaLocal.padrao() : null;
        int codigo = new Correcao(ex, dados, ia).executar(projeto, a, relatorio, ORIGEM);
        return switch (codigo) {
            case 0 -> "correção aplicada; nova revisão: " + revisar(false, respeitar);
            case 1 -> "correção RECUSADA: o agente fez commit ou mexeu na configuração (veja o histórico)";
            case Correcao.NADA_A_CORRIGIR -> "nada a corrigir: a última revisão não deixou achados novos";
            default -> "o agente falhou ou não mudou nada (veja o histórico e o log na pasta do relatório)";
        };
    }

    @Override
    public String publicar(String modo, String mensagem) throws IOException {
        Publicacao.Resultado r = new Publicacao(ex, dados).publicar(projeto, Publicacao.Modo.de(modo), mensagem,
                ORIGEM);
        return r.mensagem() + (r.commit().isEmpty() ? "" : " — " + r.commit())
                + (r.pr().isEmpty() ? "" : " — " + r.pr());
    }

    private Historico historicoDoProjeto() {
        return new Historico(dados, Lancador.nomeDoProjeto(projeto));
    }
}
