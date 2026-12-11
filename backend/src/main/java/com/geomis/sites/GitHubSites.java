package com.geomis.sites;

import com.geomis.tools.MiniJson;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Versiona os sites no próprio monorepo, numa branch separada (padrão "sites"), em sites/<slug>/.
 * Um commit por "salvar versão". A branch main nunca é tocada: proteja-a no GitHub e o token
 * do Geomis não consegue alterar o código do sistema.
 * Usa a Git Data API (um commit com vários arquivos). Só fala com api.github.com.
 */
public class GitHubSites {
    private static final Pattern REPO = Pattern.compile("^[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}$");
    private static final Pattern BRANCH = Pattern.compile("^[A-Za-z0-9._/-]{1,100}$");
    private static final String API = "https://api.github.com";

    private final String token;
    private final String repo;
    private final String branch;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();

    public GitHubSites(String token, String repo, String branch) {
        this.token = token == null ? "" : token.trim();
        this.repo = repo == null ? "" : repo.trim();
        this.branch = branch == null || branch.isBlank() ? "sites" : branch.trim();
        if (configured() && (!REPO.matcher(this.repo).matches() || !BRANCH.matcher(this.branch).matches()
                || this.branch.equals("main") || this.branch.equals("master"))) {
            throw new IllegalStateException("GITHUB_REPO (dono/repo) ou GITHUB_SITES_BRANCH inválido (não use main/master).");
        }
    }

    public boolean configured() {
        return !token.isEmpty() && !repo.isEmpty();
    }

    public String branch() { return branch; }
    public String repo() { return repo; }

    /** Grava o estado atual do site na branch. Devolve o sha do commit (ou o atual, se nada mudou). */
    @SuppressWarnings("unchecked")
    public String sync(String slug, Map<String, String> files, String message) throws IOException {
        String headSha = headOrCreate();
        Map<String, Object> commit = get("/repos/" + repo + "/git/commits/" + headSha);
        String baseTree = (String) ((Map<String, Object>) commit.get("tree")).get("sha");
        Map<String, Object> tree = get("/repos/" + repo + "/git/trees/" + baseTree + "?recursive=1");
        Set<String> existing = new HashSet<>();
        if (tree.get("tree") instanceof List<?> l) {
            for (Object o : l) {
                if (o instanceof Map<?, ?> m && "blob".equals(m.get("type")) && m.get("path") instanceof String p) existing.add(p);
            }
        }
        List<Map<String, Object>> entries = treeEntries(slug, files, existing);
        if (entries.isEmpty()) return headSha;
        Map<String, Object> newTree = post("/repos/" + repo + "/git/trees", Map.of("base_tree", baseTree, "tree", entries), "POST");
        String treeSha = (String) newTree.get("sha");
        if (treeSha.equals(baseTree)) return headSha;
        Map<String, Object> newCommit = post("/repos/" + repo + "/git/commits",
                Map.of("message", message, "tree", treeSha, "parents", List.of(headSha)), "POST");
        String sha = (String) newCommit.get("sha");
        post("/repos/" + repo + "/git/refs/heads/" + branch, Map.of("sha", sha, "force", false), "PATCH");
        return sha;
    }

    /** Entradas da árvore: cria/atualiza os arquivos atuais e apaga os que sumiram de sites/<slug>/. */
    static List<Map<String, Object>> treeEntries(String slug, Map<String, String> files, Set<String> existing) {
        String prefix = "sites/" + slug + "/";
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, String> f : new TreeMap<>(files).entrySet()) {
            out.add(Map.of("path", prefix + f.getKey(), "mode", "100644", "type", "blob", "content", f.getValue()));
        }
        for (String p : new TreeSet<>(existing)) {
            if (p.startsWith(prefix) && !files.containsKey(p.substring(prefix.length()))) {
                Map<String, Object> del = new LinkedHashMap<>();
                del.put("path", p);
                del.put("mode", "100644");
                del.put("type", "blob");
                del.put("sha", null); // sha nulo = apagar
                out.add(del);
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private String headOrCreate() throws IOException {
        HttpResponse<String> r = send("GET", "/repos/" + repo + "/git/ref/heads/" + branch, null);
        if (r.statusCode() == 200) {
            return (String) ((Map<String, Object>) MiniJson.parseObject(r.body()).get("object")).get("sha");
        }
        if (r.statusCode() != 404) throw new IOException("GitHub respondeu " + r.statusCode());
        String def = (String) get("/repos/" + repo).get("default_branch");
        Map<String, Object> ref = get("/repos/" + repo + "/git/ref/heads/" + def);
        String sha = (String) ((Map<String, Object>) ref.get("object")).get("sha");
        post("/repos/" + repo + "/git/refs", Map.of("ref", "refs/heads/" + branch, "sha", sha), "POST");
        return sha;
    }

    private Map<String, Object> get(String path) throws IOException {
        HttpResponse<String> r = send("GET", path, null);
        if (r.statusCode() != 200) throw new IOException("GitHub respondeu " + r.statusCode());
        return MiniJson.parseObject(r.body());
    }

    private Map<String, Object> post(String path, Object body, String method) throws IOException {
        HttpResponse<String> r = send(method, path, MiniJson.stringify(body));
        if (r.statusCode() < 200 || r.statusCode() >= 300) throw new IOException("GitHub respondeu " + r.statusCode());
        return MiniJson.parseObject(r.body());
    }

    private HttpResponse<String> send(String method, String path, String json) throws IOException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(API + path))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "geomis-agent");
        if (json == null) b.GET();
        else b.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(json));
        try {
            HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            if (r.body() != null && r.body().length() > 20_000_000) throw new IOException("Resposta grande demais");
            return r;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrompido");
        }
    }
}
