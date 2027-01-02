package com.geomis.evolucao;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * O core: arquivos sensíveis (REGRAS.md, 18.3). A lista vem de {@code evolucao/core-paths.txt}.
 * Pelo Evoluções o agente pode alterá-los, a pedido do admin: na aprovação o painel lista esses arquivos e o admin
 * confirma ({@link #coreFiles}). O que continua bloqueado ({@link #violations}, regra
 * fixa aqui) é alterar, apagar ou renomear migração existente (quebraria o Flyway da produção) e levar arquivo de
 * .referencias/ no PR.
 */
public final class CorePaths {
    static final String MIGRATIONS = "backend/src/main/resources/db/migration/";
    /** Arquivos de sites entregues ao agente só para consulta (REGRAS.md 18.2): nunca entram no repositório. */
    static final String REFERENCIAS = ".referencias/";
    private static final String RESOURCE = "/evolucao/core-paths.txt";

    /** Um arquivo do PR, como a API do GitHub devolve (status: added, modified, removed, renamed…). */
    public record Change(String path, String status, String previousPath) {
        public Change(String path, String status) { this(path, status, null); }
    }

    private final List<Pattern> patterns;

    CorePaths(List<String> rules) {
        List<Pattern> list = new ArrayList<>();
        for (String raw : rules) {
            String r = raw.strip();
            if (r.isEmpty() || r.startsWith("#")) continue;
            list.add(glob(r));
        }
        if (list.isEmpty()) throw new IllegalStateException("Lista do core vazia.");
        this.patterns = List.copyOf(list);
    }

    /** A lista empacotada com o backend (a da versão em produção). */
    public static CorePaths load() {
        try (InputStream in = CorePaths.class.getResourceAsStream(RESOURCE)) {
            if (in == null) throw new IllegalStateException("Lista do core ausente: " + RESOURCE);
            return new CorePaths(new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public boolean isCore(String path) {
        String p = normalize(path);
        for (Pattern pt : patterns) if (pt.matcher(p).matches()) return true;
        return false;
    }

    /** Arquivos do core no PR (renomear conta pelos dois nomes). O admin confirma antes de aprovar. */
    public List<String> coreFiles(List<Change> changes) {
        List<String> out = new ArrayList<>();
        for (Change c : changes) {
            String path = normalize(c.path());
            String prev = c.previousPath() == null ? null : normalize(c.previousPath());
            if (isCore(path) || (prev != null && isCore(prev))) out.add(prev != null && !prev.equals(path) ? prev + " -> " + path : path);
        }
        return out;
    }

    /** Os motivos de recusa (migração existente e .referencias/), um por arquivo; vazio = pode aprovar. */
    public List<String> violations(List<Change> changes) {
        List<String> out = new ArrayList<>();
        for (Change c : changes) {
            String path = normalize(c.path());
            String prev = c.previousPath() == null ? null : normalize(c.previousPath());
            String status = c.status() == null ? "" : c.status().toLowerCase();
            if (!status.equals("removed") && path.toLowerCase().startsWith(REFERENCIAS)) {
                out.add(path + ": arquivo de referência não pode entrar no código");
                continue;
            }
            if (!status.equals("added") && (path.startsWith(MIGRATIONS) || (prev != null && prev.startsWith(MIGRATIONS)))) {
                out.add(path + ": migração existente não pode ser alterada, apagada ou renomeada (crie uma nova)");
            }
        }
        return out;
    }

    static String normalize(String path) {
        String p = path == null ? "" : path.replace('\\', '/').strip();
        while (p.startsWith("./") || p.startsWith("/")) p = p.substring(p.startsWith("./") ? 2 : 1);
        return p;
    }

    /** "**" = qualquer coisa (inclusive "/"); "*" e "?" ficam dentro de um nome. Sem diferença de maiúsculas. */
    static Pattern glob(String rule) {
        StringBuilder re = new StringBuilder();
        String r = normalize(rule);
        for (int i = 0; i < r.length(); i++) {
            char ch = r.charAt(i);
            if (ch == '*') {
                if (i + 1 < r.length() && r.charAt(i + 1) == '*') {
                    i++;
                    if (i + 1 < r.length() && r.charAt(i + 1) == '/') { i++; re.append("(?:.*/)?"); }
                    else re.append(".*");
                } else {
                    re.append("[^/]*");
                }
            } else if (ch == '?') {
                re.append("[^/]");
            } else {
                re.append(Pattern.quote(String.valueOf(ch)));
            }
        }
        return Pattern.compile(re.toString(), Pattern.CASE_INSENSITIVE);
    }
}
