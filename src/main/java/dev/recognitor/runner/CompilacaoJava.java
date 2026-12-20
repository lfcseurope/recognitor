package dev.recognitor.runner;

import dev.recognitor.comum.Caminhos;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Acha o que é Java na cópia do projeto: os pom.xml de topo, as classes compiladas e as fontes. */
public final class CompilacaoJava {

    private static final Pattern MODULO = Pattern.compile("<module>([^<]+)</module>");

    private CompilacaoJava() {
    }

    /** Verdadeiro se há algum .java ou pom.xml. */
    public static boolean temJava(Path raiz) throws IOException {
        try (Stream<Path> s = Files.walk(raiz)) {
            return s.anyMatch(p -> {
                String n = Caminhos.nomeOuVazio(p);
                return n.endsWith(".java") || "pom.xml".equals(n);
            });
        }
    }

    /**
     * As pastas com pom.xml que não têm outro pom.xml válido acima delas, dentro da raiz. Um agregador quebrado
     * (módulo que não existe ou fica fora da raiz) não compila aqui: é pulado, e os projetos abaixo dele ganham vez.
     */
    public static List<Path> pomsDeTopo(Path raiz) throws IOException {
        try (Stream<Path> s = Files.walk(raiz)) {
            return s.filter(p -> "pom.xml".equals(Caminhos.nomeOuVazio(p)) && Files.isRegularFile(p))
                    .map(Caminhos::pai)
                    .filter(dir -> !agregadorQuebrado(raiz, dir) && !temPomValidoAcima(raiz, dir))
                    .sorted()
                    .toList();
        }
    }

    private static boolean temPomValidoAcima(Path raiz, Path dir) {
        for (Path p = dir.getParent(); p != null && p.startsWith(raiz); p = p.getParent()) {
            if (Files.isRegularFile(p.resolve("pom.xml")) && !agregadorQuebrado(raiz, p)) {
                return true;
            }
        }
        return false;
    }

    /** Verdadeiro se o pom lista um módulo que não existe ou que fica fora da raiz. */
    static boolean agregadorQuebrado(Path raiz, Path dir) {
        String pom;
        try {
            pom = Files.readString(dir.resolve("pom.xml"));
        } catch (IOException e) {
            return true;
        }
        Matcher m = MODULO.matcher(pom);
        while (m.find()) {
            Path modulo = dir.resolve(m.group(1).strip()).normalize();
            if (!modulo.startsWith(raiz) || !Files.isRegularFile(modulo.resolve("pom.xml"))) {
                return true;
            }
        }
        return false;
    }

    /** Todas as pastas target/classes que existem. */
    public static List<Path> classes(Path raiz) throws IOException {
        return pastas(raiz, "target/classes");
    }

    /** Todas as pastas src/main/java que existem. */
    public static List<Path> fontes(Path raiz) throws IOException {
        return pastas(raiz, "src/main/java");
    }

    private static List<Path> pastas(Path raiz, String fim) throws IOException {
        try (Stream<Path> s = Files.walk(raiz)) {
            return s.filter(p -> Files.isDirectory(p) && p.endsWith(fim)).sorted().toList();
        }
    }
}
