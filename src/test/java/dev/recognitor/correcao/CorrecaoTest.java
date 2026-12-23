package dev.recognitor.correcao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.recognitor.comum.Executor;
import dev.recognitor.comum.ProcessoExecutor;
import dev.recognitor.corretor.Modelo;
import dev.recognitor.corretor.Proposta;
import dev.recognitor.corretor.Propostas;
import dev.recognitor.lancador.Historico;
import dev.recognitor.lancador.Lancador;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A correção por agente: o desenvolvedor escolhe quem corrige, e as travas valem para todos. */
class CorrecaoTest {

    static final ObjectMapper JSON = new ObjectMapper();
    static final IaLocal IA = new IaLocal("http://127.0.0.1:9/v1", "modelo-local");

    @TempDir
    Path tmp;
    Path repo;
    Path relatorio;
    final Executor real = new ProcessoExecutor();

    /** Executor falso: o "agente" é uma ação Java sobre o repositório; git e o resto são de verdade. */
    final class AgenteFalso implements Executor {
        final List<List<String>> chamados = new ArrayList<>();
        final List<List<String>> maven = new ArrayList<>();
        Consumer<Path> acao = p -> { };
        Consumer<Path> acaoMaven = p -> { };
        int codigo;
        int codigoMaven;

        @Override
        public Resultado rodar(List<String> comando, Path dir, Duration prazo, Path stdout) throws IOException {
            if ("mvn".equals(comando.get(0))) {
                maven.add(comando);
                acaoMaven.accept(dir);
                return new Resultado(codigoMaven, false, "");
            }
            if (List.of("claude", "codex", "agy").contains(comando.get(0))) {
                chamados.add(comando);
                acao.accept(dir);
                return new Resultado(codigo, false, "");
            }
            return real.rodar(comando, dir, prazo, stdout);
        }
    }

    void git(String... args) throws IOException {
        List<String> cmd = new ArrayList<>(List.of("git", "-c", "user.name=t", "-c", "user.email=t@t",
                "-c", "core.hooksPath=/dev/null"));
        cmd.addAll(List.of(args));
        assertEquals(0, real.rodar(cmd, repo, Duration.ofSeconds(30), null).codigo());
    }

    @BeforeEach
    void preparar() throws IOException {
        repo = Files.createDirectories(tmp.resolve("p"));
        git("init", "-q", "-b", "main");
        Files.writeString(repo.resolve("A.java"), "class A { void f() { try { } catch (Exception e) { } } }\n");
        Files.writeString(repo.resolve("recognitor.yml"), "ignorar: [target]\n");
        git("add", "-A");
        git("commit", "-q", "-m", "um");
        relatorio = Files.createDirectories(tmp.resolve("rel"));
        Files.writeString(relatorio.resolve("relatorio.json"), "{\"veredito\":\"REPROVADO\","
                + "\"motivos\":[\"má prática em A.java:1 (pmd Error Prone/EmptyCatchBlock): refatorar\"],"
                + "\"novos\":[{\"utilitario\":\"pmd\",\"regra\":\"Error Prone/EmptyCatchBlock\","
                + "\"severidade\":\"baixa\",\"categoria\":\"ma_pratica\",\"arquivo\":\"A.java\",\"linha\":1,"
                + "\"mensagem\":\"Avoid empty catch blocks\"}]}\n");
    }

    Correcao correcao(Executor ex) {
        return new Correcao(ex, tmp.resolve("dados"), IA);
    }

    JsonNode ultimaCorrecao() {
        return new Historico(tmp.resolve("dados"), Lancador.nomeDoProjeto(repo)).ultimo("correcao").orElseThrow();
    }

