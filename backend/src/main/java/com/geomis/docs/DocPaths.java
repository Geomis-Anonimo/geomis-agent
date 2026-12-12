package com.geomis.docs;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Caminhos dos Documentos: relativos, sem "..", sem caracteres estranhos, só extensões de texto. */
public final class DocPaths {
    private DocPaths() {}

    public static final int MAX_DEPTH = 12;
    public static final int MAX_FILE_BYTES = 1_000_000;
    /** Só texto. ".env" fica de fora de propósito: costuma guardar segredos. */
    public static final Set<String> TEXT_EXT = Set.of("md", "markdown", "txt", "log", "csv", "tsv", "vtt", "srt",
            "json", "jsonc", "yaml", "yml", "toml", "ini", "conf", "cfg", "properties", "xml", "svg",
            "html", "htm", "vue", "css", "scss", "sass", "less",
            "js", "mjs", "cjs", "jsx", "ts", "tsx", "java", "kt", "kts", "gradle", "groovy", "scala",
            "cs", "go", "rs", "c", "h", "cpp", "hpp", "cc", "swift", "dart", "php", "py", "rb", "lua", "r",
            "sh", "bash", "zsh", "ps1", "bat", "cmd", "sql", "graphql", "gql", "proto", "tf",
            "diff", "patch", "gitignore", "editorconfig");
    private static final Pattern SEGMENT = Pattern.compile("^[^/\\\\:*?\"<>|\\x00-\\x1f]{1,120}$");

    /** Normaliza e valida. Lança IllegalArgumentException com a mensagem para o usuário. */
    public static String normalize(String raw) {
        if (raw == null) throw new IllegalArgumentException("Caminho vazio.");
        String p = raw.replace('\\', '/').trim();
        while (p.startsWith("./")) p = p.substring(2);
        p = p.replaceAll("/{2,}", "/").replaceAll("^/+|/+$", "");
        if (p.isEmpty() || p.length() > 500) throw new IllegalArgumentException("Caminho inválido.");
        String[] parts = p.split("/");
        if (parts.length > MAX_DEPTH) throw new IllegalArgumentException("Pasta profunda demais.");
        for (String s : parts) {
            if (s.equals(".") || s.equals("..") || !SEGMENT.matcher(s).matches() || s.endsWith(" ") || s.endsWith(".")) {
                throw new IllegalArgumentException("Nome inválido no caminho: \"" + s + "\".");
            }
        }
        return p;
    }

    public static boolean isTextFile(String path) {
        String name = path.substring(path.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        if (name.equals("readme") || name.equals("license") || name.equals("dockerfile")) return true;
        int dot = name.indexOf('.');
        if (dot < 0) return false;
        String ext = name.substring(name.lastIndexOf('.') + 1);
        return TEXT_EXT.contains(ext) || name.endsWith(".env.example");
    }

    public static String parent(String path) {
        int i = path.lastIndexOf('/');
        return i < 0 ? "" : path.substring(0, i);
    }

    /** Pastas que precisam existir para o arquivo: a/b/c.md -> a, a/b. */
    public static java.util.List<String> ancestors(String path) {
        java.util.List<String> out = new java.util.ArrayList<>();
        String[] parts = path.split("/");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length - 1; i++) {
            if (i > 0) sb.append('/');
            sb.append(parts[i]);
            out.add(sb.toString());
        }
        return out;
    }
}
