package dev.recognitor.lancador;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** O comando docker run do runner, com as travas do design. */
public final class Docker {

    private Docker() {
    }

    /**
     * As montagens e os argumentos do runner.
     *
     * @param tag a imagem
     * @param projeto a pasta exportada (só leitura)
     * @param m2 o cache do Maven do host (só leitura); null se não existir
     * @param pastaGit o .git do projeto, montado em /repo/.git (só leitura); null se não houver histórico
     * @param base de onde o histórico não publicado começa; vazio varre tudo
     * @param saida a pasta do relatório (a única gravável)
     * @param usuario uid:gid do dono, para os arquivos gerados serem dele
     * @param solicitante quem pediu
     * @param nome o nome do projeto
     * @param arvore o hash da árvore
     * @param respeitarSupressoes se o Semgrep respeita os comentários nosemgrep
     */
    public record Run(String tag, Path projeto, Path m2, Path pastaGit, String base, Path saida, String usuario,
            String solicitante, String nome, String arvore, boolean respeitarSupressoes) {
    }

    /** O comando: sem rede, sem capacidades, sem segredos do host; projeto e histórico só para leitura. */
    public static List<String> comandoRun(Run r) {
        List<String> cmd = new ArrayList<>(List.of("docker", "run", "--rm", "--network", "none", "--cap-drop", "ALL",
                "--security-opt", "no-new-privileges", "--user", r.usuario(), "-e", "HOME=/tmp"));
        montar(cmd, r.projeto(), "/trabalho/projeto", true);
        if (r.m2() != null) {
            montar(cmd, r.m2(), "/m2ro", true);
        }
        if (r.pastaGit() != null) {
            montar(cmd, r.pastaGit(), "/repo/.git", true);
        }
        montar(cmd, r.saida(), "/saida", false);
        cmd.addAll(List.of(r.tag(), "runner", "--projeto", "/trabalho/projeto", "--saida", "/saida"));
        if (r.pastaGit() != null) {
            cmd.addAll(List.of("--repo-git", "/repo", "--base", r.base()));
        }
        cmd.addAll(List.of("--solicitante", r.solicitante(), "--nome", r.nome(), "--arvore", r.arvore()));
        if (r.respeitarSupressoes()) {
            cmd.addAll(List.of("--respeitar-supressoes", "sim"));
        }
        return cmd;
    }

    private static void montar(List<String> cmd, Path origem, String destino, boolean soLeitura) {
        String src = origem.toString();
        if (src.contains(",")) {
            throw new IllegalArgumentException("caminho com vírgula não pode ser montado no Docker: " + src);
        }
        cmd.add("--mount");
        cmd.add("type=bind,src=" + src + ",dst=" + destino + (soLeitura ? ",readonly" : ""));
    }
}
