package dev.recognitor.nucleo;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/** Lê a saída bruta de cada utilitário e devolve achados normalizados. */
public final class Leitores {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SEGREDO = "segredo";
    private static final String SEGURANCA = "seguranca";
    private static final String MA_PRATICA = "ma_pratica";

    private Leitores() {
    }

    /**
     * Lê a saída de um utilitário.
     *
     * @param u o utilitário que produziu a saída
     * @param saida o conteúdo do relatório bruto; vazio dá lista vazia
     * @return os achados normalizados
     */
    public static List<Achado> ler(Utilitario u, String saida) {
        if (saida == null || saida.isBlank()) {
            return List.of();
        }
        try {
            return switch (u) {
                case SEMGREP -> semgrep(saida);
                case TRIVY -> trivy(saida);
                case BEARER -> bearer(saida);
                case TRUFFLEHOG -> trufflehog(saida);
                case CHECKSTYLE -> checkstyle(saida);
                case PMD -> pmd(saida);
                case SPOTBUGS -> spotbugs(saida);
            };
        } catch (IOException | SAXException | ParserConfigurationException e) {
            throw new IllegalArgumentException("saída ilegível do " + u.id() + ": " + e.getMessage(), e);
        }
    }

    private static List<Achado> semgrep(String saida) throws JsonProcessingException {
        List<Achado> out = new ArrayList<>();
        for (JsonNode r : JSON.readTree(saida).path("results")) {
            out.add(new Achado(Utilitario.SEMGREP, r.path("check_id").asText(), sev(r.at("/extra/severity").asText()),
                    SEGURANCA, r.path("path").asText(), r.at("/start/line").asInt(), r.at("/extra/message").asText(),
                    r.at("/extra/lines").asText(""), null));
        }
        return out;
    }

    private static List<Achado> trivy(String saida) throws JsonProcessingException {
        List<Achado> out = new ArrayList<>();
        for (JsonNode res : JSON.readTree(saida).path("Results")) {
            String alvo = res.path("Target").asText();
            for (JsonNode v : res.path("Vulnerabilities")) {
                String correcao = v.hasNonNull("FixedVersion")
                        ? " (corrigido em " + v.path("FixedVersion").asText() + ")" : " (sem correção)";
                String pacote = v.path("PkgName").asText() + "@" + v.path("InstalledVersion").asText();
                out.add(new Achado(Utilitario.TRIVY, v.path("VulnerabilityID").asText(),
                        sev(v.path("Severity").asText()), "dependencia", alvo, 0,
                        pacote + correcao + ": " + v.path("Title").asText(), pacote, null));
            }
            for (JsonNode m : res.path("Misconfigurations")) {
                out.add(new Achado(Utilitario.TRIVY, m.path("ID").asText(), sev(m.path("Severity").asText()),
                        "configuracao", alvo, m.at("/CauseMetadata/StartLine").asInt(),
                        m.path("Title").asText() + ": " + m.path("Message").asText(), "", null));
            }
            for (JsonNode s : res.path("Secrets")) {
                out.add(new Achado(Utilitario.TRIVY, s.path("RuleID").asText(), sev(s.path("Severity").asText()),
                        SEGREDO, alvo, s.path("StartLine").asInt(), s.path("Title").asText() + " (valor omitido)", "",
                        sha256(s.path("Match").asText())));
            }
        }
        return out;
    }

    private static List<Achado> bearer(String saida) throws JsonProcessingException {
        List<Achado> out = new ArrayList<>();
        for (Map.Entry<String, JsonNode> e : JSON.readTree(saida).properties()) {
            if (!e.getValue().isArray()) {
                continue;
            }
            for (JsonNode f : e.getValue()) {
                out.add(new Achado(Utilitario.BEARER, f.path("id").asText(), sev(e.getKey()), SEGURANCA,
                        f.path("filename").asText(), f.path("line_number").asInt(), f.path("title").asText(),
                        f.path("code_extract").asText(""), null));
            }
        }
        return out;
    }

    private static List<Achado> trufflehog(String saida) throws JsonProcessingException {
        List<Achado> out = new ArrayList<>();
        for (String linha : saida.split("\n")) {
            if (!linha.startsWith("{")) {
                continue;
            }
            JsonNode f = JSON.readTree(linha);
            if (!f.has("DetectorName")) {
                continue;
            }
            JsonNode origem = f.at("/SourceMetadata/Data/Filesystem");
            if (origem.isMissingNode()) {
                origem = f.at("/SourceMetadata/Data/Git");
            }
            String raw = f.path("Raw").asText();
            String detector = f.path("DetectorName").asText();
            String verificado = f.path("Verified").asBoolean() ? " (VERIFICADO)" : " (não verificado)";
            out.add(new Achado(Utilitario.TRUFFLEHOG, detector, "alta", SEGREDO, origem.path("file").asText(),
                    origem.path("line").asInt(), "possível segredo " + detector + ": " + mascarar(raw) + verificado, "",
                    sha256(raw)));
        }
        return out;
    }

