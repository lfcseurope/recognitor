package dev.recognitor.nucleo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** A configuração de um projeto, lida do recognitor.yml na raiz. */
public final class Config {

    /** Nome do arquivo na raiz do projeto. */
    public static final String ARQUIVO = "recognitor.yml";

    /** Valor de "regras" que indica a configuração de Checkstyle do próprio Recognitor, que vem na imagem. */
    public static final String REGRAS_DO_RECOGNITOR = "recognitor";

    private static final List<String> IGNORAR_PADRAO = List.of("node_modules", "target", "build", "dist", ".git");
    private static final String REGRA_DO_DONO = "regra do dono: segredos e dependências críticas sempre reprovam";
    private static final Set<String> PROIBIDAS = Set.of("segredos", "segredo", "trufflehog", "dependencia",
            "dependencias");
    private static final Set<Utilitario> COM_MODO = EnumSet.of(Utilitario.CHECKSTYLE, Utilitario.PMD);
    private static final Set<Utilitario> COM_SEVERIDADE = EnumSet.of(Utilitario.SEMGREP, Utilitario.BEARER,
            Utilitario.TRIVY);

    private final Set<Utilitario> soRelatorio = EnumSet.noneOf(Utilitario.class);
    private final Map<Utilitario, String> severidade = new EnumMap<>(Utilitario.class);
    private String gravidadeGeral;
    private final Map<Utilitario, String> regras = new EnumMap<>(Utilitario.class);
    private List<String> ignorar = IGNORAR_PADRAO;
    private final List<FalsoPositivo> falsosPositivos = new ArrayList<>();
    private final List<Excecao> excecoes = new ArrayList<>();
    private String testes;

    private Config() {
        regras.put(Utilitario.PMD, "rulesets/java/quickstart.xml");
        regras.put(Utilitario.SEMGREP, "p/default");
        regras.put(Utilitario.CHECKSTYLE, REGRAS_DO_RECOGNITOR);
    }

    /** A configuração padrão, sem recognitor.yml. */
    public static Config padrao() {
        return new Config();
    }

    /**
     * Lê o recognitor.yml do projeto.
     *
     * @param raizProjeto a pasta do projeto
     * @return a configuração; a padrão se não houver arquivo
     * @throws IllegalArgumentException se o arquivo tentar afrouxar uma regra fixa ou tiver valor inválido
     */
    public static Config ler(Path raizProjeto) {
        Path arquivo = raizProjeto.resolve(ARQUIVO);
        Config c = new Config();
        if (!Files.isRegularFile(arquivo)) {
            return c;
        }
        Object raiz;
        try {
            raiz = new Yaml(new SafeConstructor(new LoaderOptions())).load(Files.readString(arquivo));
        } catch (IOException e) {
            throw new IllegalArgumentException("não consegui ler " + arquivo + ": " + e.getMessage(), e);
        }
        if (raiz instanceof Map<?, ?> mapa) {
            for (Map.Entry<?, ?> e : mapa.entrySet()) {
                c.aplicar(String.valueOf(e.getKey()), e.getValue());
            }
        }
        return c;
    }

    private void aplicar(String chave, Object valor) {
        if (PROIBIDAS.contains(chave)) {
            throw new IllegalArgumentException("recognitor.yml: '" + chave + "' não pode ser mudado (" + REGRA_DO_DONO
                    + ")");
        }
        switch (chave) {
            case "ignorar" -> ignorar = List.copyOf(lista(valor, chave).stream().map(String::valueOf).toList());
            case "falsos_positivos" -> lista(valor, chave).forEach(this::falsoPositivo);
            case "excecoes" -> lista(valor, chave).forEach(this::excecao);
            case "reprova_a_partir_de" -> definirGravidadeGeral(String.valueOf(valor));
            case "testes" -> definirTestes(valor);
            default -> utilitario(chave, valor);
        }
    }

    private void utilitario(String chave, Object valor) {
        Utilitario u = null;
        for (Utilitario x : Utilitario.values()) {
            if (x.id().equals(chave)) {
                u = x;
            }
        }
        if (u == null || !(valor instanceof Map<?, ?> opcoes)) {
            throw new IllegalArgumentException("recognitor.yml: chave desconhecida ou mal formada: " + chave);
        }
        for (Map.Entry<?, ?> o : opcoes.entrySet()) {
            String nome = String.valueOf(o.getKey());
            String v = String.valueOf(o.getValue());
            if ("modo".equals(nome) && COM_MODO.contains(u)) {
                modo(u, v);
            } else if ("reprova_a_partir_de".equals(nome) && COM_SEVERIDADE.contains(u)
                    && Severidade.TODAS.contains(v)) {
                severidade.put(u, v);
            } else if ("regras".equals(nome)) {
                regras.put(u, v);
            } else {
                throw new IllegalArgumentException("recognitor.yml: opção inválida em " + chave + ": " + nome + "="
                        + v);
            }
        }
    }

