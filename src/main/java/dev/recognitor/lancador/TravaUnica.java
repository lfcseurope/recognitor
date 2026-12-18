package dev.recognitor.lancador;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;

/** Uma revisão por vez em todo o host: uma trava de arquivo em dados/trava.lock. */
public final class TravaUnica implements AutoCloseable {

    private final FileChannel canal;
    private final FileLock trava;

    private TravaUnica(FileChannel canal, FileLock trava) {
        this.canal = canal;
        this.trava = trava;
    }

    /**
     * Adquire a trava.
     *
     * @param dados a pasta de dados do Recognitor
     * @param descricao o que está sendo revisado (aparece para quem tentar ao mesmo tempo)
     * @return a trava, que se solta no close
     * @throws OcupadoException se outra revisão está em andamento
     * @throws IOException se o arquivo da trava não pôde ser aberto
     */
    public static TravaUnica adquirir(Path dados, String descricao) throws OcupadoException, IOException {
        Files.createDirectories(dados);
        Path arquivo = dados.resolve("trava.lock");
        FileChannel canal = FileChannel.open(arquivo, StandardOpenOption.CREATE, StandardOpenOption.READ,
                StandardOpenOption.WRITE);
        FileLock trava;
        try {
            trava = canal.tryLock();
        } catch (OverlappingFileLockException e) {
            trava = null;
        }
        if (trava == null) {
            canal.close();
            throw new OcupadoException(Files.readString(arquivo, StandardCharsets.UTF_8).strip());
        }
        canal.truncate(0);
        canal.write(ByteBuffer.wrap((descricao + " (desde " + Instant.now() + ")\n").getBytes(StandardCharsets.UTF_8)),
                0);
        return new TravaUnica(canal, trava);
    }

    @Override
    public void close() throws IOException {
        canal.truncate(0);
        trava.release();
        canal.close();
    }
}
