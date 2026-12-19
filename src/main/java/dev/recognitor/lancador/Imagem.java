package dev.recognitor.lancador;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.nio.file.StandardCopyOption;
import java.util.List;

/** O contexto de construção da imagem: os arquivos de imagem/ (dentro do jar) e o próprio jar. */
public final class Imagem {

    /** Os arquivos da imagem, nos recursos do jar. */
    static final List<String> ARQUIVOS = List.of("Dockerfile", "instalar-utilitarios.sh", "checkstyle-recognitor.py",
            "settings-offline.xml", "trivy-secret.yaml");

    private Imagem() {
    }

    /** O jar de onde o Recognitor está rodando. */
    public static Path jarAtual() {
        try {
            return Path.of(Imagem.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Prepara a pasta de contexto da imagem dos utilitários (sem o jar). */
    public static void prepararContextoUtilitarios(Path destino) {
        try {
            Files.createDirectories(destino);
            for (String a : ARQUIVOS) {
                copiarRecurso(a, destino.resolve(a));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("não consegui preparar o contexto da imagem", e);
        }
    }

    /** Prepara a pasta de contexto da camada do Recognitor: o Dockerfile.revisao e o jar. */
    public static void prepararContextoRevisao(Path jar, Path destino) {
        try {
            Files.createDirectories(destino);
            copiarRecurso("Dockerfile.revisao", destino.resolve("Dockerfile"));
            Files.copy(jar, destino.resolve("recognitor.jar"), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("não consegui preparar o contexto da imagem", e);
        }
    }

    private static void copiarRecurso(String nome, Path destino) throws IOException {
        try (InputStream in = Imagem.class.getResourceAsStream("/imagem/" + nome)) {
            if (in == null) {
                throw new IOException("recurso ausente: imagem/" + nome);
            }
            Files.copy(in, destino, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** O comando que monta a imagem dos utilitários do zero, puxando a base de novo e sem cache. */
    public static List<String> comandoBuild(String tag, Path contexto) {
        return List.of("docker", "build", "--pull", "--no-cache", "-q", "-t", tag, contexto.toString());
    }

    /** O comando que monta a camada do Recognitor sobre a imagem local dos utilitários (nada a puxar). */
    public static List<String> comandoBuildRevisao(String tag, String base, Path contexto) {
        return List.of("docker", "build", "-q", "--build-arg", "BASE=" + base, "-t", tag, contexto.toString());
    }

    /** O SHA-256 do jar, para saber se uma imagem guardada tem este mesmo Recognitor dentro. */
    public static String hashDoJar(Path jar) throws IOException {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(jar));
            return HexFormat.of().formatHex(h);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