    private static List<Achado> pmd(String saida) throws JsonProcessingException {
        List<Achado> out = new ArrayList<>();
        for (JsonNode file : JSON.readTree(saida).path("files")) {
            for (JsonNode v : file.path("violations")) {
                out.add(new Achado(Utilitario.PMD, v.path("ruleset").asText() + "/" + v.path("rule").asText(),
                        sevPrioridade(v.path("priority").asInt(3)), MA_PRATICA, file.path("filename").asText(),
                        v.path("beginline").asInt(), v.path("description").asText(), "", null));
            }
        }
        return out;
    }

    private static List<Achado> checkstyle(String saida)
            throws IOException, SAXException, ParserConfigurationException {
        List<Achado> out = new ArrayList<>();
        NodeList files = xml(saida).getElementsByTagName("file");
        for (int i = 0; i < files.getLength(); i++) {
            Element f = (Element) files.item(i);
            NodeList errs = f.getElementsByTagName("error");
            for (int j = 0; j < errs.getLength(); j++) {
                Element e = (Element) errs.item(j);
                String src = e.getAttribute("source");
                out.add(new Achado(Utilitario.CHECKSTYLE, src.substring(src.lastIndexOf('.') + 1),
                        sev(e.getAttribute("severity")), MA_PRATICA, f.getAttribute("name"),
                        inteiro(e.getAttribute("line")), e.getAttribute("message"), "", null));
            }
        }
        return out;
    }

    private static List<Achado> spotbugs(String saida) throws IOException, SAXException, ParserConfigurationException {
        List<Achado> out = new ArrayList<>();
        Document doc = xml(saida);
        NodeList srcDirs = doc.getElementsByTagName("SrcDir");
        String base = srcDirs.getLength() > 0 ? srcDirs.item(0).getTextContent() + "/" : "";
        NodeList bugs = doc.getElementsByTagName("BugInstance");
        for (int i = 0; i < bugs.getLength(); i++) {
            Element b = (Element) bugs.item(i);
            String arquivo = "";
            String msg = b.getAttribute("type");
            int linha = 0;
            for (Node n = b.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n instanceof Element c) {
                    if ("LongMessage".equals(c.getTagName())) {
                        msg = c.getTextContent();
                    }
                    if ("SourceLine".equals(c.getTagName()) && arquivo.isEmpty()) {
                        arquivo = base + c.getAttribute("sourcepath");
                        linha = inteiro(c.getAttribute("start"));
                    }
                }
            }
            out.add(new Achado(Utilitario.SPOTBUGS, b.getAttribute("category") + "/" + b.getAttribute("type"),
                    sevPrioridade(inteiro(b.getAttribute("priority"))), "bug", arquivo, linha, msg, "", null));
        }
        return out;
    }

    /** Mostra só o começo do segredo: o bastante para achar, nunca para usar. */
    static String mascarar(String s) {
        if (s == null || s.isBlank()) {
            return "(vazio)";
        }
        return s.length() <= 6 ? "***" : s.substring(0, 4) + "…(" + s.length() + " caracteres)";
    }

    /** SHA-256 em hexadecimal. */
    public static String sha256(String s) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(h);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String sev(String s) {
        return switch (s == null ? "" : s.toLowerCase(Locale.ROOT)) {
            case "critical" -> "critica";
            case "high", "error" -> "alta";
            case "medium", "warning", "moderate" -> "media";
            case "low" -> "baixa";
            default -> "info";
        };
    }

    /** PMD (1 a 5) e SpotBugs (1 a 3): 1 é o mais grave. */
    static String sevPrioridade(int p) {
        return switch (p) {
            case 1 -> "alta";
            case 2 -> "media";
            case 3 -> "baixa";
            default -> "info";
        };
    }

    private static Document xml(String s) throws ParserConfigurationException, SAXException, IOException {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        f.setExpandEntityReferences(false);
        return f.newDocumentBuilder().parse(new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8)));
    }

    private static int inteiro(String s) {
        try {
            return Integer.parseInt(s.strip());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
