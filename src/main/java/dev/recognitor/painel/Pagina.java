package dev.recognitor.painel;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/** Gera a página do painel a partir do modelo. */
public final class Pagina {

    private Pagina() {
    }

    /**
     * A página de um projeto.
     *
     * @param projeto o nome do projeto
     * @param token o token da sessão
     * @return o HTML
     */
    public static String gerar(String projeto, String token) {
        try (InputStream in = Pagina.class.getResourceAsStream("/painel/painel.html")) {
            if (in == null) {
                throw new IllegalStateException("modelo do painel ausente no jar");
            }
            String modelo = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return modelo.replace("{{PROJETO}}", escapar(projeto)).replace("{{TOKEN}}", token);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String escapar(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
