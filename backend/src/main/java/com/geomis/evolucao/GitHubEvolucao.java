package com.geomis.evolucao;

import com.geomis.tools.MiniJson;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * O que a evolução de código precisa do GitHub: disparar workflows, ler o resultado de uma execução,
 * abrir/fechar/aprovar o PR e apagar a branch. Só fala com api.github.com (e, para baixar um artefato,
 * com o endereço temporário para onde a API redireciona, sem o token).
 */
public class GitHubEvolucao {
    private static final Pattern REPO = Pattern.compile("^[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}$");
    static final Pattern BRANCH = Pattern.compile("^agente/[a-z0-9][a-z0-9-]{2,70}$");
    static final Pattern BRANCH_REFERENCIAS = Pattern.compile("^referencias/[0-9a-f-]{36}-[0-9]{1,4}$");
    private static final String API = "https://api.github.com";
    private static final int MAX_ARTIFACT_BYTES = 2_000_000;

    public record Run(long id, String status, String conclusion, String url, String headSha) {
        public boolean completed() { return "completed".equals(status); }
        public boolean success() { return "success".equals(conclusion); }
    }

    public record Pr(int number, String url, String state, boolean merged, String headSha) {}

    private final String token;
    private final String repo;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();

    public GitHubEvolucao(String token, String repo) {
        this.token = token == null ? "" : token.trim();
        this.repo = repo == null ? "" : repo.trim();
        if (!this.repo.isEmpty() && !REPO.matcher(this.repo).matches()) throw new IllegalStateException("GITHUB_REPO inválido (dono/repo).");
    }

    // ---------- workflows ----------

