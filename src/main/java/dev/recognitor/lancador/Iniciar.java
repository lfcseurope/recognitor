package dev.recognitor.lancador;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.recognitor.comum.Caminhos;
import dev.recognitor.comum.Executor;
import dev.recognitor.comum.Saida;
import dev.recognitor.nucleo.Config;
import dev.recognitor.nucleo.LinhaDeBase;
import dev.recognitor.runner.Runner;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * O recognitor iniciar: prepara um projeto novo. Faz a primeira revisão, mostra o que viraria linha de base e,
 * com a confirmação do dono, grava a linha de base, um recognitor.yml de modelo e a trava. Não faz commit.
 */
public final class Iniciar {

    /** Quem revisa o projeto (o Lancador, fora dos testes). */
    @FunctionalInterface
    public interface Revisor {
        /** Revisa e devolve o código de saída. */
        int revisar(Path projeto) throws IOException;
    }

    /** Quem responde às perguntas (o dono, no terminal). */
    @FunctionalInterface
    public interface Pergunta {
        /** Verdadeiro se a resposta foi sim. */
        boolean sim(String texto);
    }

    /** Quem instala a trava do git. */
    @FunctionalInterface
    public interface Instalador {
        /** Instala os ganchos no repositório. */
        void instalar(Path repo) throws IOException;
    }

    private static final int INCOMPLETO = 2;
    private static final ObjectMapper JSON = new ObjectMapper();

    private final Executor ex;
    private final Path dados;
    private final Revisor revisor;
    private final Pergunta pergunta;
    private final Instalador instalador;
    private final Saida out;
    private final List<String> gravados = new ArrayList<>();

    /** Cria o iniciar com as peças dadas. */
    public Iniciar(Executor ex, Path dados, Revisor revisor, Pergunta pergunta, Instalador instalador,
            PrintStream out) {
        this.ex = ex;
        this.dados = dados;
        this.revisor = revisor;
        this.pergunta = pergunta;
        this.instalador = instalador;
        this.out = out::println;
    }

    /**
     * Prepara o projeto.
     *
     * @param projeto a raiz do repositório
     * @param sim responde sim às perguntas da linha de base e do recognitor.yml
     * @param trava instala a trava sem perguntar
     * @return 0 se terminou, o código da revisão se ela não deixou seguir, 3 se houve erro
     */
    public int executar(Path projeto, boolean sim, boolean trava) {
        Path p = projeto.toAbsolutePath().normalize();
        try {
            Optional<Path> raiz = new Git(ex).raiz(p);
            if (raiz.isEmpty() || !raiz.get().toRealPath().equals(p.toRealPath())) {
                out.println("Recognitor: rode na raiz de um repositório git" + raiz.map(r -> ": " + r).orElse(""));
                return Runner.ERRO;
            }
            int codigo = linhaDeBase(p, sim);
            if (codigo != 0) {
                return codigo;
            }
            modeloDeConfiguracao(p, sim);
            trava(p, sim, trava);
            proximosPassos(p);
            return 0;
        } catch (IOException | UncheckedIOException | IllegalStateException | IllegalArgumentException e) {
            out.println("Recognitor: erro: " + e.getMessage());
            return Runner.ERRO;
        }
    }

