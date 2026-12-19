package dev.recognitor.lancador;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.recognitor.comum.Executor;
import dev.recognitor.comum.ProcessoExecutor;
import dev.recognitor.nucleo.Config;
import dev.recognitor.nucleo.LinhaDeBase;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** O recognitor iniciar: primeira revisão, linha de base, recognitor.yml e trava, sempre com confirmação. */
class IniciarTest {

    static final String PROPOSTA = "{\"versao\":1,\"impressoes\":[{\"impressao\":\"aa\",\"utilitario\":\"pmd\","
            + "\"regra\":\"r\",\"arquivo\":\"A.java\"},{\"impressao\":\"bb\",\"utilitario\":\"checkstyle\","
            + "\"regra\":\"s\",\"arquivo\":\"B.java\"}]}";

    @TempDir
    Path tmp;

    Path repo;
    final ByteArrayOutputStream saida = new ByteArrayOutputStream();
    final List<String> perguntas = new ArrayList<>();
    final List<Path> travas = new ArrayList<>();
    int revisoes;
    int codigoRevisao = 1;
    String proposta = PROPOSTA;
    String novos = "[{\"categoria\":\"segredo\",\"severidade\":\"alta\"},"
            + "{\"categoria\":\"dependencia\",\"severidade\":\"critica\"},{\"categoria\":\"ma-pratica\"}]";

    Path dados() {
        return tmp.resolve("dados");
    }

    @BeforeEach
    void criarRepo() throws IOException {
        repo = Files.createDirectories(tmp.resolve("p/novo"));
        Executor.Resultado r = new ProcessoExecutor().rodar(List.of("git", "init", "-q", "-b", "main"), repo,
                Duration.ofSeconds(30), null);
        assertEquals(0, r.codigo(), r.stderrFim());
    }

    /** Revisor falso: grava um relatório com a proposta e registra no histórico, como o Lancador. */
    int revisar(Path p) throws IOException {
        revisoes++;
        String nome = Lancador.nomeDoProjeto(p);
        Path pasta = Files.createDirectories(dados().resolve(nome).resolve("rev" + revisoes));
        Files.writeString(pasta.resolve("relatorio.json"), "{\"novos\":" + novos + "}");
        Files.writeString(pasta.resolve("relatorio.md"), "# relatório");
        Files.writeString(pasta.resolve("linha-de-base-proposta.json"), proposta);
        new Historico(dados(), nome).registrar("revisao", "iniciar", new ObjectMapper().createObjectNode()
                .put("relatorio", pasta.resolve("relatorio.md").toString()).put("codigo", codigoRevisao));
        return codigoRevisao;
    }

    int iniciar(boolean resposta, boolean sim, boolean trava) {
        Iniciar i = new Iniciar(new ProcessoExecutor(), dados(), this::revisar, texto -> {
            perguntas.add(texto);
            return resposta;
        }, travas::add, new PrintStream(saida, true, StandardCharsets.UTF_8));
        return i.executar(repo, sim, trava);
    }

    String mensagens() {
        return saida.toString(StandardCharsets.UTF_8);
    }

    @Test
    void semConfirmacaoNadaEhGravado() {
        assertEquals(0, iniciar(false, false, false));
        assertEquals(1, revisoes);
        assertFalse(Files.exists(repo.resolve(LinhaDeBase.CAMINHO)));
        assertFalse(Files.exists(repo.resolve(Config.ARQUIVO)));
        assertTrue(travas.isEmpty());
        assertEquals(3, perguntas.size(), perguntas.toString());
    }

    @Test
    void confirmadoGravaLinhaDeBaseIgualProposta() throws IOException {
        assertEquals(0, iniciar(true, false, false));
        assertEquals(PROPOSTA, Files.readString(repo.resolve(LinhaDeBase.CAMINHO)));
        assertTrue(Files.isRegularFile(repo.resolve(Config.ARQUIVO)));
        assertEquals(List.of(repo.toRealPath()), travas.stream().map(IniciarTest::real).toList());
    }

    @Test
    void resumoMostraQueContinuaReprovando() {
        iniciar(false, false, false);
        String m = mensagens();
        assertTrue(m.contains("2 achados"), m);
        assertTrue(m.contains("pmd: 1") && m.contains("checkstyle: 1"), m);
        assertTrue(m.contains("1 segredo") && m.contains("1 dependência crítica"), m);
    }

    @Test
    void opcaoSimNaoInstalaTravaSemPedir() {
        assertEquals(0, iniciar(false, true, false));
        assertTrue(Files.exists(repo.resolve(LinhaDeBase.CAMINHO)));
        assertTrue(Files.exists(repo.resolve(Config.ARQUIVO)));
        assertTrue(travas.isEmpty());
        assertTrue(perguntas.isEmpty(), perguntas.toString());
    }

    @Test
    void opcaoTravaInstalaSemPerguntar() {
        iniciar(false, true, true);
        assertEquals(1, travas.size());
        assertTrue(perguntas.isEmpty(), perguntas.toString());
    }

    @Test
    void modeloDoYmlEhConfiguracaoValida() {
        iniciar(false, true, false);
        Config.ler(repo);
    }

    @Test
    void ymlExistenteNaoEhSobrescrito() throws IOException {
        Files.writeString(repo.resolve(Config.ARQUIVO), "falsos_positivos: []\n");
        iniciar(true, false, false);
        assertEquals("falsos_positivos: []\n", Files.readString(repo.resolve(Config.ARQUIVO)));
    }

    @Test
    void revisaoIncompletaNaoGravaLinhaDeBase() {
        codigoRevisao = 2;
        assertEquals(2, iniciar(true, true, false));
        assertFalse(Files.exists(repo.resolve(LinhaDeBase.CAMINHO)));
        assertTrue(mensagens().contains("incompleta"), mensagens());
    }

    @Test
    void erroNaRevisaoNaoGravaNada() {
        codigoRevisao = 3;
        assertEquals(3, iniciar(true, true, false));
        assertFalse(Files.exists(repo.resolve(LinhaDeBase.CAMINHO)));
        assertFalse(Files.exists(repo.resolve(Config.ARQUIVO)));
    }

    @Test
    void propostaVaziaNaoCriaLinhaDeBase() {
        proposta = "{\"versao\":1,\"impressoes\":[]}";
        novos = "[]";
        codigoRevisao = 0;
        assertEquals(0, iniciar(true, true, false));
        assertFalse(Files.exists(repo.resolve(LinhaDeBase.CAMINHO)));
        assertTrue(mensagens().contains("nada a aceitar"), mensagens());
    }

    @Test
    void linhaDeBaseExistenteNaoRevisaDeNovo() throws IOException {
        Files.createDirectories(repo.resolve(".recognitor"));
        Files.writeString(repo.resolve(LinhaDeBase.CAMINHO), "{\"impressoes\":[]}");
        assertEquals(0, iniciar(true, true, false));
        assertEquals(0, revisoes);
        assertEquals("{\"impressoes\":[]}", Files.readString(repo.resolve(LinhaDeBase.CAMINHO)));
    }

    @Test
    void foraDaRaizDoRepositorioEhErro() throws IOException {
        repo = Files.createDirectories(repo.resolve("sub"));
        assertEquals(3, iniciar(true, true, false));
        assertEquals(0, revisoes);
    }

    static Path real(Path p) {
        try {
            return p.toRealPath();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
