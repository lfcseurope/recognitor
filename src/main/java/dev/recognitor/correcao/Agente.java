package dev.recognitor.correcao;

import dev.recognitor.comum.Executor;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Os candidatos a aplicar as correções. O padrão é a IA local; o desenvolvedor sempre escolhe. */
public enum Agente {
    LOCAL("codex"), CLAUDE("claude"), CODEX("codex"), AGY("agy");

    private static final String NUNCA_PERGUNTAR = "approval_policy=\"never\"";

    private final String programa;

    Agente(String programa) {
        this.programa = programa;
    }

    /** O programa que aciona o agente. */
    public String programa() {
        return programa;
    }

    /** O nome em minúsculas, como aparece no painel e no histórico. */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** O agente pelo nome (local, claude, codex, agy). */
    public static Agente de(String id) {
        return valueOf(id.toUpperCase(Locale.ROOT));
    }

    /**
     * O comando que entrega a tarefa ao agente. Ele edita só a pasta do projeto, sem pedir aprovação a ninguém.
     *
     * @param tarefa o texto da tarefa
     * @param ia onde está a IA local (usado só pelo LOCAL)
     * @return o comando
     */
    public List<String> comando(String tarefa, IaLocal ia) {
        List<String> cmd = new ArrayList<>();
        switch (this) {
            case LOCAL -> {
                cmd.addAll(codex());
                // Sem os apps da conta do ChatGPT: as ferramentas deles (Linear e outros) somam ~200 mil tokens
                // em cada pedido, o que a IA local não aguenta (o InferSSD cai com GGML_ASSERT ao reservar o grafo).
                cmd.addAll(List.of("-c", "features.apps=false"));
                cmd.addAll(List.of("-c", "model_provider=inferssd",
                        "-c", "model_providers.inferssd.name=\"InferSSD\"",
                        "-c", "model_providers.inferssd.base_url=\"" + ia.url() + "\"",
                        "-c", "model_providers.inferssd.wire_api=\"responses\"",
                        "-c", "model_providers.inferssd.stream_idle_timeout_ms=3600000",
                        "-m", ia.modelo()));
            }
            case CODEX -> cmd.addAll(codex());
            case CLAUDE -> cmd.addAll(List.of("claude", "--permission-mode", "acceptEdits", "-p"));
            case AGY -> cmd.addAll(List.of("agy", "--mode", "accept-edits", "-p"));
            default -> throw new IllegalStateException("agente desconhecido: " + this);
        }
        cmd.add(tarefa);
        return cmd;
    }

    private static List<String> codex() {
        return List.of("codex", "exec", "--skip-git-repo-check", "--sandbox", "workspace-write", "-c",
                NUNCA_PERGUNTAR);
    }

    /** Os agentes cujo programa está instalado. */
    public static List<Agente> instalados(Executor ex, Path dir) {
        List<Agente> out = new ArrayList<>();
        for (Agente a : values()) {
            try {
                if (ex.rodar(List.of(a.programa, "--version"), dir, Duration.ofSeconds(20), null).codigo() == 0) {
                    out.add(a);
                }
            } catch (IOException | IllegalArgumentException e) {
                continue;
            }
        }
        return out;
    }
}
