package dev.recognitor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import dev.recognitor.comum.Caminhos;
import dev.recognitor.comum.ProcessoExecutor;
import dev.recognitor.correcao.Agente;
import dev.recognitor.correcao.Correcao;
import dev.recognitor.correcao.IaLocal;
import dev.recognitor.correcao.PassadaMecanica;
import dev.recognitor.corretor.Chaves;
import dev.recognitor.corretor.Proposta;
import dev.recognitor.corretor.Propostas;
import dev.recognitor.corretor.Provedor;
import dev.recognitor.lancador.Aprovacoes;
import dev.recognitor.lancador.Conferir;
import dev.recognitor.lancador.Git;
import dev.recognitor.lancador.Historico;
import dev.recognitor.lancador.Imagem;
import dev.recognitor.lancador.ImagemLocal;
import dev.recognitor.lancador.Iniciar;
import dev.recognitor.lancador.Lancador;
import dev.recognitor.lancador.OcupadoException;
import dev.recognitor.lancador.Projetos;
import dev.recognitor.lancador.Situacao;
import dev.recognitor.lancador.TravaGit;
import dev.recognitor.lancador.TravaUnica;
import dev.recognitor.lancador.UltimasVersoes;
import dev.recognitor.mcp.ServidorMcp;
import dev.recognitor.nucleo.LinhaDeBase;
import dev.recognitor.painel.RotinasPadrao;
import dev.recognitor.painel.ServidorPainel;
import dev.recognitor.publicacao.Publicacao;
import dev.recognitor.runner.Runner;
import dev.recognitor.skill.Skill;
import java.io.BufferedReader;
import java.io.Console;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** O comando recognitor e os seus subcomandos. */
public final class Recognitor {

    /** Onde a imagem guarda o Recognitor e as regras: a pasta do próprio jar (/opt/recognitor dentro da imagem). */
    static Path opt() {
        return Caminhos.pai(Imagem.jarAtual().toAbsolutePath());
    }

    private static final String USO =
            """
            uso:
              recognitor <caminho> [--commit <ref>] [--solicitante <quem>] [--respeitar-supressoes]
              recognitor corrigir <caminho> [--agente local|openai|gemini|anthropic|claude|codex|agy] [--relatorio <pasta>] [--incluir-antigos]
              recognitor propostas <caminho> [--aprovar N | --recusar N]                arquivos novos das correções
              recognitor linha-de-base <caminho> --encolher                              tira da dívida o que já foi corrigido
              recognitor publicar <caminho> --mensagem <texto> [--modo commit|push|pr]
              recognitor painel <caminho> [--porta <n>]                                 abre o painel
              recognitor instalar-skill                                                 skill do Claude Code
              recognitor situacao <caminho> [--json]                                    o que já foi feito
              recognitor projetos [--json]                                              projetos já revisados
              recognitor versoes                                                        versões atuais e disponíveis
              recognitor atualizar                                                      atualiza os utilitários
              recognitor iniciar <caminho> [--sim] [--trava]                            prepara um projeto novo
              recognitor instalar-trava <caminho>                                       nenhum commit sem revisão
              recognitor conferir --index | --push                                      usado pelos ganchos do git
              recognitor mcp                                                            servidor MCP (stdio)
              recognitor runner ...                                                     dentro do container
            códigos de saída: 0 aprovado, 1 reprovado, 2 incompleto, 3 erro do Recognitor
            """;

    private Recognitor() {
    }

    /** Ponto de entrada. */
    public static void main(String[] args) {
        System.exit(executar(args));
    }

