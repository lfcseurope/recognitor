package dev.recognitor.nucleo;

import java.util.Locale;

/** Os 7 utilitários do Recognitor. */
public enum Utilitario {
    SEMGREP, TRIVY, BEARER, TRUFFLEHOG, CHECKSTYLE, PMD, SPOTBUGS;

    /** Verdadeiro para os utilitários que só se aplicam a Java. */
    public boolean soJava() {
        return this == CHECKSTYLE || this == PMD || this == SPOTBUGS;
    }

    /** Nome em minúsculas, como aparece na configuração e nos relatórios. */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }
}
