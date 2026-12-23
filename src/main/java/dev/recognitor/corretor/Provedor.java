package dev.recognitor.corretor;

import dev.recognitor.correcao.IaLocal;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Onde o agente de correção pede as respostas: todos falam o chat da OpenAI (/v1/chat/completions).
 *
 * <p>Padrões: openai em https://api.openai.com/v1, gemini no endpoint OpenAI-compatível do Google, anthropic no da
 * Anthropic com claude-sonnet-5-5. O modelo da OpenAI e o do Gemini não têm padrão (os nomes mudam rápido): o dono
 * escolhe em RECOGNITOR_OPENAI_MODELO e RECOGNITOR_GEMINI_MODELO. RECOGNITOR_&lt;PROVEDOR&gt;_URL troca o endereço.
 *
 * @param id local, openai, gemini ou anthropic
 * @param url o endereço base (termina em /v1 ou equivalente)
 * @param modelo o modelo
 * @param chave a chave de API; vazia na IA local. Nunca aparece no {@link #toString()}
 */
public record Provedor(String id, String url, String modelo, String chave) {

    private static final Map<String, String> URLS = Map.of(
            "openai", "https://api.openai.com/v1",
            "gemini", "https://generativelanguage.googleapis.com/v1beta/openai",
            "anthropic", "https://api.anthropic.com/v1");
    private static final Map<String, String> MODELOS = Map.of("anthropic", "claude-sonnet-5-5");

    /**
     * O provedor pelo nome.
     *
     * @param id local, openai, gemini ou anthropic
     * @param chaves as chaves de API
     * @param ambiente as variáveis de ambiente (para _URL e _MODELO)
     * @param ia a IA local
     * @return o provedor
     * @throws IllegalStateException se faltar a chave ou o modelo, com o nome da variável que falta
     */
    public static Provedor de(String id, Chaves chaves, Map<String, String> ambiente, IaLocal ia) {
        return de(id, () -> chaves, ambiente, ia);
    }

    /**
     * O provedor pelo nome, lendo as chaves só se ele precisar delas (a IA local não precisa).
     *
     * @param id local, openai, gemini ou anthropic
     * @param leitor quem lê as chaves de API
     * @param ambiente as variáveis de ambiente (para _URL e _MODELO)
     * @param ia a IA local
     * @return o provedor
     * @throws IllegalStateException se faltar a chave ou o modelo, ou se as chaves não puderem ser lidas
     */
    public static Provedor de(String id, Supplier<Chaves> leitor, Map<String, String> ambiente, IaLocal ia) {
        if ("local".equals(id)) {
            return new Provedor(id, ia.url(), ia.modelo(), "");
        }
        Chaves chaves = leitor.get();
        if (!URLS.containsKey(id)) {
            throw new IllegalArgumentException("provedor desconhecido: " + id);
        }
        String prefixo = "RECOGNITOR_" + id.toUpperCase(Locale.ROOT);
        String chave = chaves.de(prefixo + "_KEY").orElseThrow(() -> new IllegalStateException(
                "sem chave de API para " + id + ": defina " + prefixo + "_KEY no ambiente ou em " + Chaves.ARQUIVO));
        String modelo = valor(ambiente, prefixo + "_MODELO", MODELOS.get(id));
        if (modelo == null) {
            throw new IllegalStateException("sem modelo para " + id + ": defina " + prefixo + "_MODELO");
        }
        return new Provedor(id, valor(ambiente, prefixo + "_URL", URLS.get(id)), modelo, chave);
    }

    /** Se o provedor pode ser usado: a IA local sempre; os outros, com chave. */
    public static boolean disponivel(String id, Chaves chaves) {
        return "local".equals(id) || chaves.de("RECOGNITOR_" + id.toUpperCase(Locale.ROOT) + "_KEY").isPresent();
    }

    private static String valor(Map<String, String> ambiente, String nome, String padrao) {
        String v = ambiente.get(nome);
        return v == null || v.isBlank() ? padrao : v.strip();
    }

    @Override
    public String toString() {
        return "Provedor[" + id + ", " + url + ", " + modelo + "]";
    }
}