    /** Roda o subcomando e devolve o código de saída. */
    static int executar(String[] args) {
        if (args.length == 0 || "--ajuda".equals(args[0]) || "-h".equals(args[0])) {
            System.err.println(USO);
            return Runner.ERRO;
        }
        String[] resto = Arrays.copyOfRange(args, 1, args.length);
        try {
            return switch (args[0]) {
                case "runner" -> runner(resto);
                case "conferir" -> conferir(resto);
                case "instalar-trava" -> instalarTrava(resto);
                case "situacao" -> situacao(resto);
                case "projetos" -> projetos(resto);
                case "versoes" -> versoes();
                case "atualizar" -> atualizar();
                case "iniciar" -> iniciar(resto);
                case "corrigir" -> corrigir(resto);
                case "publicar" -> publicar(resto);
                case "linha-de-base" -> linhaDeBase(resto);
                case "propostas" -> propostas(resto);
                case "painel" -> painel(resto);
                case "instalar-skill" -> instalarSkill();
                case "mcp" -> ServidorMcp.padrao().servir();
                default -> revisar(args);
            };
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            System.err.println("Recognitor: " + e.getMessage());
            return Runner.ERRO;
        }
    }

    private static int revisar(String[] args) {
        Path projeto = Path.of(args[0]);
        Map<String, String> o = new HashMap<>();
        boolean reusar = false;
        boolean respeitar = false;
        int i = 1;
        while (i < args.length) {
            if ("--reusar".equals(args[i])) {
                reusar = true;
                i += 1;
            } else if ("--respeitar-supressoes".equals(args[i])) {
                respeitar = true;
                i += 1;
            } else if (i + 1 < args.length && List.of("--commit", "--solicitante").contains(args[i])) {
                o.put(args[i], args[i + 1]);
                i += 2;
            } else {
                throw new IllegalArgumentException("opção desconhecida: " + args[i] + "\n" + USO);
            }
        }
        return Lancador.padrao().revisar(projeto, new Lancador.Opcoes(o.getOrDefault("--solicitante", "dono"),
                reusar, o.get("--commit"), respeitar));
    }

