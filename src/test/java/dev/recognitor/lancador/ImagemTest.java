package dev.recognitor.lancador;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** O que vai para a imagem além dos utilitários. */
class ImagemTest {

    @Test
    void imagemLevaConfiguracaoSegredosTrivy() throws IOException {
        assertTrue(Imagem.ARQUIVOS.contains("trivy-secret.yaml"));
        try (InputStream in = Imagem.class.getResourceAsStream("/imagem/trivy-secret.yaml")) {
            assertTrue(in != null, "trivy-secret.yaml ausente dos recursos da imagem");
            String cfg = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(cfg.contains("disable-allow-rules:") && cfg.contains("- tests"), cfg);
        }
        try (InputStream in = Imagem.class.getResourceAsStream("/imagem/Dockerfile")) {
            String dockerfile = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(dockerfile.contains("trivy-secret.yaml"), "o Dockerfile copia a configuração");
        }
    }
}
