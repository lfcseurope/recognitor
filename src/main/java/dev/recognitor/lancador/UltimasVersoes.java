package dev.recognitor.lancador;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** O recognitor versoes: as versões da imagem e as últimas publicadas, como um apt update antes do upgrade. */
public final class UltimasVersoes {

    /** Os utilitários, na ordem em que aparecem. */
    public static final List<String> UTILITARIOS = List.of("semgrep", "trivy", "bearer", "trufflehog", "checkstyle",
            "pmd", "spotbugs");

    private static final Map<String, String> GITHUB = Map.of("trivy", "aquasecurity/trivy", "bearer", "Bearer/bearer",
            "trufflehog", "trufflesecurity/trufflehog", "checkstyle", "checkstyle/checkstyle", "pmd", "pmd/pmd",
            "spotbugs", "spotbugs/spotbugs");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter DATA = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    /** De onde vêm as respostas (a internet, fora dos testes). */
    @FunctionalInterface
    public interface Fonte {
        /** O corpo da resposta da URL. */
        String ler(String url) throws IOException, InterruptedException;
    }

    private UltimasVersoes() {
    }

    /** A fonte de verdade: GitHub e PyPI, sem credencial. */
    public static Fonte http() {
        return url -> {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20))
                    .header("User-Agent", "recognitor").header("Accept", "application/json").build();
            try (HttpClient c = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
                    .followRedirects(HttpClient.Redirect.NORMAL).build()) {
                HttpResponse<String> r = c.send(req, HttpResponse.BodyHandlers.ofString());
                if (r.statusCode() != 200) {
                    throw new IOException(url + " respondeu " + r.statusCode());
                }
                return r.body();
            }
        };
    }

    /** A versão sem o prefixo que cada projeto põe na etiqueta. */
    static String normalizar(String etiqueta) {
        return etiqueta.replaceFirst("^(pmd_releases/|checkstyle-|v)", "");
    }

    /** A última versão publicada de cada utilitário; "?" quando não deu para saber. */
    public static Map<String, String> buscar(Fonte f) {
        Map<String, String> v = new LinkedHashMap<>();
        for (String u : UTILITARIOS) {
            try {
                String versao = "semgrep".equals(u)
                        ? JSON.readTree(f.ler("https://pypi.org/pypi/semgrep/json")).path("info").path("version")
                                .asText()
                        : normalizar(JSON.readTree(f.ler("https://api.github.com/repos/" + GITHUB.get(u)
                                + "/releases/latest")).path("tag_name").asText());
                v.put(u, versao.isBlank() ? "?" : versao);
            } catch (IOException e) {
                v.put(u, "?");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                v.put(u, "?");
            }
        }
        return v;
    }

    /** Mostra a tabela atual × disponível e o que fazer. */
    public static void mostrar(Optional<ImagemLocal.Estado> atual, Map<String, String> disponiveis, PrintStream out) {
        if (atual.isEmpty()) {
            out.println("Recognitor: ainda não há imagem dos utilitários; a primeira revisão ou recognitor atualizar"
                    + " monta uma com as versões abaixo.");
        } else {
            out.println("Imagem dos utilitários montada em " + DATA.format(Instant.parse(atual.get().quando()))
                    + " (as regras do Semgrep e as bases do Trivy são dessa data)");
        }
        out.println(String.format("  %-11s %-14s %s", "utilitário", "atual", "disponível"));
        int novas = 0;
        for (String u : UTILITARIOS) {
            if (!disponiveis.containsKey(u)) {
                continue;
            }
            String tem = atual.map(e -> e.versoes().path(u).asText("")).orElse("");
            String ha = disponiveis.get(u);
            boolean nova = !tem.isEmpty() && !"?".equals(ha) && !ha.equals(tem);
            novas += nova ? 1 : 0;
            out.println(String.format("  %-11s %-14s %s%s", u, tem.isEmpty() ? "-" : tem, ha, nova ? "  ← nova" : ""));
        }
        if (disponiveis.containsValue("?")) {
            out.println("(?: não deu para consultar; sem rede ou limite da API do GitHub)");
        }
        if (atual.isEmpty()) {
            return;
        }
        if (novas == 0) {
            out.println("Os utilitários estão na última versão. Para renovar as regras do Semgrep e as bases do Trivy:"
                    + " recognitor atualizar");
        } else {
            out.println(novas + (novas == 1 ? " atualização disponível" : " atualizações disponíveis")
                    + ". Para atualizar: recognitor atualizar");
        }
    }
}