    private static int conferir(String[] args) throws IOException {
        ProcessoExecutor ex = new ProcessoExecutor();
        Optional<Path> repo = new Git(ex).raiz(Path.of("").toAbsolutePath());
        if (repo.isEmpty()) {
            throw new IllegalArgumentException("conferir precisa rodar dentro de um repositório git");
        }
        Conferir c = new Conferir(ex, new Aprovacoes(Lancador.pastaDeDados()), System.err);
        if (args.length == 1 && "--index".equals(args[0])) {
            return c.index(repo.get());
        }
        if (args.length >= 1 && "--push".equals(args[0])) {
            return c.push(repo.get(), new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)));
        }
        throw new IllegalArgumentException("use conferir --index ou conferir --push");
    }

    private static Map<String, String> opcoesDe(String[] args, int inicio) {
        Map<String, String> o = new HashMap<>();
        for (int i = inicio; i + 1 < args.length; i += 2) {
            o.put(args[i], args[i + 1]);
        }
        return o;
    }

    private static int corrigir(String[] args) throws IOException {
        if (args.length < 1) {
            throw new IllegalArgumentException("use: recognitor corrigir <caminho>"
                    + " [--agente local|openai|gemini|anthropic|claude|codex|agy] [--relatorio <pasta>]");
        }
        Path projeto = Path.of(args[0]);
        List<String> lista = new ArrayList<>(Arrays.asList(args));
        boolean antigos = lista.remove("--incluir-antigos");
        Map<String, String> o = opcoesDe(lista.toArray(String[]::new), 1);
        Agente agente = Agente.de(o.getOrDefault("--agente", "local"));
        Path relatorio = o.containsKey("--relatorio") ? Path.of(o.get("--relatorio"))
                : Correcao.ultimoRelatorio(Lancador.pastaDeDados(), projeto);
        if (agente.proprio() && agente != Agente.LOCAL) {
            Provedor.de(agente.id(), Chaves.padrao(), System.getenv(), null);
        }
        IaLocal ia = agente == Agente.LOCAL ? IaLocal.padrao() : null;
        Correcao correcao = new Correcao(new ProcessoExecutor(), Lancador.pastaDeDados(), ia);
        String origem = o.getOrDefault("--origem", "cli");
        try {
            return corrigirCom(correcao, projeto, agente, relatorio, origem, antigos);
        } finally {
            int pendentes = Correcao.propostas(Lancador.pastaDeDados(), projeto).pendentes().size();
            if (pendentes > 0) {
                System.out.println(pendentes + " arquivos novos esperando a sua aprovação: recognitor propostas "
                        + projeto);
            }
        }
    }

    private static int corrigirCom(Correcao correcao, Path projeto, Agente agente, Path relatorio, String origem,
            boolean antigos) throws IOException {
        if (antigos) {
            int codigo = correcao.executarComAntigos(projeto, agente, relatorio, origem,
                    Correcao.revisorPadrao(Lancador.pastaDeDados(), new Lancador.Opcoes("dono", false, null, false)),
                    new PassadaMecanica(new ProcessoExecutor()), System.out::println);
            System.out.println(switch (codigo) {
                case 0 -> "correção com os antigos terminada; confira a revisão final e publique";
                case 1 -> "correção RECUSADA (veja o histórico): o agente fez commit ou mexeu na configuração";
                case Correcao.NADA_A_CORRIGIR -> "nada a corrigir";
                default -> "nenhum lote corrigido (veja o histórico e os logs na pasta do relatório)";
            });
            return codigo;
        }
        int codigo = correcao.executar(projeto, agente, relatorio, origem,
                Correcao.revisorPadrao(Lancador.pastaDeDados(), new Lancador.Opcoes("dono", false, null, false)));
        System.out.println(switch (codigo) {
            case 0 -> "correção aplicada e preparada; rode a revisão de novo";
            case 1 -> "correção RECUSADA (veja o histórico): o agente fez commit ou mexeu na configuração";
            case Correcao.NADA_A_CORRIGIR -> "nada a corrigir: a última revisão não deixou achados novos";
            default -> "o agente falhou ou não mudou nada (veja o histórico e o log na pasta do relatório)";
        });
        return codigo;
    }

    private static int propostas(String[] args) throws IOException {
        if (args.length != 1 && args.length != 3) {
            throw new IllegalArgumentException("use: recognitor propostas <caminho> [--aprovar N | --recusar N]");
        }
        Path projeto = Path.of(args[0]).toAbsolutePath().normalize();
        Propostas propostas = Correcao.propostas(Lancador.pastaDeDados(), projeto);
        if (args.length == 1) {
            List<Proposta> pendentes = propostas.pendentes();
            if (pendentes.isEmpty()) {
                System.out.println("nenhum arquivo novo esperando a sua aprovação");
            }
            for (Proposta p : pendentes) {
                System.out.println(p.numero() + ") " + p.caminho() + " — " + p.agente() + ", lote " + p.lote()
                        + " — " + p.motivo());
            }
            return 0;
        }
        int n = Integer.parseInt(args[2]);
        Proposta feita = switch (args[1]) {
            case "--aprovar" -> propostas.aprovar(n, projeto, new ProcessoExecutor());
            case "--recusar" -> propostas.recusar(n);
            default -> throw new IllegalArgumentException("use --aprovar N ou --recusar N");
        };
        new Historico(Lancador.pastaDeDados(), Lancador.nomeDoProjeto(projeto)).registrar("proposta", "cli",
                new ObjectMapper().createObjectNode().put("numero", n).put("caminho", feita.caminho())
                        .put("decisao", feita.estado()));
        System.out.println("proposta " + n + " " + feita.estado() + ": " + feita.caminho()
                + ("aprovada".equals(feita.estado()) ? " (criado e preparado; revise de novo)" : ""));
        return 0;
    }

    private static int linhaDeBase(String[] args) throws IOException {
        if (args.length != 2 || !"--encolher".equals(args[1])) {
            throw new IllegalArgumentException("use: recognitor linha-de-base <caminho> --encolher");
        }
        Path projeto = Path.of(args[0]).toAbsolutePath().normalize();
        Path proposta = Correcao.ultimoRelatorio(Lancador.pastaDeDados(), projeto)
                .resolve("linha-de-base-proposta.json");
        int saiu = LinhaDeBase.encolher(projeto.resolve(LinhaDeBase.CAMINHO), proposta);
        System.out.println(saiu + " impressões saíram da linha de base (" + LinhaDeBase.CAMINHO
                + "); revise e publique a mudança");
        return 0;
    }

    private static int publicar(String[] args) throws IOException {
        if (args.length < 1) {
            throw new IllegalArgumentException("use: recognitor publicar <caminho> --mensagem <texto>"
                    + " [--modo commit|push|pr]");
        }
        Map<String, String> o = opcoesDe(args, 1);
        var r = new Publicacao(new ProcessoExecutor(), Lancador.pastaDeDados()).publicar(Path.of(args[0]),
                Publicacao.Modo.de(o.getOrDefault("--modo", "commit")), o.get("--mensagem"),
                o.getOrDefault("--origem", "cli"));
        System.out.println(r.mensagem() + (r.commit().isEmpty() ? "" : " — " + r.commit())
                + (r.pr().isEmpty() ? "" : " — " + r.pr()));
        return r.ok() ? 0 : 1;
    }

    private static int painel(String[] args) throws IOException {
        if (args.length < 1) {
            throw new IllegalArgumentException("use: recognitor painel <caminho> [--porta <n>]");
        }
        Path projeto = Path.of(args[0]).toAbsolutePath().normalize();
        int porta = Integer.parseInt(opcoesDe(args, 1).getOrDefault("--porta", "0"));
        Path dados = Lancador.pastaDeDados();
        ServidorPainel s = new ServidorPainel(Lancador.nomeDoProjeto(projeto), dados,
                new RotinasPadrao(new ProcessoExecutor(), projeto, dados), porta);
        System.out.println("painel em " + s.iniciar() + "  (Ctrl+C para parar)");
        try {
            Thread.currentThread().join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            s.parar();
        }
        return 0;
    }

    private static int instalarSkill() throws IOException {
        Path repo = Caminhos.pai(Caminhos.pai(Imagem.jarAtual().toAbsolutePath()));
        Path link = Skill.instalar(repo, Path.of(System.getProperty("user.home"), ".claude", "skills"));
        System.out.println("skill instalada: " + link + " -> " + repo.resolve("skill"));
        return 0;
    }

    private static int situacao(String[] args) throws IOException {
        if (args.length < 1) {
            throw new IllegalArgumentException("use: recognitor situacao <caminho> [--json]");
        }
        var s = Situacao.de(new ProcessoExecutor(), Lancador.pastaDeDados(), Path.of(args[0]));
        boolean json = args.length > 1 && "--json".equals(args[1]);
        System.out.println(json ? s.toPrettyString() : s.path("resumo").asText());
        return 0;
    }

    private static ImagemLocal imagemLocal() {
        return new ImagemLocal(new ProcessoExecutor(), Lancador.pastaDeDados(), Imagem.jarAtual(), System.out,
                "recognitor");
    }

    private static int versoes() throws IOException {
        UltimasVersoes.mostrar(imagemLocal().estado(), UltimasVersoes.buscar(UltimasVersoes.http()), System.out);
        return 0;
    }

    private static int atualizar() throws IOException {
        try (TravaUnica _ = TravaUnica.adquirir(Lancador.pastaDeDados(), "atualizar")) {
            return imagemLocal().atualizar();
        } catch (OcupadoException e) {
            System.out.println("Recognitor: há uma revisão em andamento: " + e.getMessage() + "; tente depois");
            return Runner.ERRO;
        }
    }

    private static int projetos(String[] args) {
        List<Projetos.Item> lista = Projetos.listar(Lancador.pastaDeDados());
        if (args.length == 1 && "--json".equals(args[0])) {
            ArrayNode a = new ObjectMapper().createArrayNode();
            lista.forEach(i -> a.addObject().put("nome", i.nome()).put("caminho", i.caminho())
                    .put("existe", i.existe()).put("ultimo_veredito", i.ultimoVeredito()).put("quando", i.quando()));
            System.out.println(a.toPrettyString());
            return 0;
        }
        if (lista.isEmpty()) {
            System.out.println("nenhum projeto revisado ainda");
        }
        for (Projetos.Item i : lista) {
            String onde = i.caminho() == null ? i.nome() + " (caminho não gravado: revisado antes desta versão)"
                    : i.caminho() + (i.existe() ? "" : " (não existe mais)");
            String ultima = i.ultimoVeredito().isEmpty() ? "sem revisão concluída"
                    : i.ultimoVeredito() + " em " + i.quando().replace('T', ' ').replaceAll("\\..*", "");
            System.out.println(onde + " — " + ultima);
        }
        return 0;
    }

    private static int iniciar(String[] args) {
        if (args.length < 1) {
            throw new IllegalArgumentException("use: recognitor iniciar <caminho> [--sim] [--trava]");
        }
        List<String> opcoes = Arrays.asList(args).subList(1, args.length);
        ProcessoExecutor ex = new ProcessoExecutor();
        String java = ProcessHandle.current().info().command().orElse("java");
        Iniciar i = new Iniciar(ex, Lancador.pastaDeDados(),
                p -> Lancador.padrao().revisar(p, new Lancador.Opcoes("iniciar", false, null, false)),
                Recognitor::perguntar, repo -> TravaGit.instalar(repo, List.of(java, "-jar",
                        Imagem.jarAtual().toString())), System.out);
        return i.executar(Path.of(args[0]), opcoes.contains("--sim"), opcoes.contains("--trava"));
    }

    private static boolean perguntar(String texto) {
        Console c = System.console();
        if (c == null) {
            System.out.println(texto + " [s/N] não (sem terminal para responder; use --sim ou --trava)");
            return false;
        }
        String r = c.readLine("%s [s/N] ", texto);
        return r != null && r.strip().toLowerCase(Locale.ROOT).startsWith("s");
    }

    private static int instalarTrava(String[] args) throws IOException {
        if (args.length != 1) {
            throw new IllegalArgumentException("use: recognitor instalar-trava <caminho>");
        }
        String java = ProcessHandle.current().info().command().orElse("java");
        TravaGit.instalar(Path.of(args[0]).toAbsolutePath(), List.of(java, "-jar", Imagem.jarAtual().toString()));
        System.out.println("Recognitor: trava instalada em " + args[0] + " (pre-commit e pre-push)");
        return 0;
    }

    private static int runner(String[] args) {
        if (args.length == 1 && "--versoes".equals(args[0])) {
            try {
                System.out.println(Files.readString(opt().resolve("versoes.json")).strip());
                return 0;
            } catch (IOException e) {
                System.err.println("sem versoes.json: " + e.getMessage());
                return Runner.ERRO;
            }
        }
        Map<String, String> a = opcoes(args);
        String repo = a.getOrDefault("--repo-git", "");
        Runner.Opcoes o = new Runner.Opcoes(Path.of(a.getOrDefault("--projeto", "/trabalho/projeto")),
                Path.of(a.getOrDefault("--saida", "/saida")), Path.of(a.getOrDefault("--m2", "/m2ro")),
                repo.isEmpty() ? null : Path.of(repo), a.getOrDefault("--base", ""),
                a.getOrDefault("--solicitante", "dono"), a.getOrDefault("--nome", "projeto"),
                a.getOrDefault("--arvore", "sem-git"), opt(), "sim".equals(a.get("--respeitar-supressoes")));
        return Runner.executar(o, new ProcessoExecutor());
    }

    /** Lê pares "--chave valor"; um valor vazio é aceito. */
    static Map<String, String> opcoes(String[] args) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) {
            if (!args[i].startsWith("--")) {
                throw new IllegalArgumentException("opção inválida: " + args[i]);
            }
            m.put(args[i], args[i + 1]);
        }
        return m;
    }
}
