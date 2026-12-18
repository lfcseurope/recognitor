package dev.recognitor.runner;

import dev.recognitor.nucleo.Config;
import dev.recognitor.nucleo.Utilitario;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Os comandos de cada utilitário, todos sem rede. */
public final class Comandos {

    private static final String JSON = "json";

    private Comandos() {
    }

    /**
     * O comando de um utilitário sobre a cópia do projeto. O SpotBugs usa {@link #spotbugs}.
     *
     * @param u o utilitário
     * @param alvo a cópia do projeto
     * @param c a configuração do projeto
     * @param opt a pasta do Recognitor na imagem (regras baixadas na construção)
     * @return o comando
     */
    public static List<String> de(Utilitario u, Path alvo, Config c, Path opt) {
        return de(u, alvo, c, opt, false);
    }

    /**
     * O comando, escolhendo se o Semgrep respeita os comentários de supressão (por padrão, não respeita).
     */
    public static List<String> de(Utilitario u, Path alvo, Config c, Path opt, boolean respeitarSupressoes) {
        List<String> cmd = new ArrayList<>();
        switch (u) {
            case SEMGREP -> {
                cmd.addAll(List.of("semgrep", "scan", "--metrics=off", "--disable-version-check", "--config",
                        regrasSemgrep(c.regras(u), alvo, opt), "--json", "--quiet"));
                if (!respeitarSupressoes) {
                    cmd.add("--disable-nosem");
                }
                c.ignorar().forEach(i -> cmd.addAll(List.of("--exclude", i)));
            }
            case TRIVY -> {
                cmd.addAll(List.of("trivy", "fs", "--quiet", "--scanners", "vuln,misconfig,secret", "--format", JSON,
                        "--skip-db-update", "--skip-java-db-update", "--offline-scan", "--secret-config",
                        opt.resolve("trivy-secret.yaml").toString()));
                c.ignorar().forEach(i -> cmd.addAll(List.of("--skip-dirs", i)));
            }
            case BEARER -> cmd.addAll(List.of("bearer", "scan", "--format", JSON, "--quiet", "--disable-version-check",
                    "--hide-progress-bar"));
            case TRUFFLEHOG -> cmd.addAll(List.of("trufflehog", "filesystem", "--json", "--no-verification",
                    "--no-update"));
            case CHECKSTYLE -> cmd.addAll(List.of("checkstyle", "-c", regrasCheckstyle(c.regras(u), alvo, opt), "-f",
                    "xml"));
            case PMD -> cmd.addAll(List.of("pmd", "check", "--no-cache", "--no-progress", "-f", JSON, "-R",
                    c.regras(u), "-d"));
            default -> throw new IllegalArgumentException("use Comandos.spotbugs para o " + u.id());
        }
        cmd.add(alvo.toString());
        return cmd;
    }

    /** O TruffleHog no histórico do git; base vazia varre o histórico inteiro. */
    public static List<String> trufflehogGit(Path repoGit, String base) {
        List<String> cmd = new ArrayList<>(List.of("trufflehog", "git", "file://" + repoGit, "--json",
                "--no-verification", "--no-update"));
        if (base != null && !base.isBlank()) {
            cmd.addAll(List.of("--since-commit", base));
        }
        return cmd;
    }

    /** O SpotBugs sobre as classes compiladas, com as pastas de código-fonte para achar os arquivos. */
    public static List<String> spotbugs(List<Path> classes, List<Path> fontes, Path relatorio) {
        List<String> cmd = new ArrayList<>(List.of("spotbugs", "-textui", "-xml:withMessages", "-output",
                relatorio.toString()));
        if (!fontes.isEmpty()) {
            cmd.add("-sourcepath");
            cmd.add(String.join(":", fontes.stream().map(Path::toString).toList()));
        }
        classes.forEach(p -> cmd.add(p.toString()));
        return cmd;
    }

    /** A compilação Maven sem rede: o settings-offline.xml espelha tudo para o cache montado (file:///m2ro). */
    public static List<String> maven(Path opt) {
        return List.of("mvn", "-B", "-q", "-s", opt.resolve("settings-offline.xml").toString(), "compile",
                "-DskipTests");
    }

    /** Códigos de saída que ainda significam "analisou" (vários utilitários saem diferente de 0 quando acham algo). */
    public static boolean saidaOk(Utilitario u, int codigo) {
        return codigo == 0
                || u == Utilitario.PMD && codigo == 4
                || u == Utilitario.CHECKSTYLE && codigo > 0 && codigo < 1000
                || u == Utilitario.BEARER && codigo == 1
                || u == Utilitario.TRUFFLEHOG && codigo == 183;
    }

    private static String regrasSemgrep(String regras, Path alvo, Path opt) {
        if (regras.startsWith("p/")) {
            return opt.resolve("regras/semgrep-" + regras.substring(2) + ".yml").toString();
        }
        return alvo.resolve(regras).toString();
    }

    private static String regrasCheckstyle(String regras, Path alvo, Path opt) {
        if (Config.REGRAS_DO_RECOGNITOR.equals(regras)) {
            return opt.resolve("checkstyle-recognitor.xml").toString();
        }
        return alvo.resolve(regras).toString();
    }
}
