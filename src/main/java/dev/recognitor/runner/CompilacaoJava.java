package dev.recognitor.runner;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/** Acha o que é Java na cópia do projeto: os pom.xml de topo, as classes compiladas e as fontes. */
public final class CompilacaoJava {

    private CompilacaoJava() {
    }

    /** Verdadeiro se há algum .java ou pom.xml. */
    public static boolean temJava(Path raiz) throws IOException {
        try (Stream<Path> s = Files.walk(raiz)) {
            return s.anyMatch(p -> {
                String n = p.getFileName().toString();
                return n.endsWith(".java") || "pom.xml".equals(n);
            });
        }
    }

    /** As pastas com pom.xml que não têm outro pom.xml acima delas, dentro da raiz. */
    public static List<Path> pomsDeTopo(Path raiz) throws IOException {
        try (Stream<Path> s = Files.walk(raiz)) {
            return s.filter(p -> "pom.xml".equals(p.getFileName().toString()) && Files.isRegularFile(p))
                    .map(Path::getParent)
                    .filter(dir -> !temPomAcima(raiz, dir))
                    .sorted()
                    .toList();
        }
    }

    private static boolean temPomAcima(Path raiz, Path dir) {
        for (Path p = dir.getParent(); p != null && p.startsWith(raiz); p = p.getParent()) {
            if (Files.isRegularFile(p.resolve("pom.xml"))) {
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
