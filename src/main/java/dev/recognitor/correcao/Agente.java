package dev.recognitor.correcao;

import dev.recognitor.comum.Executor;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Os candidatos a aplicar as correções; o dono sempre escolhe. LOCAL (o padrão), OPENAI, GEMINI e ANTHROPIC usam o
 * agente de correção do próprio Recognitor; CLAUDE, CODEX e AGY são os CLIs, o plano B enquanto não há chave de API.
 */
public enum Agente {
    LOCAL(null), OPENAI(null), GEMINI(null), ANTHROPIC(null), CLAUDE("claude"), CODEX("codex"), AGY("agy");

    private static final String NUNCA_PERGUNTAR = "approval_policy=\"never\"";

    private static final List<String> SO_EDITAR = List.of("features.apps=false", "features.plugins=false",
            "features.multi_agent=false", "features.goals=false", "features.image_generation=false",
            "features.browser_use=false", "features.in_app_browser=false", "web_search=\"disabled\"");

    private final String programa;

    Agente(String programa) {
        this.programa = programa;
    }

    /** O programa que aciona o agente; vazio no agente próprio. */
    public String programa() {
        return programa == null ? "" : programa;
    }

    /** Se é o agente de correção do próprio Recognitor (e não um CLI). */
    public boolean proprio() {
        return programa == null;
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
     * O comando que entrega a tarefa ao CLI. Ele edita só a pasta do projeto, sem pedir aprovação a ninguém.
     *
     * @param tarefa o texto da tarefa
     * @return o comando
     * @throws IllegalStateException no agente próprio, que não é um programa
     */
    public List<String> comando(String tarefa) {
        List<String> cmd = new ArrayList<>();
        switch (this) {
            case CODEX -> cmd.addAll(codex());
            case CLAUDE -> cmd.addAll(List.of("claude", "--permission-mode", "acceptEdits", "--strict-mcp-config",
                    "--tools", "Read,Edit,Write,Bash,Glob,Grep", "--disable-slash-commands", "-p"));
            case AGY -> cmd.addAll(List.of("agy", "--mode", "accept-edits", "-p"));
            default -> throw new IllegalStateException(id() + " é o agente próprio do Recognitor, não um CLI");
        }
        cmd.add(tarefa);
        return cmd;
    }

    /**
     * O Codex da correção só edita código: sem os apps da conta do ChatGPT (Linear, Gmail, GitHub... ~200 mil
     * tokens de ferramentas em cada pedido, que derrubam a IA local), plugins, subagentes, metas, imagens, navegador
     * nem busca na web. Fica o shell, que lê, edita e roda os testes. Fora do Recognitor, o Codex segue como está.
     */
    private static List<String> codex() {
        List<String> cmd = new ArrayList<>(List.of("codex", "exec", "--skip-git-repo-check", "--sandbox",
                "workspace-write", "-c", NUNCA_PERGUNTAR));
        for (String desligado : SO_EDITAR) {
            cmd.addAll(List.of("-c", desligado));
        }
        return cmd;
    }

    /** Os CLIs cujo programa está instalado (o agente próprio não é programa). */
    public static List<Agente> instalados(Executor ex, Path dir) {
        List<Agente> out = new ArrayList<>();
        for (Agente a : values()) {
            if (a.proprio()) {
                continue;
            }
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
