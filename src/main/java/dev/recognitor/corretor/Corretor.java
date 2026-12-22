package dev.recognitor.corretor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;

/** O agente de correção do Recognitor: um laço curto entre o modelo e as {@link Ferramentas}. */
public final class Corretor {

    /** As instruções fixas, curtas de propósito: cada token conta, principalmente na IA local. */
    public static final String INSTRUCOES =
            """
            Você é o agente de correção do Recognitor, que faz code review por utilitários (Semgrep, Trivy, Bearer,
            TruffleHog, Checkstyle, PMD, SpotBugs). Corrija os achados da tarefa no código.
            Regras: não faça commit; não mexa no recognitor.yml nem em .recognitor/; nunca cale um utilitário com
            supressão (nosemgrep, NOPMD, @SuppressWarnings...): refatore de verdade; não mude contratos (rotas HTTP,
            campos JSON, tabelas, API usada por outros módulos); mude só o necessário; mantenha os testes passando.
            Ferramentas: ler (veja o trecho antes de trocar), trocar (trecho exato que aparece uma vez), testar
            (quando existir), propor_arquivo (arquivo novo: o dono decide), terminar (sempre no fim, dizendo o que
            ficou sem corrigir e por quê). Um resultado que começa com ERRO: explica o que corrigir na chamada.
            """;

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_SEM_FERRAMENTA = 3;

    /**
     * Como terminou um lote.
     *
     * @param terminou verdadeiro se o modelo chamou "terminar"
     * @param passos as respostas do modelo
     * @param tokensEntrada a soma dos tokens de prompt
     * @param tokensSaida a soma dos tokens gerados
     * @param motivo por que parou, se não terminou
     * @param resumo o resumo dado em "terminar"
     */
    public record Resultado(boolean terminou, int passos, long tokensEntrada, long tokensSaida, String motivo,
            String resumo) {
    }

    /** O prazo de um lote, o mesmo dos CLIs. */
    public static final Duration PRAZO = Duration.ofMinutes(60);

    private final int maxPassos;
    private final long maxTokens;
    private final Duration prazo;

    /** Cria o agente com os limites por lote e o prazo de 60 minutos, como os CLIs. */
    public Corretor(int maxPassos, long maxTokens) {
        this(maxPassos, maxTokens, PRAZO);
    }

    /** Cria o agente com os limites por lote e o prazo do lote. */
    public Corretor(int maxPassos, long maxTokens, Duration prazo) {
        this.maxPassos = maxPassos;
        this.maxTokens = maxTokens;
        this.prazo = prazo;
    }

    /** Os limites padrão: 80 passos e 400 mil tokens (RECOGNITOR_CORRETOR_TOKENS troca o teto). */
    public static Corretor padrao() {
        String t = System.getenv("RECOGNITOR_CORRETOR_TOKENS");
        return new Corretor(80, t == null || t.isBlank() ? 400_000 : Long.parseLong(t.strip()));
    }

    /**
     * Corrige um lote.
     *
     * @param tarefa o texto da tarefa (os achados e as regras)
     * @param modelo quem responde
     * @param ferramentas as ferramentas do lote
     * @param log o log do lote, uma linha JSON por passo
     * @return como terminou
     * @throws IOException se o modelo não respondeu
     */
    public Resultado corrigir(String tarefa, Modelo modelo, Ferramentas ferramentas, Path log) throws IOException {
        ArrayNode mensagens = JSON.createArrayNode();
        mensagens.addObject().put("role", "system").put("content", INSTRUCOES);
        mensagens.addObject().put("role", "user").put("content", tarefa);
        ArrayNode definicoes = ferramentas.definicoes();
        long entrada = 0;
        long saida = 0;
        int semFerramenta = 0;
        final Instant limite = Instant.now().plus(prazo);
        for (int passo = 1; passo <= maxPassos; passo++) {
            Modelo.Resposta r = modelo.responder(mensagens, definicoes);
            entrada += r.tokensEntrada();
            saida += r.tokensSaida();
            mensagens.add(r.mensagem());
            if (r.chamadas().isEmpty()) {
                registrar(log, passo, r, "", "", r.mensagem().path("content").asText(""));
                semFerramenta++;
                if (semFerramenta >= MAX_SEM_FERRAMENTA) {
                    return new Resultado(false, passo, entrada, saida, "o modelo respondeu " + semFerramenta
                            + " vezes sem usar ferramenta", "");
                }
                mensagens.addObject().put("role", "user").put("content",
                        "Use as ferramentas para corrigir e termine com terminar.");
            } else {
                semFerramenta = 0;
                for (Modelo.Chamada c : r.chamadas()) {
                    String resultado = ferramentas.executar(c.nome(), c.argumentos());
                    mensagens.addObject().put("role", "tool").put("tool_call_id", c.id()).put("content", resultado);
                    registrar(log, passo, r, c.nome(), c.argumentos(), resultado);
                }
                if (ferramentas.terminou()) {
                    return new Resultado(true, passo, entrada, saida, "", ferramentas.resumo());
                }
            }
            if (entrada + saida > maxTokens) {
                return new Resultado(false, passo, entrada, saida, "passou do teto de " + maxTokens + " tokens", "");
            }
            if (!Instant.now().isBefore(limite)) {
                return new Resultado(false, passo, entrada, saida, "passou do prazo de " + prazo.toMinutes()
                        + " minutos", "");
            }
        }
        return new Resultado(false, maxPassos, entrada, saida, "passou do limite de " + maxPassos + " passos", "");
    }

    private static void registrar(Path log, int passo, Modelo.Resposta r, String ferramenta, String argumentos,
            String resultado) throws IOException {
        ObjectNode l = JSON.createObjectNode().put("passo", passo).put("tokens_entrada", r.tokensEntrada())
                .put("tokens_saida", r.tokensSaida()).put("ferramenta", ferramenta)
                .put("argumentos", corte(argumentos, 200)).put("resultado", corte(resultado, 300));
        Path pai = log.toAbsolutePath().getParent();
        if (pai != null) {
            Files.createDirectories(pai);
        }
        Files.writeString(log, JSON.writeValueAsString(l) + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.APPEND);
    }

    private static String corte(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }
}