    private void definirTestes(Object valor) {
        if (valor == null || String.valueOf(valor).isBlank()) {
            throw new IllegalArgumentException("recognitor.yml: testes vazio (dê o comando que roda os testes)");
        }
        testes = String.valueOf(valor).strip();
    }

    /**
     * O comando que roda os testes do projeto, definido pelo dono; o agente de correção só pode rodar este. Roda sem
     * shell (separado por espaços), e o programa precisa estar entre os permitidos do Recognitor (mvn, java, git...).
     */
    public Optional<String> testes() {
        return Optional.ofNullable(testes);
    }

    private void definirGravidadeGeral(String v) {
        if (!Severidade.TODAS.contains(v)) {
            throw new IllegalArgumentException("recognitor.yml: reprova_a_partir_de inválido: " + v + " (use "
                    + String.join(", ", Severidade.TODAS) + ")");
        }
        gravidadeGeral = v;
    }

    private void modo(Utilitario u, String v) {
        switch (v) {
            case "reprovar" -> soRelatorio.remove(u);
            case "so_relatorio" -> soRelatorio.add(u);
            default -> throw new IllegalArgumentException("recognitor.yml: modo inválido em " + u.id() + ": " + v
                    + " (use reprovar ou so_relatorio)");
        }
    }

    private void falsoPositivo(Object item) {
        if (!(item instanceof Map<?, ?> m)) {
            throw new IllegalArgumentException("recognitor.yml: falso positivo mal formado: " + item);
        }
        String arquivo = texto(m.get("arquivo"));
        String hash = texto(m.get("hash"));
        String motivo = texto(m.get("motivo"));
        if (arquivo.isEmpty() || arquivo.contains("*") || hash.isEmpty() || motivo.isEmpty()) {
            throw new IllegalArgumentException("recognitor.yml: falso positivo precisa de arquivo exato (sem curinga),"
                    + " hash e motivo: " + m);
        }
        falsosPositivos.add(new FalsoPositivo(arquivo, hash, motivo));
    }

    private void excecao(Object item) {
        if (!(item instanceof Map<?, ?> m)) {
            throw new IllegalArgumentException("recognitor.yml: exceção mal formada: " + item);
        }
        String arquivo = texto(m.get("arquivo"));
        String regra = texto(m.get("regra"));
        String motivo = texto(m.get("motivo"));
        if (arquivo.isEmpty() || arquivo.contains("*") || regra.isEmpty() || regra.contains("*") || motivo.isEmpty()) {
            throw new IllegalArgumentException("recognitor.yml: exceção precisa de arquivo e regra exatos (sem curinga)"
                    + " e motivo: " + m);
        }
        excecoes.add(new Excecao(arquivo, regra, motivo));
    }

    private static List<?> lista(Object valor, String chave) {
        if (valor instanceof List<?> l) {
            return l;
        }
        throw new IllegalArgumentException("recognitor.yml: '" + chave + "' precisa ser uma lista");
    }

    private static String texto(Object o) {
        return o == null ? "" : String.valueOf(o).strip();
    }

    /** Verdadeiro se o dono pediu que este utilitário só vá para o relatório (só Checkstyle e PMD). */
    public boolean soRelatorio(Utilitario u) {
        return soRelatorio.contains(u);
    }

    /** A gravidade que esta configuração aplica, em palavras, para o relatório. */
    public String descricaoDaGravidade() {
        return gravidadeGeral == null
                ? "alta; dependência só se crítica (padrão)"
                : gravidadeGeral + " (recognitor.yml)";
    }

    /** A gravidade geral escolhida no recognitor.yml (reprova_a_partir_de), se houver. */
    public Optional<String> gravidadeGeral() {
        return Optional.ofNullable(gravidadeGeral);
    }

    /**
     * A gravidade a partir da qual um achado novo reprova. Vale para segurança, configuração, bug e dependência; má
     * prática e segredo não passam por aqui (reprovam sempre). A ordem é: a do utilitário (só para segurança e
     * configuração), a geral e, sem nenhuma das duas, o padrão: alta, e crítica para dependência.
     */
    public String severidadeQueReprova(Utilitario u, String categoria) {
        boolean segurancaOuConfiguracao = "seguranca".equals(categoria) || "configuracao".equals(categoria);
        if (segurancaOuConfiguracao && severidade.containsKey(u)) {
            return severidade.get(u);
        }
        if (gravidadeGeral != null) {
            return gravidadeGeral;
        }
        return "dependencia".equals(categoria) ? "critica" : "alta";
    }

    /** As regras do utilitário; vazio se ele não usa regras configuráveis. */
    public String regras(Utilitario u) {
        return regras.getOrDefault(u, "");
    }

    /** As pastas que ficam fora da análise. */
    public List<String> ignorar() {
        return ignorar;
    }

    /** Os achados de segurança, configuração ou bug aceitos pelo dono. */
    public List<Excecao> excecoes() {
        return List.copyOf(excecoes);
    }

    /** Os segredos aceitos como falso positivo. */
    public List<FalsoPositivo> falsosPositivos() {
        return List.copyOf(falsosPositivos);
    }
}
