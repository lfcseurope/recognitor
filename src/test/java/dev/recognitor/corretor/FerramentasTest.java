package dev.recognitor.corretor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.recognitor.comum.Executor;
import dev.recognitor.comum.ProcessoExecutor;
import dev.recognitor.nucleo.Config;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** As ferramentas do agente de correção: o Recognitor confere tudo, qualquer que seja o modelo. */
class FerramentasTest {

    static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path tmp;
    Path repo;
    Propostas propostas;
    final Executor ex = new ProcessoExecutor();

    void git(String... args) throws IOException {
        List<String> cmd = new ArrayList<>(List.of("git", "-C", repo.toString(), "-c", "user.name=t", "-c",
                "user.email=t@t", "-c", "core.hooksPath=/dev/null"));
        cmd.addAll(List.of(args));
        assertEquals(0, ex.rodar(cmd, repo, Duration.ofSeconds(30), null).codigo());
    }

    @BeforeEach
    void preparar() throws IOException {
        repo = Files.createDirectories(tmp.resolve("p"));
        git("init", "-q", "-b", "main");
        Files.writeString(repo.resolve("A.java"), "class A {\n    void f() {\n        int x = 1;\n    }\n}\n");
        Files.writeString(repo.resolve("B.java"), "class B {}\n");
        Files.writeString(repo.resolve(".env"), "SENHA=x\n");
        Files.write(repo.resolve("bin.dat"), new byte[] {(byte) 0xff, (byte) 0xfe, 0, 1});
        Files.writeString(repo.resolve("recognitor.yml"), "ignorar: [target]\n");
        Files.writeString(tmp.resolve("fora.txt"), "fora\n");
        Files.createSymbolicLink(repo.resolve("link.txt"), tmp.resolve("fora.txt"));
        git("add", "-A");
        git("commit", "-q", "-m", "um");
        propostas = new Propostas(Files.createDirectories(tmp.resolve("rel")));
    }

    Ferramentas ferramentas(Config c) {
        return new Ferramentas(repo, Set.of("A.java"), c, ex, propostas, "local", 1);
    }

    Ferramentas ferramentas() {
        return ferramentas(Config.ler(repo));
    }

    static String args(Object... chaveValor) throws IOException {
        var o = JSON.createObjectNode();
        for (int i = 0; i < chaveValor.length; i += 2) {
            o.putPOJO(String.valueOf(chaveValor[i]), chaveValor[i + 1]);
        }
        return JSON.writeValueAsString(o);
    }

    @Test
    void lerDevolveLinhasNumeradas() throws IOException {
        String r = ferramentas().executar("ler", args("arquivo", "A.java", "de", 2, "ate", 3));
        assertTrue(r.contains("2:     void f() {"), r);
        assertTrue(r.contains("3:         int x = 1;"), r);
        assertFalse(r.contains("1: class A"), r);
    }

    @Test
    void lerRecusaForaDoProjeto() throws IOException {
        Ferramentas f = ferramentas();
        for (String c : List.of("../fora.txt", tmp.resolve("fora.txt").toString(), "link.txt")) {
            String r = f.executar("ler", args("arquivo", c));
            assertTrue(r.startsWith("ERRO:"), c + " -> " + r);
            assertFalse(r.contains("fora\n"), r);
        }
    }

    @Test
    void lerRecusaEnv() throws IOException {
        String r = ferramentas().executar("ler", args("arquivo", ".env"));
        assertTrue(r.startsWith("ERRO:"), r);
        assertFalse(r.contains("SENHA"), r);
    }

    @Test
    void lerRecusaBinario() throws IOException {
        String r = ferramentas().executar("ler", args("arquivo", "bin.dat"));
        assertTrue(r.startsWith("ERRO:") && r.contains("binário"), r);
    }

    @Test
    void trocarSoNoLote() throws IOException {
        String r = ferramentas().executar("trocar", args("arquivo", "B.java", "antigo", "class B", "novo", "class C"));
        assertTrue(r.startsWith("ERRO:"), r);
        assertEquals("class B {}\n", Files.readString(repo.resolve("B.java")));
    }

    @Test
    void trocarMudaUmTrechoUnico() throws IOException {
        String r = ferramentas().executar("trocar", args("arquivo", "A.java", "antigo", "int x = 1;", "novo",
                "final int x = 1;"));
        assertFalse(r.startsWith("ERRO:"), r);
        assertTrue(Files.readString(repo.resolve("A.java")).contains("final int x = 1;"));
    }

