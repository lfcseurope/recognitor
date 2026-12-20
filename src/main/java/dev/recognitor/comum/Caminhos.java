package dev.recognitor.comum;

import java.nio.file.Path;

/** Partes de um caminho sem null: getParent e getFileName devolvem null na raiz, e aqui isso vira um erro claro. */
public final class Caminhos {

    private Caminhos() {
    }

    /** A pasta acima do caminho; erro se não houver (a raiz). */
    public static Path pai(Path p) {
        Path pai = p.getParent();
        if (pai == null) {
            throw new IllegalArgumentException("caminho sem pasta acima: " + p);
        }
        return pai;
    }

    /** O nome do último trecho do caminho; erro se não houver (a raiz). */
    public static String nome(Path p) {
        Path nome = p.getFileName();
        if (nome == null) {
            throw new IllegalArgumentException("caminho sem nome: " + p);
        }
        return nome.toString();
    }

    /** O nome do último trecho, ou vazio na raiz: para filtros que percorrem árvores inteiras. */
    public static String nomeOuVazio(Path p) {
        Path nome = p.getFileName();
        return nome == null ? "" : nome.toString();
    }
}