    static void escrever(Path p, String s) {
        try {
            Files.writeString(p, s);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void tarefaTrazMotivosRegras() throws IOException {
        String t = Correcao.tarefa(JSON.readTree(relatorio.resolve("relatorio.json").toFile()));
        assertTrue(t.contains("A.java:1 — Error Prone/EmptyCatchBlock — Avoid empty catch blocks"), t);
        assertTrue(t.contains("não faça commit") && t.contains("recognitor.yml") && t.contains("nosemgrep"), t);
    }

    void relatorio(String json) throws IOException {
        Files.writeString(relatorio.resolve("relatorio.json"), json);
    }

    static final String AVISO = "{\"utilitario\":\"semgrep\",\"regra\":\"mutable-action-tag\","
            + "\"severidade\":\"media\",\"categoria\":\"seguranca\",\"arquivo\":\"ci.yml\",\"linha\":16,"
            + "\"mensagem\":\"Pin the reference\"}";

    @Test
    void tarefaTrazOsAvisosDeUmProjetoAprovado() throws IOException {
        relatorio("{\"veredito\":\"APROVADO\",\"motivos\":[],\"novos\":[" + AVISO + "]}");
        String t = Correcao.tarefa(JSON.readTree(relatorio.resolve("relatorio.json").toFile()));
        assertTrue(t.contains("ci.yml:16 — mutable-action-tag — Pin the reference"), t);
        assertTrue(t.contains("aprovou"), t);
        assertFalse(t.contains("reprovou"), t);
    }

    @Test
    void tarefaPoeQuemReprovaAntesDosAvisos() throws IOException {
        relatorio("{\"veredito\":\"REPROVADO\",\"motivos\":[\"m\"],\"novos\":[" + AVISO + ","
                + "{\"utilitario\":\"pmd\",\"regra\":\"EmptyCatchBlock\",\"severidade\":\"baixa\","
                + "\"categoria\":\"ma_pratica\",\"arquivo\":\"A.java\",\"linha\":1,\"mensagem\":\"x\"}]}");
        String t = Correcao.tarefa(JSON.readTree(relatorio.resolve("relatorio.json").toFile()));
        int reprova = t.indexOf("A.java:1");
        int aviso = t.indexOf("ci.yml:16");
        assertTrue(reprova > 0 && aviso > reprova, "o que reprova vem antes dos avisos:\n" + t);
    }

    @Test
    void tarefaNaoMandaCorrigirExcecaoAceitaPeloDono() throws IOException {
        relatorio("{\"veredito\":\"APROVADO\",\"motivos\":[],\"novos\":["
                + AVISO.replace("}", ",\"excecao_aceita\":true}") + "]}");
        String t = Correcao.tarefa(JSON.readTree(relatorio.resolve("relatorio.json").toFile()));
        assertFalse(t.contains("ci.yml"), t);
    }

    @Test
    void tarefaNaoMandaCorrigirFalsoPositivoAceito() throws IOException {
        relatorio("{\"veredito\":\"APROVADO\",\"motivos\":[],\"novos\":["
                + AVISO.replace("}", ",\"falso_positivo_aceito\":true}") + "]}");
        String t = Correcao.tarefa(JSON.readTree(relatorio.resolve("relatorio.json").toFile()));
        assertFalse(t.contains("ci.yml"), t);
    }

    @Test
    void comAntigosIgnoraOsAceitosPeloDono() throws IOException {
        String falso = achado("A.java", 1).replace("}", ",\"falso_positivo_aceito\":true}");
        String excecao = achado("B.java", 2).replace("}", ",\"excecao_aceita\":true}");
        JsonNode rel = JSON.readTree("{\"novos\":[" + falso + "],\"antigos\":[" + excecao + ","
                + achado("C.java", 3) + "]}");
        List<JsonNode> achados = Correcao.achadosComAntigos(rel);
        assertEquals(1, achados.size(), achados.toString());
        assertEquals("C.java", achados.get(0).path("arquivo").asText());
    }

    @Test
    void semNadaParaCorrigirNinguemEhChamado() throws IOException {
        relatorio("{\"veredito\":\"APROVADO\",\"motivos\":[],\"novos\":[]}");
        AgenteFalso f = new AgenteFalso();
        assertEquals(Correcao.NADA_A_CORRIGIR, correcao(f).executar(repo, Agente.CLAUDE, relatorio, "cli", mesmo()));
        assertTrue(f.chamados.isEmpty());
        assertEquals("nada_a_corrigir", ultimaCorrecao().path("resultado").asText());
    }

    @Test
    void agenteQueNaoMudaNadaNaoContaComoCorrigido() throws IOException {
        AgenteFalso f = new AgenteFalso();
        assertEquals(3, correcao(f).executar(repo, Agente.CLAUDE, relatorio, "cli", mesmo()));
        JsonNode c = ultimaCorrecao();
        assertEquals("sem_mudancas", c.path("resultado").asText());
        assertTrue(c.path("motivo").asText().contains("não mudou nada"), c.toString());
    }

    @Test
    void agenteQueFazCommitEhRecusado() throws IOException {
        AgenteFalso f = new AgenteFalso();
        f.acao = dir -> {
            escrever(dir.resolve("A.java"), "class A { }\n");
            try {
                git("commit", "-q", "-am", "commit do agente");
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        };
        assertEquals(1, correcao(f).executar(repo, Agente.CLAUDE, relatorio, "painel", mesmo()));
        assertEquals("recusada", ultimaCorrecao().path("resultado").asText());
        assertTrue(ultimaCorrecao().path("motivo").asText().contains("commit"));
    }

    @Test
    void agenteQueMexeNoRecognitorYmlEhRecusado() throws IOException {
        AgenteFalso f = new AgenteFalso();
        f.acao = dir -> escrever(dir.resolve("recognitor.yml"), "pmd: { modo: so_relatorio }\n");
        assertEquals(1, correcao(f).executar(repo, Agente.CODEX, relatorio, "painel", mesmo()));
        assertTrue(ultimaCorrecao().path("motivo").asText().contains("recognitor.yml"));
    }

    @Test
    void correcaoBoaFicaRegistradaPreparada() throws IOException {
        AgenteFalso f = new AgenteFalso();
        f.acao = dir -> {
            escrever(dir.resolve("A.java"), "class A { }\n");
            escrever(dir.resolve("B.java"), "class B { }\n");
        };
        assertEquals(0, correcao(f).executar(repo, Agente.AGY, relatorio, "painel", mesmo()));
        JsonNode c = ultimaCorrecao();
        assertEquals("ok", c.path("resultado").asText());
        assertEquals("agy", c.path("agente").asText());
        Path saida = Files.createTempFile(tmp, "st", ".txt");
        real.rodar(List.of("git", "status", "--porcelain"), repo, Duration.ofSeconds(10), saida);
        String st = Files.readString(saida);
        assertTrue(st.contains("M  A.java"), st);
        assertFalse(st.contains("B.java"), "arquivo novo não entra calado: vira proposta\n" + st);
        assertEquals("B.java", Correcao.propostas(tmp.resolve("dados"), repo).pendentes().get(0).caminho());
        assertEquals(1, c.path("propostas").asInt());
    }

    /** Um modelo roteirizado: cada par (ferramenta, argumentos) é uma resposta. */
    static Modelo roteiro(String... pares) {
        Deque<Modelo.Resposta> r = new ArrayDeque<>();
        for (int i = 0; i < pares.length; i += 2) {
            ObjectNode m = JSON.createObjectNode().put("role", "assistant");
            m.putArray("tool_calls").addObject().put("id", "c" + i).put("type", "function").putObject("function")
                    .put("name", pares[i]).put("arguments", pares[i + 1]);
            r.add(new Modelo.Resposta(m, List.of(new Modelo.Chamada("c" + i, pares[i], pares[i + 1])), 1000, 50));
        }
        return (mensagens, ferramentas) -> r.poll();
    }

    @Test
    void agenteProprioCorrigeComModeloFalso() throws IOException {
        Modelo m = roteiro("trocar", "{\"arquivo\":\"A.java\",\"antigo\":\"catch (Exception e) { }\","
                + "\"novo\":\"catch (Exception e) { throw new IllegalStateException(e); }\"}",
                "propor_arquivo", "{\"caminho\":\"Novo.java\",\"conteudo\":\"class Novo {}\\n\",\"motivo\":\"m\"}",
                "terminar", "{\"resumo\":\"corrigi o catch\"}");
        AgenteFalso f = new AgenteFalso();
        Correcao c = new Correcao(f, tmp.resolve("dados"), IA, a -> m);
        assertEquals(0, c.executar(repo, Agente.LOCAL, relatorio, "cli", mesmo()));
        assertTrue(f.chamados.isEmpty(), "nenhum CLI é chamado");
        assertTrue(Files.readString(repo.resolve("A.java")).contains("IllegalStateException"));
        JsonNode h = ultimaCorrecao();
        assertEquals("ok", h.path("resultado").asText());
        assertEquals(3000, h.path("tokens_entrada").asLong());
        assertEquals(3, h.path("passos").asInt());
        assertEquals(1, h.path("propostas").asInt(), "a proposta do agente próprio conta");
        assertTrue(h.path("resumo").asText().contains("corrigi o catch"), h.toString());
    }

    @Test
    void cliForaDoLoteVolta() throws IOException {
        Files.writeString(repo.resolve("C.java"), "class C {}\n");
        git("add", "C.java");
        git("commit", "-q", "-m", "c");
        AgenteFalso f = new AgenteFalso();
        f.acao = dir -> {
            escrever(dir.resolve("A.java"), "class A { }\n");
            escrever(dir.resolve("C.java"), "class C { int mexido; }\n");
        };
        assertEquals(0, correcao(f).executar(repo, Agente.CODEX, relatorio, "cli", mesmo()));
        assertEquals("class C {}\n", Files.readString(repo.resolve("C.java")));
        assertEquals("class A { }\n", Files.readString(repo.resolve("A.java")));
        assertEquals("C.java", ultimaCorrecao().path("fora_do_lote").get(0).asText());
    }

    @Test
    void nomeComAcentoForaDoLoteVolta() throws IOException {
        Files.writeString(repo.resolve("Ação.java"), "class Acao {}\n");
        git("add", "Ação.java");
        git("commit", "-q", "-m", "acao");
        AgenteFalso f = new AgenteFalso();
        f.acao = dir -> {
            escrever(dir.resolve("A.java"), "class A { }\n");
            escrever(dir.resolve("Ação.java"), "class Acao { int mexido; }\n");
            escrever(dir.resolve("Novíssimo.java"), "class N {}\n");
        };
        assertEquals(0, correcao(f).executar(repo, Agente.CODEX, relatorio, "cli", mesmo()));
        assertEquals("class Acao {}\n", Files.readString(repo.resolve("Ação.java")));
        assertFalse(Files.exists(repo.resolve("Novíssimo.java")));
        assertEquals("class N {}\n", Correcao.propostas(tmp.resolve("dados"), repo).pendentes().get(0).conteudo());
    }

    @Test
    void supressaoNovaDesfazLote() throws IOException {
        String antes = Files.readString(repo.resolve("A.java"));
        AgenteFalso f = new AgenteFalso();
        f.acao = dir -> escrever(dir.resolve("A.java"), "class A { void f() { } } // NOPMD\n");
        assertEquals(1, correcao(f).executar(repo, Agente.CLAUDE, relatorio, "cli", mesmo()));
        assertEquals(antes, Files.readString(repo.resolve("A.java")));
        JsonNode h = ultimaCorrecao();
        assertEquals("recusada", h.path("resultado").asText());
        assertTrue(h.path("motivo").asText().contains("NOPMD"), h.toString());
    }

    @Test
    void arquivoCriadoPorCliViraProposta() throws IOException {
        AgenteFalso f = new AgenteFalso();
        f.acao = dir -> {
            escrever(dir.resolve("A.java"), "class A { }\n");
            escrever(dir.resolve("Novo.java"), "class Novo {}\n");
        };
        assertEquals(0, correcao(f).executar(repo, Agente.CODEX, relatorio, "cli", mesmo()));
        assertFalse(Files.exists(repo.resolve("Novo.java")));
        Proposta p = Correcao.propostas(tmp.resolve("dados"), repo).pendentes().get(0);
        assertEquals("Novo.java", p.caminho());
        assertEquals("class Novo {}\n", p.conteudo());
        assertEquals("codex", p.agente());
    }

    @Test
    void separaAgentesPropriosDosCli() {
        for (Agente a : List.of(Agente.LOCAL, Agente.OPENAI, Agente.GEMINI, Agente.ANTHROPIC)) {
            assertTrue(a.proprio(), a.toString());
        }
        for (Agente a : List.of(Agente.CLAUDE, Agente.CODEX, Agente.AGY)) {
            assertFalse(a.proprio(), a.toString());
        }
    }

    @Test
    void agenteQueFalhaDaErro() throws IOException {
        AgenteFalso f = new AgenteFalso();
        f.codigo = 1;
        assertEquals(3, correcao(f).executar(repo, Agente.CLAUDE, relatorio, "cli", mesmo()));
        assertEquals("falhou", ultimaCorrecao().path("resultado").asText());
    }

    @Test
    void claudeNuncaPulaPermissoes() {
        assertFalse(Agente.CLAUDE.comando("t").contains("--dangerously-skip-permissions"));
    }

    @Test
    void codexCorrigeSoComAsFerramentasDeEditar() {
        for (Agente a : List.of(Agente.CODEX)) {
            List<String> c = a.comando("tarefa");
            for (String desligado : List.of("features.apps=false", "features.plugins=false",
                    "features.multi_agent=false", "features.goals=false", "features.image_generation=false",
                    "features.browser_use=false", "features.in_app_browser=false", "web_search=\"disabled\"")) {
                assertTrue(c.contains(desligado), a + " sem " + desligado + ": " + c);
            }
        }
    }

    @Test
    void claudeCorrigeSemConectoresComAsFerramentasDeEditar() {
        List<String> c = Agente.CLAUDE.comando("tarefa");
        assertTrue(c.contains("--strict-mcp-config"), c.toString());
        assertEquals("Read,Edit,Write,Bash,Glob,Grep", c.get(c.indexOf("--tools") + 1));
        assertTrue(c.contains("--disable-slash-commands"), c.toString());
        assertEquals("tarefa", c.get(c.size() - 1));
    }

    // ---- com os antigos ----

    final List<String> saida = new ArrayList<>();
    final List<Path> revisoes = new ArrayList<>();
    int contadorDeMudancas;

    static String achado(String arquivo, int linha) {
        return "{\"utilitario\":\"checkstyle\",\"regra\":\"NeedBraces\",\"severidade\":\"baixa\","
                + "\"categoria\":\"estilo\",\"arquivo\":\"" + arquivo + "\",\"linha\":" + linha
                + ",\"mensagem\":\"falta chave\"}";
    }

    static String lista(String arquivo, int quantos) {
        List<String> l = new ArrayList<>();
        for (int i = 1; i <= quantos; i++) {
            l.add(achado(arquivo, i));
        }
        return String.join(",", l);
    }

    /** O revisor falso: cada revisão gera uma pasta com o relatório dado. */
    Correcao.Revisor revisor(String relatorioNovo) {
        return p -> {
            Path pasta = Files.createDirectories(tmp.resolve("rev" + revisoes.size()));
            Files.writeString(pasta.resolve("relatorio.json"), relatorioNovo);
            revisoes.add(pasta);
            return pasta;
        };
    }

    /** O revisor falso que devolve o mesmo relatório de antes: a revisão não piorou. */
    Correcao.Revisor mesmo() {
        return p -> {
            Path pasta = Files.createDirectories(tmp.resolve("rev" + revisoes.size()));
            Files.copy(relatorio.resolve("relatorio.json"), pasta.resolve("relatorio.json"));
            revisoes.add(pasta);
            return pasta;
        };
    }

    static final String PIOR_EM = "{\"veredito\":\"REPROVADO\",\"motivos\":[\"x\"],\"novos\":[{\"utilitario\":"
            + "\"semgrep\",\"regra\":\"sql\",\"severidade\":\"alta\",\"categoria\":\"seguranca\",\"arquivo\":"
            + "\"ARQ\",\"linha\":1,\"mensagem\":\"SQL concatenado\"}],\"antigos\":[]}";

    @Test
    void revisaoPiorDesfazLote() throws IOException {
        String antes = Files.readString(repo.resolve("A.java"));
        AgenteFalso f = new AgenteFalso();
        f.acao = dir -> escrever(dir.resolve("A.java"), "class A { String q(String x) { return \"s\" + x; } }\n");
        assertEquals(3, correcao(f).executar(repo, Agente.CODEX, relatorio, "cli",
                revisor(PIOR_EM.replace("ARQ", "A.java"))));
        assertEquals(antes, Files.readString(repo.resolve("A.java")));
        JsonNode h = ultimaCorrecao();
        assertEquals("desfeito", h.path("resultado").asText());
        assertTrue(h.path("motivo").asText().contains("A.java") && h.path("motivo").asText().contains("sql"),
                h.toString());
    }

    static final String MA = "{\"utilitario\":\"pmd\",\"regra\":\"Error Prone/EmptyCatchBlock\",\"severidade\":"
            + "\"baixa\",\"categoria\":\"ma_pratica\",\"arquivo\":\"A.java\",\"linha\":LINHA,\"mensagem\":\"m\"}";

    static String comExecucoes(String estadoSpotbugs, String achados) {
        return "{\"veredito\":\"REPROVADO\",\"motivos\":[\"x\"],\"execucoes\":[{\"utilitario\":\"spotbugs\","
                + "\"estado\":\"" + estadoSpotbugs + "\"}],\"novos\":[" + achados + "],\"antigos\":[]}";
    }

    @Test
    void utilitarioQueDeixouDeRodarDesfaz() throws IOException {
        relatorio(comExecucoes("RODOU", MA.replace("LINHA", "1")));
        String antes = Files.readString(repo.resolve("A.java"));
        AgenteFalso f = new AgenteFalso();
        f.acao = dir -> escrever(dir.resolve("A.java"), "class A { quebrou\n");
        assertEquals(3, correcao(f).executar(repo, Agente.CODEX, relatorio, "cli",
                revisor(comExecucoes("FALHOU", ""))));
        assertEquals(antes, Files.readString(repo.resolve("A.java")));
        assertTrue(ultimaCorrecao().path("motivo").asText().contains("spotbugs"), ultimaCorrecao().toString());
    }

    @Test
    void maisOcorrenciasDaMesmaRegraDesfaz() throws IOException {
        relatorio(comExecucoes("RODOU", MA.replace("LINHA", "1")));
        String antes = Files.readString(repo.resolve("A.java"));
        AgenteFalso f = new AgenteFalso();
        f.acao = dir -> escrever(dir.resolve("A.java"), "class A { int x; }\n");
        assertEquals(3, correcao(f).executar(repo, Agente.CODEX, relatorio, "cli",
                revisor(comExecucoes("RODOU", MA.replace("LINHA", "1") + "," + MA.replace("LINHA", "2")))));
        assertEquals(antes, Files.readString(repo.resolve("A.java")));
        assertEquals("desfeito", ultimaCorrecao().path("resultado").asText());
    }

    @Test
    void revisorQueFalhaDesfaz() throws IOException {
        String antes = Files.readString(repo.resolve("A.java"));
        AgenteFalso f = new AgenteFalso();
        f.acao = dir -> escrever(dir.resolve("A.java"), "class A { }\n");
        assertEquals(3, correcao(f).executar(repo, Agente.CODEX, relatorio, "cli", p -> {
            throw new IOException("docker caiu");
        }));
        assertEquals(antes, Files.readString(repo.resolve("A.java")));
        JsonNode h = ultimaCorrecao();
        assertEquals("falhou", h.path("resultado").asText());
        assertTrue(h.path("motivo").asText().contains("docker caiu"), h.toString());
    }

    @Test
    void cliQueFalhaPassaPelaRevisao() throws IOException {
        final String antes = Files.readString(repo.resolve("A.java"));
        AgenteFalso f = new AgenteFalso();
        f.codigo = 1;
        f.acao = dir -> escrever(dir.resolve("A.java"), "class A { String q(String x) { return \"s\" + x; } }\n");
        assertEquals(3, correcao(f).executar(repo, Agente.CODEX, relatorio, "cli",
                revisor(PIOR_EM.replace("ARQ", "A.java"))));
        assertEquals(antes, Files.readString(repo.resolve("A.java")));
        assertEquals("desfeito", ultimaCorrecao().path("resultado").asText());
    }

    @Test
    void reprovadoSoPorMotivoCorrigeArquivoDoMotivo() throws IOException {
        Files.writeString(repo.resolve("pom.xml"), "<project>1.0</project>\n");
        git("add", "pom.xml");
        git("commit", "-q", "-m", "pom");
        relatorio("{\"veredito\":\"REPROVADO\",\"motivos\":[\"dependência crítica\"],\"novos\":[],\"antigos\":["
                + "{\"utilitario\":\"trivy\",\"regra\":\"CVE-1\",\"severidade\":\"critica\",\"categoria\":"
                + "\"dependencia\",\"arquivo\":\"pom.xml\",\"linha\":1,\"mensagem\":\"suba\"}]}");
        AgenteFalso f = new AgenteFalso();
        f.acao = dir -> escrever(dir.resolve("pom.xml"), "<project>2.0</project>\n");
        assertEquals(0, correcao(f).executar(repo, Agente.CODEX, relatorio, "cli", mesmo()));
        assertEquals("<project>2.0</project>\n", Files.readString(repo.resolve("pom.xml")));
    }

    @Test
    void propostaAprovadaDuranteLoteFica() throws IOException {
        Propostas ps = Correcao.propostas(tmp.resolve("dados"), repo);
        int n = ps.salvar("Novo.java", "class Novo {}\n", "m", "local", 1);
        AgenteFalso f = new AgenteFalso();
        f.acao = dir -> {
            escrever(dir.resolve("A.java"), "class A { }\n");
            try {
                ps.aprovar(n, repo, real);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        };
        assertEquals(0, correcao(f).executar(repo, Agente.CODEX, relatorio, "cli", mesmo()));
        assertEquals("class Novo {}\n", Files.readString(repo.resolve("Novo.java")));
        assertFalse(ultimaCorrecao().has("fora_do_lote"), ultimaCorrecao().toString());
    }

    @Test
    void revisaoIgualMantem() throws IOException {
        AgenteFalso f = new AgenteFalso();
        f.acao = dir -> escrever(dir.resolve("A.java"), "class A { }\n");
        assertEquals(0, correcao(f).executar(repo, Agente.CODEX, relatorio, "cli", mesmo()));
        assertEquals("class A { }\n", Files.readString(repo.resolve("A.java")));
        assertEquals(1, revisoes.size());
    }

    @Test
    void achadoNovoForaDoLoteNaoDesfaz() throws IOException {
        AgenteFalso f = new AgenteFalso();
        f.acao = dir -> escrever(dir.resolve("A.java"), "class A { }\n");
        assertEquals(0, correcao(f).executar(repo, Agente.CODEX, relatorio, "cli",
                revisor(PIOR_EM.replace("ARQ", "Z.java"))));
        assertEquals("class A { }\n", Files.readString(repo.resolve("A.java")));
    }

    /** Um agente que muda o A.java de um jeito diferente a cada chamada. */
    Consumer<Path> mudaA() {
        return dir -> {
            contadorDeMudancas++;
            escrever(dir.resolve("A.java"), "class A { int v" + contadorDeMudancas + "; }\n");
        };
    }

    int comAntigos(AgenteFalso f, String relatorioNovo) throws IOException {
        return correcao(f).executarComAntigos(repo, Agente.CLAUDE, relatorio, "cli", revisor(relatorioNovo),
                new PassadaMecanica(f), saida::add);
    }

    static final String APROVADO = "{\"veredito\":\"APROVADO\",\"motivos\":[],\"novos\":[],\"antigos\":[]}";

    @Test
    void comAntigosMandaOsAntigosAoAgente() throws IOException {
        relatorio("{\"veredito\":\"APROVADO\",\"motivos\":[],\"novos\":[],\"antigos\":[" + achado("A.java", 2)
                + "]}");
        AgenteFalso f = new AgenteFalso();
        f.acao = mudaA();
        assertEquals(0, comAntigos(f, APROVADO));
        assertEquals(1, f.chamados.size());
        String tarefa = f.chamados.get(0).get(f.chamados.get(0).size() - 1);
        assertTrue(tarefa.contains("A.java:2 — NeedBraces — falta chave"), tarefa);
        assertFalse(tarefa.contains("renomeou"), "a trava 1 desfaz arquivo fora do lote");
        assertTrue(tarefa.contains("não mude arquivos fora do lote"), tarefa);
        assertTrue(tarefa.contains("Lote 1 de 1") && tarefa.contains("contratos"), tarefa);
        assertEquals(1, revisoes.size(), "uma revisão depois do lote, que é a final");
        assertTrue(saida.stream().anyMatch(l -> l.startsWith("lote 1 de 1")), saida.toString());
    }

    @Test
    void loteFeitoNaoRodaDeNovo() throws IOException {
        relatorio("{\"veredito\":\"APROVADO\",\"motivos\":[],\"novos\":[],\"antigos\":[" + lista("A.java", 100)
                + "," + lista("B.java", 100) + "]}");
        Files.writeString(repo.resolve("B.java"), "class B {}\n");
        git("add", "B.java");
        git("commit", "-q", "-m", "b");
        AgenteFalso f = new AgenteFalso();
        f.acao = mudaA().andThen(dir -> escrever(dir.resolve("B.java"), "class B { int v" + contadorDeMudancas
                + "; }\n"));
        assertEquals(0, comAntigos(f, APROVADO));
        assertEquals(2, f.chamados.size());
        assertEquals(Correcao.NADA_A_CORRIGIR, comAntigos(f, APROVADO));
        assertEquals(2, f.chamados.size(), "os lotes feitos não rodam de novo");
    }

    @Test
    void recusaParaTodosOsLotes() throws IOException {
        relatorio("{\"veredito\":\"APROVADO\",\"motivos\":[],\"novos\":[],\"antigos\":[" + lista("A.java", 100)
                + "," + lista("B.java", 100) + "]}");
        AgenteFalso f = new AgenteFalso();
        f.acao = dir -> escrever(dir.resolve("recognitor.yml"), "ignorar: []\n");
        assertEquals(1, comAntigos(f, APROVADO));
        assertEquals(1, f.chamados.size());
        assertTrue(revisoes.isEmpty());
    }

    @Test
    void loteQueFalhaNaoEhMarcado() throws IOException {
        relatorio("{\"veredito\":\"APROVADO\",\"motivos\":[],\"novos\":[],\"antigos\":[" + achado("A.java", 1)
                + "]}");
        AgenteFalso f = new AgenteFalso();
        f.codigo = 1;
        assertEquals(3, comAntigos(f, APROVADO));
        assertTrue(Progresso.ler(relatorio).vazio());
    }

    @Test
    void relatorioSemAntigosAvisaSegue() throws IOException {
        AgenteFalso f = new AgenteFalso();
        f.acao = mudaA();
        assertEquals(0, comAntigos(f, APROVADO));
        assertTrue(saida.stream().anyMatch(l -> l.contains("sem a lista de antigos")), saida.toString());
        assertEquals(1, f.chamados.size());
    }

    @Test
    void semPomNaoHaPassadaMecanica() throws IOException {
        relatorio("{\"veredito\":\"APROVADO\",\"motivos\":[],\"novos\":[],\"antigos\":[" + achado("A.java", 1)
                + "]}");
        AgenteFalso f = new AgenteFalso();
        f.acao = mudaA();
        comAntigos(f, APROVADO);
        assertTrue(f.maven.isEmpty());
        assertEquals(1, revisoes.size());
    }

    @Test
    void comPomRodaPassadaRevisaAntesDosLotes() throws IOException {
        Files.writeString(repo.resolve("pom.xml"), "<project/>");
        relatorio("{\"veredito\":\"APROVADO\",\"motivos\":[],\"novos\":[],\"antigos\":[" + achado("A.java", 1)
                + "]}");
        AgenteFalso f = new AgenteFalso();
        f.acao = mudaA();
        String depois = "{\"veredito\":\"APROVADO\",\"motivos\":[],\"novos\":[],\"antigos\":["
                + achado("A.java", 7) + "]}";
        assertEquals(0, comAntigos(f, depois));
        assertEquals(1, f.maven.size());
        assertEquals(2, revisoes.size(), "uma revisão depois da passada mecânica e outra no fim");
        String tarefa = f.chamados.get(0).get(f.chamados.get(0).size() - 1);
        assertTrue(tarefa.contains("A.java:7"), "os lotes saem do relatório novo: " + tarefa);
    }

    @Test
    void passadaMecanicaQueFalhaSegueComAgente() throws IOException {
        Files.writeString(repo.resolve("pom.xml"), "<project/>");
        relatorio("{\"veredito\":\"APROVADO\",\"motivos\":[],\"novos\":[],\"antigos\":[" + achado("A.java", 1)
                + "]}");
        AgenteFalso f = new AgenteFalso();
        f.codigoMaven = 1;
        f.acao = mudaA();
        assertEquals(0, comAntigos(f, APROVADO));
        assertEquals(1, f.chamados.size());
        assertTrue(saida.stream().anyMatch(l -> l.contains("passada mecânica falhou")), saida.toString());
    }

    @Test
    void arquivoCriadoPorCliPassaPelasTravasDaProposta() throws IOException {
        AgenteFalso f = new AgenteFalso();
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0, (byte) 0xff};
        f.acao = dir -> {
            escrever(dir.resolve("A.java"), "class A { }\n");
            escrever(dir.resolve(".env.local"), "SENHA=x\n");
            escrever(dir.resolve("Sup.java"), "class Sup { } // NOPMD\n");
            escrever(dir.resolve("Ok.java"), "class Ok { }\n");
            try {
                Files.createDirectories(dir.resolve("target"));
                escrever(dir.resolve("target/gerado.txt"), "x\n");
                Files.write(dir.resolve("logo.png"), png);
                Files.createSymbolicLink(dir.resolve("atalho.txt"), tmp.resolve("rel/relatorio.json"));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        };
        assertEquals(0, correcao(f).executar(repo, Agente.CODEX, relatorio, "cli", mesmo()));
        List<Proposta> ps = Correcao.propostas(tmp.resolve("dados"), repo).pendentes();
        assertEquals(List.of("Ok.java", "logo.png"), ps.stream().map(Proposta::caminho).sorted().toList());
        Proposta logo = ps.stream().filter(x -> "logo.png".equals(x.caminho())).findFirst().orElseThrow();
        assertTrue(java.util.Arrays.equals(png, logo.bytes()), "o binário não perde bytes");
        for (String nome : List.of(".env.local", "Sup.java", "target/gerado.txt", "atalho.txt", "Ok.java")) {
            assertFalse(Files.exists(repo.resolve(nome), java.nio.file.LinkOption.NOFOLLOW_LINKS), nome);
        }
        assertEquals(4, ultimaCorrecao().path("propostas_recusadas").size(), ultimaCorrecao().toString());
    }

    /** O B.java rastreado, com uma edição do dono que ele ainda não preparou. */
    void edicaoDoDonoEmB() throws IOException {
        Files.writeString(repo.resolve("B.java"), "class B {}\n");
        git("add", "B.java");
        git("commit", "-q", "-m", "b");
        Files.writeString(repo.resolve("B.java"), "class B { int doDono; }\n");
    }

    String preparados() throws IOException {
        Path saida = Files.createTempFile(tmp, "cached", ".txt");
        real.rodar(List.of("git", "diff", "--cached", "--name-only"), repo, Duration.ofSeconds(10), saida);
        return Files.readString(saida);
    }

    @Test
    void loteNaoPreparaEdicoesDoDono() throws IOException {
        edicaoDoDonoEmB();
        AgenteFalso f = new AgenteFalso();
        f.acao = dir -> escrever(dir.resolve("A.java"), "class A { }\n");
        assertEquals(List.of("B.java"), correcao(f).naoPreparados(repo));
        assertEquals(0, correcao(f).executar(repo, Agente.CODEX, relatorio, "cli", mesmo()));
        String st = preparados();
        assertTrue(st.contains("A.java"), st);
        assertFalse(st.contains("B.java"), "a edição do dono não entra no lote: " + st);
        assertEquals("class B { int doDono; }\n", Files.readString(repo.resolve("B.java")));
    }

    @Test
    void passadaMecanicaNaoPreparaEdicoesDoDono() throws IOException {
        Files.writeString(repo.resolve("pom.xml"), "<project/>");
        git("add", "pom.xml");
        git("commit", "-q", "-m", "pom");
        edicaoDoDonoEmB();
        relatorio("{\"veredito\":\"APROVADO\",\"motivos\":[],\"novos\":[],\"antigos\":[" + achado("A.java", 1)
                + "]}");
        AgenteFalso f = new AgenteFalso();
        f.acaoMaven = dir -> escrever(dir.resolve("A.java"), "class A { int mecanica; }\n");
        comAntigos(f, APROVADO);
        assertEquals(1, f.maven.size());
        String st = preparados();
        assertTrue(st.contains("A.java"), st);
        assertFalse(st.contains("B.java"), "a passada mecânica não prepara a edição do dono: " + st);
    }

    @Test
    void recusaCitaSupressao() {
        assertTrue(Correcao.RECUSADA.contains("commit") && Correcao.RECUSADA.contains("configuração")
                && Correcao.RECUSADA.contains("supressão"), Correcao.RECUSADA);
    }

    @Test
    void avisoDasEdicoesNaoPreparadas() {
        assertTrue(Correcao.aviso(List.of()).isEmpty());
        String a = Correcao.aviso(List.of("B.java", "C.java")).orElseThrow();
        assertTrue(a.contains("2 arquivo(s)") && a.contains("B.java, C.java") && a.contains("não as prepara"), a);
    }
}
