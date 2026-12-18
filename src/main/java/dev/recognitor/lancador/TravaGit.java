package dev.recognitor.lancador;

import dev.recognitor.comum.ProcessoExecutor;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

/** Instala os ganchos pre-commit e pre-push que conferem as aprovações. */
public final class TravaGit {

    /** A marca que identifica um gancho do Recognitor. */
    static final String MARCA = "# recognitor";

    private TravaGit() {
    }

    /**
     * Instala os dois ganchos.
     *
     * @param repo o repositório
     * @param recognitor o comando que roda o Recognitor (ex.: java -jar /caminho/recognitor.jar)
     * @throws IllegalStateException se já houver um gancho que não é do Recognitor
     */
    public static void instalar(Path repo, List<String> recognitor) throws IOException {
        Path ganchos = new Git(new ProcessoExecutor()).pastaGit(repo).resolve("hooks");
        Files.createDirectories(ganchos);
        String cmd = String.join(" ", recognitor.stream().map(TravaGit::aspas).toList());
        for (String nome : List.of("pre-commit", "pre-push")) {
            Path g = ganchos.resolve(nome);
            if (Files.exists(g) && !Files.readString(g, StandardCharsets.UTF_8).contains(MARCA)) {
                throw new IllegalStateException("já existe um gancho " + nome + " que não é do Recognitor em " + g
                        + "; junte os dois à mão ou remova o antigo");
            }
        }
        escrever(ganchos.resolve("pre-commit"), cmd + " conferir --index");
        escrever(ganchos.resolve("pre-push"), cmd + " conferir --push");
    }

    private static void escrever(Path gancho, String linha) throws IOException {
        Files.writeString(gancho, "#!/bin/sh\n" + MARCA + ": nenhum commit sem passar pelo Recognitor\nexec " + linha
                + "\n");
        Files.setPosixFilePermissions(gancho, PosixFilePermissions.fromString("rwx------"));
    }

    private static String aspas(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }
}