    @Test
    void trocarRecusaRepetidoOuAusente() throws IOException {
        final String antes = Files.readString(repo.resolve("A.java"));
        Ferramentas f = ferramentas();
        String repetido = f.executar("trocar", args("arquivo", "A.java", "antigo", "    ", "novo", "\t"));
        assertTrue(repetido.startsWith("ERRO:") && repetido.contains("vezes"), repetido);
        String ausente = f.executar("trocar", args("arquivo", "A.java", "antigo", "nao existe", "novo", "x"));
        assertTrue(ausente.startsWith("ERRO:") && ausente.contains("0"), ausente);
        String vazio = f.executar("trocar", args("arquivo", "A.java", "antigo", "", "novo", "x"));
        assertTrue(vazio.startsWith("ERRO:"), vazio);
        assertEquals(antes, Files.readString(repo.resolve("A.java")));
    }

    @Test
    void trocarPreservaCrlf() throws IOException {
        Files.writeString(repo.resolve("A.java"), "class A {\r\n    int x;\r\n}\r\n");
        String r = ferramentas().executar("trocar", args("arquivo", "A.java", "antigo", "class A {\n    int x;",
                "novo", "class A {\n    private int x;"));
        assertFalse(r.startsWith("ERRO:"), r);
        assertEquals("class A {\r\n    private int x;\r\n}\r\n", Files.readString(repo.resolve("A.java")));
    }

    @Test
    void trocarRecusaSupressaoNova() throws IOException {
        String r = ferramentas().executar("trocar", args("arquivo", "A.java", "antigo", "int x = 1;", "novo",
                "int x = 1; // NOPMD"));
        assertTrue(r.startsWith("ERRO:") && r.contains("NOPMD"), r);
        assertFalse(Files.readString(repo.resolve("A.java")).contains("NOPMD"));
    }

    @Test
    void trocarAceitaSupressaoQueJaExistia() throws IOException {
        Files.writeString(repo.resolve("A.java"), "class A { int x = 1; // NOPMD\n}\n");
        String r = ferramentas().executar("trocar", args("arquivo", "A.java", "antigo", "int x = 1; // NOPMD",
                "novo", "int y = 1; // NOPMD"));
        assertFalse(r.startsWith("ERRO:"), r);
    }

    @Test
    void trocarRecusaProtegido() throws IOException {
        Ferramentas f = new Ferramentas(repo, Set.of("A.java", "recognitor.yml"), Config.ler(repo), ex,
                propostas, "local", 1);
        String r = f.executar("trocar", args("arquivo", "recognitor.yml", "antigo", "target", "novo", "x"));
        assertTrue(r.startsWith("ERRO:"), r);
    }

    @Test
    void semTestesNaoOfereceTestar() {
        List<String> nomes = new ArrayList<>();
        for (JsonNode d : ferramentas().definicoes()) {
            nomes.add(d.at("/function/name").asText());
        }
        assertEquals(List.of("ler", "trocar", "propor_arquivo", "terminar"), nomes);
    }

    @Test
    void testarRodaComandoDoDono() throws IOException {
        Files.writeString(repo.resolve("recognitor.yml"), "testes: \"git --version\"\n");
        Ferramentas f = ferramentas(Config.ler(repo));
        assertTrue(f.definicoes().toString().contains("\"testar\""));
        String r = f.executar("testar", "{}");
        assertTrue(r.contains("código 0") && r.contains("git version"), r);
    }

    @Test
    void proporArquivoGuardaSemCriar() throws IOException {
        String r = ferramentas().executar("propor_arquivo", args("caminho", "src/C.java", "conteudo",
                "class C {}\n", "motivo", "o achado pede uma classe"));
        assertFalse(r.startsWith("ERRO:"), r);
        assertFalse(Files.exists(repo.resolve("src/C.java")));
        assertEquals("src/C.java", propostas.pendentes().get(0).caminho());
    }

    @Test
    void proporArquivoRecusaExistenteForaOuSupressao() throws IOException {
        Ferramentas f = ferramentas();
        for (String[] c : List.of(new String[] {"B.java", "x"}, new String[] {"../x.java", "x"},
                new String[] {".env.local", "x"}, new String[] {"target/X.java", "x"},
                new String[] {"src/D.java", "// nosemgrep"})) {
            String r = f.executar("propor_arquivo", args("caminho", c[0], "conteudo", c[1], "motivo", "m"));
            assertTrue(r.startsWith("ERRO:"), c[0] + " -> " + r);
        }
        assertTrue(propostas.pendentes().isEmpty());
    }

    @Test
    void proporArquivoRecusaLinkParaForaGit() throws IOException {
        Path outro = Files.createDirectories(tmp.resolve("outro"));
        Files.createSymbolicLink(repo.resolve("docs"), outro);
        Ferramentas f = ferramentas();
        for (String c : List.of("docs/x.md", ".git/hooks/pre-commit")) {
            String r = f.executar("propor_arquivo", args("caminho", c, "conteudo", "x", "motivo", "m"));
            assertTrue(r.startsWith("ERRO:"), c + " -> " + r);
        }
        assertTrue(propostas.pendentes().isEmpty());
    }

