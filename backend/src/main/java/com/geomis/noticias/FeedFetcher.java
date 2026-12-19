package com.geomis.noticias;

import com.geomis.tools.UrlGuard;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.zip.GZIPInputStream;

/**
 * Baixa um feed com as travas da REGRAS.md 23.3: só http/https, IP conferido depois do DNS e a cada redirecionamento
 * (máx. 5), 15 s por fonte (somando redirecionamentos), 3 MB por feed, User-Agent próprio. 403 e 429 não tentam de novo.
 * A rede fica atrás de {@link Transporte} para os testes simularem servidores sem abrir socket.
 */
public class FeedFetcher {
    public static final String USER_AGENT = "GeomisNoticias/1.0";
    public static final int MAX_REDIRECTS = 5;
    public static final int MAX_BYTES = 3 * 1024 * 1024;
    public static final Duration TIMEOUT = Duration.ofSeconds(15);

    public enum Estado { OK, BLOQUEADO, LIMITADO, ERRO }

    /** Resultado: corpo só quando OK; {@code mensagem} é o motivo mostrado ao admin (sem segredo, sem URL completa). */
    public record Resultado(Estado estado, byte[] corpo, String mensagem) {
        static Resultado erro(String m) { return new Resultado(Estado.ERRO, null, m); }
    }

    /** Resposta crua de um GET (sem seguir redirecionamento). */
    public record Resposta(int status, String location, String encoding, long tamanho, InputStream corpo) {}

    public interface Transporte {
        Resposta get(URI uri, String userAgent, Duration timeout) throws IOException, InterruptedException;
    }

    private final Transporte transporte;
    private final UrlGuard.Resolver resolver;
    private final Duration limite;
    private final ExecutorService executor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "noticias-busca");
        t.setDaemon(true);
        return t;
    });

    public FeedFetcher(Transporte transporte, UrlGuard.Resolver resolver, Duration limite) {
        this.transporte = transporte;
        this.resolver = resolver;
        this.limite = limite;
    }

    public static FeedFetcher padrao() {
        return new FeedFetcher(new HttpTransporte(), UrlGuard.DNS, TIMEOUT);
    }

    /** Nunca lança: qualquer falha vira {@link Resultado}. Uma fonte com problema não derruba as outras. */
    public Resultado buscar(String url) {
        Future<Resultado> f = executor.submit(() -> baixar(url));
        try {
            return f.get(limite.toMillis() + 500, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            f.cancel(true);
            return Resultado.erro("Fora do ar: sem resposta em " + limite.toSeconds() + " s.");
        } catch (InterruptedException e) {
            f.cancel(true);
            Thread.currentThread().interrupt();
            return Resultado.erro("Busca interrompida.");
        } catch (ExecutionException e) {
            return Resultado.erro("Falha ao buscar o feed.");
        }
    }

    private Resultado baixar(String url) {
        Instant fim = Instant.now().plus(limite);
        URI atual;
        try {
            atual = FeedGuard.verificar(url, resolver);
        } catch (IllegalArgumentException e) {
            return Resultado.erro(e.getMessage());
        }
        try {
            for (int salto = 0; ; salto++) {
                Duration resta = Duration.between(Instant.now(), fim);
                if (resta.isNegative() || resta.isZero()) return Resultado.erro("Fora do ar: sem resposta em " + limite.toSeconds() + " s.");
                Resposta r = transporte.get(atual, USER_AGENT, resta);
                try {
                    int s = r.status();
                    if (s >= 300 && s < 400 && s != 304) {
                        if (salto >= MAX_REDIRECTS) return Resultado.erro("Redirecionamentos demais (máximo " + MAX_REDIRECTS + ").");
                        if (r.location() == null || r.location().isBlank()) return Resultado.erro("Redirecionamento sem destino.");
                        try {
                            // O destino também passa pela checagem de IP (proteção contra SSRF por redirecionamento)
                            atual = FeedGuard.verificar(atual.resolve(r.location().trim()).toString(), resolver);
                        } catch (IllegalArgumentException | IllegalStateException e) {
                            return Resultado.erro("Redirecionamento recusado: " + e.getMessage());
                        }
                        continue;
                    }
                    if (s == 403) return new Resultado(Estado.BLOQUEADO, null, "Bloqueado pelo site (HTTP 403).");
                    if (s == 429) return new Resultado(Estado.LIMITADO, null, "Site pediu para esperar (HTTP 429).");
                    if (s < 200 || s >= 300) return Resultado.erro("O site respondeu HTTP " + s + ".");
                    if (r.tamanho() > MAX_BYTES) return Resultado.erro("Feed maior que 3 MB.");
                    return lerCorpo(r, fim);
                } finally {
                    try { r.corpo().close(); } catch (IOException ignorado) { /* nada a fazer */ }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Resultado.erro("Busca interrompida.");
        } catch (IOException e) {
            return Resultado.erro("Fora do ar: não consegui conectar ao site.");
        } catch (RuntimeException e) {
            return Resultado.erro("Falha ao buscar o feed.");
        }
    }

    private static Resultado lerCorpo(Resposta r, Instant fim) throws IOException {
        InputStream in = r.corpo();
        if (r.encoding() != null && r.encoding().toLowerCase().contains("gzip")) in = new GZIPInputStream(in);
        ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024);
        byte[] buf = new byte[16 * 1024];
        int n;
        // O limite vale para o que sai da descompressão: um gzip pequeno não vira bomba na memória
        while ((n = in.read(buf)) != -1) {
            if (out.size() + n > MAX_BYTES) return Resultado.erro("Feed maior que 3 MB.");
            out.write(buf, 0, n);
            if (Instant.now().isAfter(fim)) return Resultado.erro("Fora do ar: a resposta demorou demais.");
        }
        return new Resultado(Estado.OK, out.toByteArray(), null);
    }

    /** Transporte real: não segue redirecionamento sozinho (quem decide é o {@link FeedFetcher}, com a checagem de IP). */
    static final class HttpTransporte implements Transporte {
        private final HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();

        @Override
        public Resposta get(URI uri, String userAgent, Duration timeout) throws IOException, InterruptedException {
            HttpRequest req = HttpRequest.newBuilder(uri)
                    .timeout(timeout)
                    .header("User-Agent", userAgent)
                    .header("Accept", "application/rss+xml, application/atom+xml, application/xml;q=0.9, text/xml;q=0.8, */*;q=0.5")
                    .header("Accept-Encoding", "gzip")
                    .GET().build();
            HttpResponse<InputStream> res = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
            long len = res.headers().firstValueAsLong("Content-Length").orElse(-1);
            return new Resposta(res.statusCode(), res.headers().firstValue("Location").orElse(null),
                    res.headers().firstValue("Content-Encoding").orElse(null), len, res.body());
        }
    }

}
