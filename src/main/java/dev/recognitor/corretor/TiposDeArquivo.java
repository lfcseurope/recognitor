package dev.recognitor.corretor;

import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * O que o agente de correção não lê nem propõe: arquivos binários (pela extensão, e depois pelo byte nulo, que
 * confirma o binário disfarçado) e arquivos de segredo (decisões do dono, 23/12/2026).
 */
public final class TiposDeArquivo {

    /** Quantos bytes do começo do arquivo procuram o byte nulo (o mesmo critério do git). */
    public static final int AMOSTRA = 8000;

    /** Imagens (o SVG é texto e fica de fora). */
    static final Set<String> IMAGENS = Set.of("png", "jpg", "jpeg", "jpe", "jfif", "gif", "bmp", "dib", "tif",
            "tiff", "ico", "icns", "cur", "webp", "avif", "heic", "heif", "jxl", "psd", "psb", "xcf", "ai", "eps",
            "raw", "cr2", "cr3", "nef", "arw", "dng", "orf", "rw2", "raf", "sr2", "tga", "dds", "exr", "hdr", "pcx");

    /** Áudio. */
    static final Set<String> AUDIO = Set.of("mp3", "wav", "flac", "ogg", "oga", "opus", "aac", "m4a", "wma", "aif",
            "aiff", "mid", "midi", "amr", "ape", "caf", "au");

    /** Vídeo (o .ts fica de fora: é TypeScript). */
    static final Set<String> VIDEO = Set.of("mp4", "m4v", "mov", "avi", "mkv", "webm", "wmv", "flv", "mpg", "mpeg",
            "3gp", "ogv", "mts", "m2ts", "vob");

    /** Compactados, pacotes e imagens de disco. */
    static final Set<String> COMPACTADOS = Set.of("zip", "jar", "war", "ear", "aar", "apk", "aab", "ipa", "gz",
            "tgz", "bz2", "tbz2", "xz", "txz", "lz", "lzma", "zst", "7z", "rar", "tar", "cab", "iso", "dmg", "deb",
            "rpm", "msi", "msix", "appx", "nupkg", "whl", "egg", "crx", "xpi", "vsix", "gem", "snap", "pkg", "vmdk",
            "vdi", "qcow2", "vhd", "vhdx");

    /** Executáveis, bibliotecas e objetos compilados. */
    static final Set<String> EXECUTAVEIS = Set.of("exe", "dll", "so", "dylib", "o", "obj", "a", "lib", "ko",
            "elf", "com", "sys", "efi", "pdb", "ilk", "exp", "node", "wasm");

    /** Bytecode e compilados de linguagens. */
    static final Set<String> BYTECODE = Set.of("class", "pyc", "pyo", "pyd", "beam", "elc", "luac", "dex", "odex",
            "oat", "rlib", "rmeta", "mo", "ser", "lockb");

    /** Fontes tipográficas. */
    static final Set<String> FONTES = Set.of("ttf", "otf", "woff", "woff2", "eot", "ttc", "pfb");

    /** Documentos de escritório e livros. */
    static final Set<String> DOCUMENTOS = Set.of("pdf", "doc", "docx", "docm", "dot", "dotx", "xls", "xlsx",
            "xlsm", "xlsb", "ppt", "pptx", "pptm", "odt", "ods", "odp", "odg", "pages", "numbers", "epub", "mobi",
            "azw3", "djvu", "xps", "chm", "one", "vsd", "vsdx", "pub");

    /** Bancos de dados, dados serializados e modelos de IA. */
    static final Set<String> DADOS = Set.of("bin", "dat", "db", "sqlite", "sqlite3", "db3", "mdb", "accdb", "dbf",
            "frm", "ibd", "myd", "myi", "ldf", "mdf", "rdb", "parquet", "orc", "avro", "arrow", "feather", "npy",
            "npz", "pkl", "pickle", "h5", "hdf5", "mat", "sav", "dta", "rds", "rdata", "pb", "onnx", "pt", "pth",
            "ckpt", "safetensors", "tflite", "mlmodel", "gguf", "ggml", "joblib", "swp", "swo");

    /** Modelos 3D e CAD. */
    static final Set<String> MODELOS_3D = Set.of("stl", "fbx", "blend", "3ds", "max", "glb", "dwg", "skp");

    /** Todas as extensões binárias. */
    static final Set<String> BINARIAS = Stream.of(IMAGENS, AUDIO, VIDEO, COMPACTADOS, EXECUTAVEIS, BYTECODE, FONTES,
            DOCUMENTOS, DADOS, MODELOS_3D).flatMap(Set::stream).collect(Collectors.toUnmodifiableSet());

    /** Extensões de chaves, certificados e cofres. */
    static final Set<String> EXTENSOES_DE_SEGREDO = Set.of("pem", "key", "p12", "pfx", "jks", "keystore", "jceks",
            "bks", "der", "cer", "crt", "p8", "pkcs8", "asc", "gpg", "pgp", "kdbx", "ovpn");

    /** Começos de nome de arquivos de segredo. */
    static final Set<String> PREFIXOS_DE_SEGREDO = Set.of(".env", "id_rsa", "id_dsa", "id_ecdsa", "id_ed25519",
            "credentials", ".git-credentials");

    /** Nomes inteiros de arquivos que guardam senhas ou tokens. */
    static final Set<String> NOMES_DE_SEGREDO = Set.of(".netrc", "_netrc", ".pgpass", ".npmrc", ".pypirc",
            ".htpasswd", ".dockercfg");

    private TiposDeArquivo() {
    }

    /** Se a extensão do nome é de um arquivo binário conhecido (sem diferença de maiúsculas). */
    public static boolean binarioPelaExtensao(String nome) {
        return BINARIAS.contains(extensao(nome));
    }

    /** Se o começo do conteúdo tem o byte nulo: um binário, mesmo com extensão de texto. */
    public static boolean binarioPeloConteudo(byte[] conteudo) {
        int fim = Math.min(conteudo.length, AMOSTRA);
        for (int i = 0; i < fim; i++) {
            if (conteudo[i] == 0) {
                return true;
            }
        }
        return false;
    }

    /** Se o nome é de um arquivo de segredo: .env*, chaves, certificados, credenciais. */
    public static boolean segredo(String nome) {
        String n = nome.toLowerCase(Locale.ROOT);
        return NOMES_DE_SEGREDO.contains(n) || EXTENSOES_DE_SEGREDO.contains(extensao(n))
                || PREFIXOS_DE_SEGREDO.stream().anyMatch(n::startsWith);
    }

    private static String extensao(String nome) {
        int ponto = nome.lastIndexOf('.');
        return ponto <= 0 ? "" : nome.substring(ponto + 1).toLowerCase(Locale.ROOT);
    }
}