    private int linhaDeBase(Path p, boolean sim) throws IOException {
        Path base = p.resolve(LinhaDeBase.CAMINHO);
        if (Files.exists(base)) {
            out.println("Recognitor: o projeto já tem linha de base (" + LinhaDeBase.CAMINHO + "); não reviso de novo");
            return 0;
        }
        out.println("Recognitor: primeira revisão do projeto, para levantar a dívida antiga");
        int codigo = revisor.revisar(p);
        if (codigo == Runner.ERRO) {
            out.println("Recognitor: a revisão não terminou; nada foi gravado");
            return codigo;
        }
        if (codigo == INCOMPLETO) {
            out.println("Recognitor: a revisão ficou incompleta (algum utilitário não rodou); uma linha de base dela"
                    + " esconderia o que não foi visto. Resolva o motivo no relatório e rode de novo.");
            return codigo;
        }
        Path pasta = ultimaPasta(p);
        Path proposta = pasta.resolve("linha-de-base-proposta.json");
        JsonNode impressoes = JSON.readTree(proposta.toFile()).path("impressoes");
        if (impressoes.isEmpty()) {
            out.println("Recognitor: nada a aceitar como dívida; o projeto não precisa de linha de base");
            return 0;
        }
        resumo(impressoes, JSON.readTree(pasta.resolve("relatorio.json").toFile()).path("novos"));
        if (sim || pergunta.sim("Gravar a linha de base em " + LinhaDeBase.CAMINHO + "?")) {
            Files.createDirectories(Caminhos.pai(base));
            Files.copy(proposta, base);
            gravados.add(LinhaDeBase.CAMINHO);
        }
        return 0;
    }

    private Path ultimaPasta(Path p) {
        JsonNode ultima = new Historico(dados, Lancador.nomeDoProjeto(p)).ultimo("revisao")
                .orElseThrow(() -> new IllegalStateException("a revisão não ficou no histórico"));
        return Path.of(ultima.path("relatorio").asText()).getParent();
    }

    private void resumo(JsonNode impressoes, JsonNode novos) {
        Map<String, Integer> porUtilitario = new TreeMap<>();
        impressoes.forEach(i -> porUtilitario.merge(i.path("utilitario").asText(), 1, Integer::sum));
        int segredos = 0;
        int criticas = 0;
        for (JsonNode a : novos) {
            String categoria = a.path("categoria").asText();
            if ("segredo".equals(categoria)) {
                segredos++;
            } else if ("dependencia".equals(categoria) && "critica".equals(a.path("severidade").asText())) {
                criticas++;
            }
        }
        out.println("Recognitor: viram linha de base (dívida aceita) " + impressoes.size() + " achados:");
        porUtilitario.forEach((u, n) -> out.println("  " + u + ": " + n));
        if (segredos + criticas > 0) {
            out.println("Continuam reprovando, porque nunca viram dívida: " + segredos
                    + (segredos == 1 ? " segredo, " : " segredos, ") + criticas
                    + (criticas == 1 ? " dependência crítica" : " dependências críticas")
                    + ". Falsos positivos de segredo vão no recognitor.yml.");
        }
    }

    private void modeloDeConfiguracao(Path p, boolean sim) throws IOException {
        Path yml = p.resolve(Config.ARQUIVO);
        if (Files.exists(yml)) {
            return;
        }
        if (sim || pergunta.sim("Criar um " + Config.ARQUIVO + " de modelo (falsos positivos e exceções)?")) {
            try (InputStream in = Iniciar.class.getResourceAsStream("/modelos/recognitor.yml")) {
                if (in == null) {
                    throw new IllegalStateException("modelo do recognitor.yml ausente do jar");
                }
                Files.copy(in, yml);
            }
            gravados.add(Config.ARQUIVO);
        }
    }

    private void trava(Path p, boolean sim, boolean trava) throws IOException {
        if (trava || !sim && pergunta.sim("Instalar a trava (nenhum commit nem push sem revisão aprovada)?")) {
            instalador.instalar(p);
            out.println("Recognitor: trava instalada (pre-commit e pre-push)");
        } else {
            out.println("Recognitor: trava não instalada; para instalar: recognitor instalar-trava " + p);
        }
    }

    private void proximosPassos(Path p) {
        if (gravados.isEmpty()) {
            return;
        }
        out.println("Gravado: " + String.join(", ", gravados) + ". Próximos passos (o commit também passa pela"
                + " revisão):");
        out.println("  git -C " + p + " add " + String.join(" ", gravados));
        out.println("  recognitor " + p);
        out.println("  recognitor publicar " + p + " --mensagem \"chore: linha de base do Recognitor\"");
    }
}