    /** Dispara o workflow na main. Devolve o id da execução quando o GitHub informa (senão null). */
    public Long dispatch(String workflow, Map<String, String> inputs) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ref", "main");
        body.put("inputs", inputs);
        body.put("return_run_details", true);
        HttpResponse<String> r = send("POST", "/repos/" + repo + "/actions/workflows/" + workflow + "/dispatches", MiniJson.stringify(body));
        if (r.statusCode() == 204) return null;
        check(r, "disparar " + workflow);
        Object id = MiniJson.parseObject(r.body()).get("workflow_run_id");
        return id instanceof Number n ? n.longValue() : null;
    }

    /** Procura a execução pelo título (run-name do workflow). */
    public Run findRun(String workflow, String title) throws IOException {
        Map<String, Object> page = get("/repos/" + repo + "/actions/workflows/" + workflow + "/runs?event=workflow_dispatch&per_page=30");
        if (page.get("workflow_runs") instanceof List<?> runs) {
            for (Object o : runs) {
                if (o instanceof Map<?, ?> m && title.equals(m.get("display_title"))) return toRun(m);
            }
        }
        return null;
    }

    public Run run(long id) throws IOException {
        return toRun(get("/repos/" + repo + "/actions/runs/" + id));
    }

    public void cancel(long runId) throws IOException {
        HttpResponse<String> r = send("POST", "/repos/" + repo + "/actions/runs/" + runId + "/cancel", "{}");
        if (r.statusCode() != 202 && r.statusCode() != 409) check(r, "cancelar a execução");
    }

    /** Nomes dos jobs que falharam (para explicar o erro no painel). */
    public List<String> failedJobs(long runId) throws IOException {
        Map<String, Object> page = get("/repos/" + repo + "/actions/runs/" + runId + "/jobs?per_page=50");
        List<String> out = new ArrayList<>();
        if (page.get("jobs") instanceof List<?> jobs) {
            for (Object o : jobs) {
                if (o instanceof Map<?, ?> m && "failure".equals(m.get("conclusion")) && m.get("name") instanceof String n) out.add(n);
            }
        }
        return out;
    }

    /** Conteúdo de um arquivo de texto dentro de um artefato da execução (null se não existir). */
    public String artifactText(long runId, String artifact, String file) throws IOException {
        Map<String, Object> page = get("/repos/" + repo + "/actions/runs/" + runId + "/artifacts?per_page=50");
        String url = null;
        if (page.get("artifacts") instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m && artifact.equals(m.get("name")) && !Boolean.TRUE.equals(m.get("expired"))) {
                    url = (String) m.get("archive_download_url");
                }
            }
        }
        if (url == null || !url.startsWith(API + "/")) return null;
        HttpResponse<String> redirect = send("GET", url.substring(API.length()), null);
        if (redirect.statusCode() != 302) { check(redirect, "baixar o artefato"); return null; }
        String location = redirect.headers().firstValue("Location").orElse("");
        if (!location.startsWith("https://")) return null;
        HttpResponse<byte[]> zip;
        try {
            zip = http.send(HttpRequest.newBuilder(URI.create(location)).timeout(Duration.ofSeconds(30)).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrompido");
        }
        if (zip.statusCode() != 200 || zip.body().length > MAX_ARTIFACT_BYTES) return null;
        return unzipText(zip.body(), file);
    }

    static String unzipText(byte[] zip, String file) throws IOException {
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                if (!e.isDirectory() && e.getName().equals(file)) {
                    byte[] data = in.readNBytes(MAX_ARTIFACT_BYTES);
                    return new String(data, StandardCharsets.UTF_8);
                }
            }
        }
        return null;
    }

    /** Commit mais recente da main que já tem imagens publicadas (execução de "images" com sucesso), exceto o informado. */
    public String lastDeployedBefore(String exceptSha) throws IOException {
        Map<String, Object> page = get("/repos/" + repo + "/actions/workflows/images.yml/runs?branch=main&status=success&per_page=30");
        if (page.get("workflow_runs") instanceof List<?> runs) {
            for (Object o : runs) {
                if (o instanceof Map<?, ?> m && m.get("head_sha") instanceof String sha && !sha.equals(exceptSha)) return sha;
            }
        }
        return null;
    }

    // ---------- branch e PR ----------

    public boolean branchExists(String branch) throws IOException {
        requireBranch(branch);
        HttpResponse<String> r = send("GET", "/repos/" + repo + "/git/ref/heads/" + branch, null);
        if (r.statusCode() == 404) return false;
        check(r, "consultar a branch");
        return true;
    }

    public void deleteBranch(String branch) throws IOException {
        requireBranch(branch); // nunca apaga main nem outra branch fora de agente/*
        HttpResponse<String> r = send("DELETE", "/repos/" + repo + "/git/refs/heads/" + branch, null);
        if (r.statusCode() != 204 && r.statusCode() != 404 && r.statusCode() != 422) check(r, "apagar a branch");
    }

    // ---------- referências de sites (branch temporária) ----------

    /**
     * Commit sem pai, só com os arquivos dados, numa branch referencias/* (REGRAS.md 18.2). Devolve o sha.
     * Não tem código nem histórico, e nenhum workflow dispara com ela.
     */
    public String publicarReferencias(String branch, Map<String, String> arquivos) throws IOException {
        apagarReferencias(branch); // sobra de uma tentativa anterior da mesma rodada
        List<Map<String, Object>> tree = new ArrayList<>();
        arquivos.forEach((path, content) -> {
            if (!path.startsWith(CorePaths.REFERENCIAS) || path.contains("..")) throw new IllegalArgumentException("Caminho fora de .referencias/");
            tree.add(Map.of("path", path, "mode", "100644", "type", "blob", "content", content));
        });
        Object treeSha = post("/repos/" + repo + "/git/trees", Map.of("tree", tree), "POST").get("sha");
        Object commit = post("/repos/" + repo + "/git/commits",
                Map.of("message", "referencias do pedido (temporario)", "tree", treeSha, "parents", List.of()), "POST").get("sha");
        if (!(commit instanceof String sha) || !sha.matches("^[0-9a-f]{40}$")) throw new IOException("GitHub não devolveu o commit das referências.");
        post("/repos/" + repo + "/git/refs", Map.of("ref", "refs/heads/" + branch, "sha", sha), "POST");
        return sha;
    }

    public void apagarReferencias(String branch) throws IOException {
        if (branch == null || !BRANCH_REFERENCIAS.matcher(branch).matches()) throw new IllegalArgumentException("Branch fora de referencias/*");
        HttpResponse<String> r = send("DELETE", "/repos/" + repo + "/git/refs/heads/" + branch, null);
        if (r.statusCode() != 204 && r.statusCode() != 404 && r.statusCode() != 422) check(r, "apagar as referências");
    }

    public Pr findOpenPr(String branch) throws IOException {
        requireBranch(branch);
        String owner = repo.substring(0, repo.indexOf('/'));
        String head = URLEncoder.encode(owner + ":" + branch, StandardCharsets.UTF_8);
        HttpResponse<String> r = send("GET", "/repos/" + repo + "/pulls?state=open&base=main&head=" + head, null);
        check(r, "consultar o PR");
        Object list = MiniJson.parse(r.body());
        if (list instanceof List<?> l && !l.isEmpty() && l.get(0) instanceof Map<?, ?> m) return toPr(m);
        return null;
    }

    public Pr pr(int number) throws IOException {
        return toPr(get("/repos/" + repo + "/pulls/" + number));
    }

    public Pr openPr(String branch, String title, String body) throws IOException {
        requireBranch(branch);
        Map<String, Object> pr = post("/repos/" + repo + "/pulls",
                Map.of("title", title, "head", branch, "base", "main", "body", body), "POST");
        return toPr(pr);
    }

    /** Arquivos do PR, como a API devolve (até 3.000, o limite do GitHub). */
    public List<CorePaths.Change> prFiles(int number) throws IOException {
        List<CorePaths.Change> out = new ArrayList<>();
        for (int page = 1; page <= 30; page++) {
            HttpResponse<String> r = send("GET", "/repos/" + repo + "/pulls/" + number + "/files?per_page=100&page=" + page, null);
            check(r, "listar os arquivos do PR");
            Object list = MiniJson.parse(r.body());
            if (!(list instanceof List<?> l) || l.isEmpty()) break;
            for (Object o : l) {
                if (o instanceof Map<?, ?> m) {
                    out.add(new CorePaths.Change((String) m.get("filename"), (String) m.get("status"),
                            m.get("previous_filename") instanceof String p ? p : null));
                }
            }
            if (l.size() < 100) break;
        }
        return out;
    }

    /** Texto de um arquivo do repositório num commit (null se não existir ou for grande demais). Só caminho simples. */
    public String fileText(String path, String ref) throws IOException {
        if (path == null || !path.matches("^[A-Za-z0-9_./-]{1,200}$") || path.contains("..")) throw new IllegalArgumentException("Caminho inválido");
        if (ref == null || !ref.matches("^[0-9a-f]{7,64}$")) throw new IllegalArgumentException("Commit inválido");
        HttpResponse<String> r = send("GET", "/repos/" + repo + "/contents/" + path + "?ref=" + ref, null);
        if (r.statusCode() == 404) return null;
        check(r, "ler " + path);
        Map<String, Object> m = MiniJson.parseObject(r.body());
        if (!(m.get("content") instanceof String c) || !"base64".equals(m.get("encoding"))) return null;
        byte[] data = java.util.Base64.getMimeDecoder().decode(c);
        return data.length > 20_000 ? null : new String(data, StandardCharsets.UTF_8);
    }

    /** Squash merge, só se a cabeça do PR ainda for exatamente o commit testado. Devolve o sha do merge. */
    public String merge(int number, String expectedHeadSha, String title) throws IOException {
        Map<String, Object> r = post("/repos/" + repo + "/pulls/" + number + "/merge",
                Map.of("merge_method", "squash", "sha", expectedHeadSha, "commit_title", title), "PUT");
        return (String) r.get("sha");
    }

    public void closePr(int number) throws IOException {
        post("/repos/" + repo + "/pulls/" + number, Map.of("state", "closed"), "PATCH");
    }

    // ---------- HTTP ----------

    private static void requireBranch(String branch) {
        if (branch == null || !BRANCH.matcher(branch).matches()) throw new IllegalArgumentException("Branch fora de agente/*: " + branch);
    }

    private static Run toRun(Map<?, ?> m) {
        return new Run(((Number) m.get("id")).longValue(), (String) m.get("status"), (String) m.get("conclusion"),
                (String) m.get("html_url"), (String) m.get("head_sha"));
    }

    private static Pr toPr(Map<?, ?> m) {
        String sha = m.get("head") instanceof Map<?, ?> h ? (String) h.get("sha") : null;
        return new Pr(((Number) m.get("number")).intValue(), (String) m.get("html_url"), (String) m.get("state"),
                Boolean.TRUE.equals(m.get("merged")), sha);
    }

    private Map<String, Object> get(String path) throws IOException {
        HttpResponse<String> r = send("GET", path, null);
        check(r, "consultar o GitHub");
        return MiniJson.parseObject(r.body());
    }

    private Map<String, Object> post(String path, Object body, String method) throws IOException {
        HttpResponse<String> r = send(method, path, MiniJson.stringify(body));
        check(r, "falar com o GitHub");
        return r.body().isBlank() ? Map.of() : MiniJson.parseObject(r.body());
    }

    private static void check(HttpResponse<String> r, String what) throws IOException {
        if (r.statusCode() >= 200 && r.statusCode() < 300) return;
        String detail = "";
        try {
            Object msg = MiniJson.parseObject(r.body()).get("message");
            if (msg instanceof String s) detail = ": " + s.substring(0, Math.min(s.length(), 200));
        } catch (RuntimeException ignored) { }
        throw new IOException("GitHub recusou " + what + " (" + r.statusCode() + detail + ")");
    }

    private HttpResponse<String> send(String method, String path, String json) throws IOException {
        if (token.isEmpty() || repo.isEmpty()) throw new IOException("Evolução de código não configurada (EVOLUCAO_GITHUB_TOKEN/GITHUB_REPO).");
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(API + path))
                .timeout(Duration.ofSeconds(path.endsWith("/git/trees") ? 180 : 30)) // até 8 MB de referências
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "geomis-agent");
        if (json == null) b.method(method, HttpRequest.BodyPublishers.noBody());
        else b.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(json));
        try {
            return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrompido");
        }
    }
}