    @Test
    void terminarGuardaResumo() throws IOException {
        Ferramentas f = ferramentas();
        assertFalse(f.terminou());
        f.executar("terminar", args("resumo", "corrigi 2", "nao_corrigidos", List.of("A.java:3 muda contrato")));
        assertTrue(f.terminou());
        assertTrue(f.resumo().contains("corrigi 2") && f.resumo().contains("muda contrato"), f.resumo());
    }

    @Test
    void ferramentaDesconhecidaViraErro() {
        assertTrue(ferramentas().executar("shell", "{}").startsWith("ERRO:"));
    }

    @Test
    void argumentosInvalidosViramErro() {
        assertTrue(ferramentas().executar("ler", "{nao é json").startsWith("ERRO:"));
        assertTrue(ferramentas().executar("ler", "{}").startsWith("ERRO:"));
    }

    @Test
    void supressoesNovasSoContaAsQueApareceram() {
        assertEquals(List.of("@SuppressWarnings"), Supressoes.novas("int x; // NOPMD",
                "@SuppressWarnings(\"x\") int x; // NOPMD"));
        assertTrue(Supressoes.contem("# noqa"));
        assertFalse(Supressoes.contem("int x;"));
    }

    void rastrear(String arquivo, byte[] conteudo) throws IOException {
        Files.write(repo.resolve(arquivo), conteudo);
        git("add", "--", arquivo);
        git("commit", "-q", "-m", arquivo);
    }

    @Test
    void lerRecusaLinkRastreadoParaEnv() throws IOException {
        Files.createSymbolicLink(repo.resolve("config.txt"), repo.resolve(".env"));
        git("add", "--", "config.txt");
        git("commit", "-q", "-m", "link");
        String r = ferramentas().executar("ler", args("arquivo", "config.txt"));
        assertTrue(r.startsWith("ERRO:"), r);
        assertFalse(r.contains("SENHA"), r);
    }

    @Test
    void lerRecusaArquivosDeChave() throws IOException {
        for (String nome : List.of("servidor.pem", "servidor.key", "id_rsa", "id_ed25519.pub", "credentials.json",
                "loja.p12", "app.jks")) {
            rastrear(nome, "SEGREDO\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String r = ferramentas().executar("ler", args("arquivo", nome));
            assertTrue(r.startsWith("ERRO:"), nome + ": " + r);
            assertFalse(r.contains("SEGREDO"), nome + ": " + r);
        }
    }

    @Test
    void lerRecusaExtensaoBinariaMesmoQueSejaUtf8() throws IOException {
        rastrear("fixture.bin", new byte[] {'a', 'b', 'c', '\n'});
        rastrear("Logo.PNG", new byte[] {'x', '\n'});
        for (String nome : List.of("fixture.bin", "Logo.PNG")) {
            String r = ferramentas().executar("ler", args("arquivo", nome));
            assertTrue(r.startsWith("ERRO:") && r.contains("binário"), nome + ": " + r);
        }
    }

    @Test
    void lerRecusaByteNuloDisfarcado() throws IOException {
        rastrear("dados.txt", new byte[] {'a', 0, 'b', 0, '\n'});
        String r = ferramentas().executar("ler", args("arquivo", "dados.txt"));
        assertTrue(r.startsWith("ERRO:") && r.contains("binário"), r);
    }

    @Test
    void trocarUsaFinalDeLinhaDoArquivo() throws IOException {
        Files.writeString(repo.resolve("A.java"), "class A {\r\n    int x;\r\n}\r\n");
        String r = ferramentas().executar("trocar", args("arquivo", "A.java", "antigo", "class A {\r\n    int x;",
                "novo", "class A {\n    private int x;\n    int y;"));
        assertFalse(r.startsWith("ERRO:"), r);
        assertEquals("class A {\r\n    private int x;\r\n    int y;\r\n}\r\n",
                Files.readString(repo.resolve("A.java")));
        Files.writeString(repo.resolve("A.java"), "class A {\n    int x;\n}\n");
        r = ferramentas().executar("trocar", args("arquivo", "A.java", "antigo", "int x;", "novo",
                "int x;\r\n    int y;"));
        assertFalse(r.startsWith("ERRO:"), r);
        assertEquals("class A {\n    int x;\n    int y;\n}\n", Files.readString(repo.resolve("A.java")));
    }

    @Test
    void supressaoComNomeCompletoConta() {
        assertEquals(List.of("@SuppressWarnings"), Supressoes.novas("int x;",
                "@java.lang.SuppressWarnings(\"x\") int x;"));
        assertEquals(List.of("@SuppressFBWarnings"), Supressoes.novas("int x;",
                "@edu.umd.cs.findbugs.annotations.SuppressFBWarnings int x;"));
        assertTrue(Supressoes.contem("@ java.lang.SuppressWarnings(\"all\")"));
        assertFalse(Supressoes.contem("// fala de SuppressWarnings sem a anotação"));
    }
}
