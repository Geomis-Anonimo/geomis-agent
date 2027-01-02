package com.geomis.financas;

import com.geomis.common.Json;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cliente da API da Pluggy (REGRAS.md 26), só leitura. O endereço é fixo. A apiKey fica só em memória (~2 h),
 * é renovada quando vence ou dá 401. 429 respeita o Retry-After. Nada de corpo, segredo ou chave em log ou erro.
 */
@Component
public class PluggyClient {
    static final String BASE = "https://api.pluggy.ai";
    public static final ZoneId FUSO = ZoneId.of("America/Sao_Paulo");
    /** A apiKey vale 2 h; renova um pouco antes. */
    static final Duration VALIDADE = Duration.ofMinutes(110);
    static final int TENTATIVAS_429 = 4;
    /** Limite da Pluggy: 360 chamadas por minuto. 200 ms entre chamadas = no máximo 300. */
    static final long INTERVALO_MS = 200;
    private static final int PAGINAS_MAX = 500;

    public record Credencial(String clientId, String clientSecret) {
        @Override
        public String toString() {
            return "Credencial[oculta]";
        }
    }

    public record Resposta(int status, String corpo, String retryAfter) {}

    /** Transporte HTTP (trocado nos testes). */
    public interface Transporte {
        Resposta enviar(String metodo, String caminho, Map<String, String> cabecalhos, String corpo) throws IOException, InterruptedException;
    }

    public interface Espera {
        void dormir(long ms) throws InterruptedException;
    }

    public record Conta(String id, String nome, String tipo, String subtipo, String numero, long saldoCents,
                        long bloqueadoCents, LocalDate fechaEm, LocalDate venceEm) {}

    public record Transacao(String id, LocalDate data, Instant momento, String descricao, long valorCents, String sentido,
                            String status, String categoria, String faturaRef, Integer parcela, Integer parcelas) {}

    public record Fatura(String id, LocalDate vencimento, long totalCents, Long minimoCents) {}

    public record Investimento(String id, String nome, String tipo, String subtipo, long brutoCents, long liquidoCents,
                               LocalDate vencimento) {}

    private record Chave(String clientId, String apiKey, Instant vence) {}

    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    private final Transporte transporte;
    private final Espera espera;
    private final Clock clock;
    private final Map<String, Chave> chaves = new ConcurrentHashMap<>();
    private long proxima;

    @Autowired
    public PluggyClient() {
        this(http(), Thread::sleep, Clock.systemUTC());
    }

    PluggyClient(Transporte transporte, Espera espera, Clock clock) {
        this.transporte = transporte;
        this.espera = espera;
        this.clock = clock;
    }

    private static Transporte http() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        return (metodo, caminho, cabecalhos, corpo) -> {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(BASE + caminho)).timeout(Duration.ofSeconds(30))
                    .method(metodo, corpo == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(corpo));
            cabecalhos.forEach(b::header);
            HttpResponse<String> r = client.send(b.build(), HttpResponse.BodyHandlers.ofString());
            return new Resposta(r.statusCode(), r.body(), r.headers().firstValue("Retry-After").orElse(null));
        };
    }

    /** Esquece a apiKey guardada deste usuário (credencial trocada ou apagada). */
    public void esquecer(String dono) {
        chaves.remove(dono);
    }

    /** POST /auth agora, ignorando o que está em memória ("Testar conexão"). */
    public void testar(String dono, Credencial cred) {
        chaves.remove(dono);
        apiKey(dono, cred);
    }

    public List<Conta> contas(String dono, Credencial cred, String itemId) {
        List<Conta> out = new ArrayList<>();
        for (Object o : paginas(dono, cred, "/accounts?itemId=" + itemId)) {
            String id = Json.str(o, "id");
            if (id == null) continue;
            long saldo = cents(Json.at(o, "balance"));
            long bloqueado = cents(Json.at(o, "blockedBalance"));
            Object fechamento = Json.at(o, "bankData", "closingBalance"); // saldo + bloqueado, quando o banco informa
            if (bloqueado == 0 && fechamento != null) bloqueado = Math.max(0, cents(fechamento) - saldo);
            String tipo = "CREDIT".equals(Json.str(o, "type")) ? "CREDIT" : "BANK";
            String nome = Json.str(o, "marketingName") != null ? Json.str(o, "marketingName") : Json.str(o, "name");
            out.add(new Conta(id, cortar(nome == null ? "Conta" : nome, 120), tipo, cortar(Json.str(o, "subtype"), 30),
                    mascarar(Json.str(o, "number")), saldo, bloqueado,
                    data(Json.str(o, "creditData", "balanceCloseDate")), data(Json.str(o, "creditData", "balanceDueDate"))));
        }
        return out;
    }

    /** GET /v2/transactions, seguindo o cursor até o fim. */
    public List<Transacao> transacoes(String dono, Credencial cred, String contaId, LocalDate desde) {
        String base = "/v2/transactions";
        String query = "?accountId=" + contaId + "&dateFrom=" + desde;
        List<Transacao> out = new ArrayList<>();
        Set<String> vistas = new HashSet<>();
        for (int i = 0; query != null && vistas.add(query); i++) {
            if (i >= PAGINAS_MAX) throw new PluggyException(0, "A Pluggy devolveu páginas demais de transações.");
            Object r = get(dono, cred, base + query);
            for (Object o : Json.list(r, "results")) {
                Transacao t = transacao(o);
                if (t != null && !t.data().isBefore(desde)) out.add(t);
            }
            String next = Json.str(r, "next");
            if (next == null || next.isBlank()) query = null;
            else if (next.matches("^\\?[A-Za-z0-9&=%._~+:/-]{1,2000}$")) query = next;
            else throw new PluggyException(0, "A Pluggy devolveu um cursor inesperado.");
        }
        return out;
    }

    private static Transacao transacao(Object o) {
        String id = Json.str(o, "id");
        String quando = Json.str(o, "date");
        LocalDate dia = data(quando);
        if (id == null || dia == null) return null;
        Object valor = Json.at(o, "amountInAccountCurrency") != null ? Json.at(o, "amountInAccountCurrency") : Json.at(o, "amount");
        long cents = cents(valor);
        String tipo = Json.str(o, "type");
        // Cartão: compra vem positiva e pagamento negativo; conta: saída negativa. Quem decide é o "type".
        String sentido = "CREDIT".equals(tipo) ? "ENTRADA" : "DEBIT".equals(tipo) ? "SAIDA" : cents >= 0 ? "ENTRADA" : "SAIDA";
        String desc = Json.str(o, "description");
        return new Transacao(id, dia, momento(quando), cortar(desc == null || desc.isBlank() ? "Sem descrição" : desc, 300),
                Math.abs(cents), sentido, "PENDING".equals(Json.str(o, "status")) ? "PENDENTE" : "LANCADA",
                cortar(Json.str(o, "category"), 120), cortar(Json.str(o, "creditCardMetadata", "billId"), 64),
                inteiro(Json.at(o, "creditCardMetadata", "installmentNumber")),
                inteiro(Json.at(o, "creditCardMetadata", "totalInstallments")));
    }

    public List<Fatura> faturas(String dono, Credencial cred, String contaId) {
        List<Fatura> out = new ArrayList<>();
        for (Object o : paginas(dono, cred, "/bills?accountId=" + contaId)) {
            String id = Json.str(o, "id");
            LocalDate vence = data(Json.str(o, "dueDate"));
            if (id == null || vence == null) continue;
            Object minimo = Json.at(o, "minimumPaymentAmount");
            out.add(new Fatura(id, vence, cents(Json.at(o, "totalAmount")), minimo == null ? null : cents(minimo)));
        }
        return out;
    }

    public List<Investimento> investimentos(String dono, Credencial cred, String itemId) {
        List<Investimento> out = new ArrayList<>();
        for (Object o : paginas(dono, cred, "/investments?itemId=" + itemId)) {
            String id = Json.str(o, "id");
            if (id == null || "TOTAL_WITHDRAWAL".equals(Json.str(o, "status"))) continue;
            long liquido = cents(Json.at(o, "balance"));
            Object bruto = Json.at(o, "amount");
            String nome = Json.str(o, "name");
            String tipo = Json.str(o, "type");
            out.add(new Investimento(id, cortar(nome == null ? "Investimento" : nome, 160), cortar(tipo == null ? "OTHER" : tipo, 30),
                    cortar(Json.str(o, "subtype"), 40), bruto == null ? liquido : cents(bruto), liquido, data(Json.str(o, "dueDate"))));
        }
        return out;
    }

    // ---------- HTTP ----------

    /** Listas paginadas por página ({page, totalPages, results}). */
    private List<Object> paginas(String dono, Credencial cred, String caminho) {
        List<Object> out = new ArrayList<>();
        for (int pagina = 1; pagina <= PAGINAS_MAX; pagina++) {
            Object r = get(dono, cred, caminho + (pagina == 1 ? "" : "&page=" + pagina));
            out.addAll(Json.list(r, "results"));
            Integer total = inteiro(Json.at(r, "totalPages"));
            if (total == null || pagina >= total) break;
        }
        return out;
    }

    private Object get(String dono, Credencial cred, String caminho) {
        Resposta r = enviar("GET", caminho, Map.of("X-API-KEY", apiKey(dono, cred)), null);
        if (r.status() == 401 || r.status() == 403) {
            chaves.remove(dono);
            r = enviar("GET", caminho, Map.of("X-API-KEY", apiKey(dono, cred)), null);
        }
        return ler(r);
    }

    private String apiKey(String dono, Credencial cred) {
        Chave c = chaves.get(dono);
        if (c != null && c.clientId().equals(cred.clientId()) && clock.instant().isBefore(c.vence())) return c.apiKey();
        String corpo = JSON.writeValueAsString(Map.of("clientId", cred.clientId(), "clientSecret", cred.clientSecret()));
        Resposta r = enviar("POST", "/auth", Map.of("Content-Type", "application/json"), corpo);
        if (r.status() == 400 || r.status() == 401 || r.status() == 403) {
            boolean vencido = r.corpo() != null && r.corpo().contains("CLIENT_SECRET_EXPIRED");
            throw new PluggyException(r.status(), vencido
                    ? "O Client Secret venceu. Crie um novo no Pluggy Passport e troque aqui."
                    : "A Pluggy recusou a credencial. Confira o Client ID e o Client Secret.");
        }
        String key = Json.str(ler(r), "apiKey");
        if (key == null || key.isBlank()) throw new PluggyException(r.status(), "A Pluggy não devolveu a chave de acesso.");
        chaves.put(dono, new Chave(cred.clientId(), key, clock.instant().plus(VALIDADE)));
        return key;
    }

    private Resposta enviar(String metodo, String caminho, Map<String, String> cabecalhos, String corpo) {
        try {
            for (int tentativa = 1; ; tentativa++) {
                ritmo();
                Resposta r = transporte.enviar(metodo, caminho, cabecalhos, corpo);
                if (r.status() != 429) return r;
                if (tentativa >= TENTATIVAS_429) {
                    throw new PluggyException(429, "A Pluggy limitou as chamadas. Tente de novo em alguns minutos.");
                }
                espera.dormir(esperaMs(r.retryAfter(), tentativa));
            }
        } catch (IOException e) {
            throw new PluggyException(0, "Não foi possível falar com a Pluggy agora.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PluggyException(0, "Sincronização interrompida.");
        }
    }

    /** Retry-After em segundos (ou 2, 4, 8...), no máximo 60 s. */
    static long esperaMs(String retryAfter, int tentativa) {
        long s = 1L << tentativa;
        try {
            if (retryAfter != null) s = Long.parseLong(retryAfter.trim());
        } catch (NumberFormatException e) {
            // cabeçalho em outro formato: usa o recuo crescente
        }
        return Math.min(60, Math.max(1, s)) * 1000;
    }

    private void ritmo() throws InterruptedException {
        long aguardar;
        synchronized (this) {
            long agora = System.currentTimeMillis();
            aguardar = Math.max(0, proxima - agora);
            proxima = Math.max(agora, proxima) + INTERVALO_MS;
        }
        if (aguardar > 0) Thread.sleep(aguardar);
    }

    private static Object ler(Resposta r) {
        if (r.status() / 100 != 2) {
            throw new PluggyException(r.status(), r.status() == 400 || r.status() == 404
                    ? "A Pluggy não encontrou esse item. Confira o itemId."
                    : "A Pluggy respondeu com erro (" + r.status() + ").");
        }
        try {
            return JSON.readValue(r.corpo(), Object.class);
        } catch (RuntimeException e) {
            throw new PluggyException(r.status(), "Resposta inesperada da Pluggy.");
        }
    }

    // ---------- conversões ----------

    /** Número da API em centavos, sem passar por float. */
    static long cents(Object v) {
        if (!(v instanceof Number n)) return 0;
        return new BigDecimal(n.toString()).movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    /** Data no fuso de São Paulo. Meia-noite UTC exata é "só a data" (não volta um dia). */
    static LocalDate data(String iso) {
        if (iso == null || iso.length() < 10) return null;
        Instant m = momento(iso);
        try {
            return m != null ? m.atZone(FUSO).toLocalDate() : LocalDate.parse(iso.substring(0, 10));
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** Instante com hora de verdade; null quando a API manda só o dia. */
    static Instant momento(String iso) {
        if (iso == null || iso.length() <= 10) return null;
        try {
            OffsetDateTime t = OffsetDateTime.parse(iso);
            return t.withOffsetSameInstant(ZoneOffset.UTC).toLocalTime().equals(LocalTime.MIDNIGHT) ? null : t.toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** Guarda só o final do número da conta ou do cartão. */
    static String mascarar(String numero) {
        if (numero == null) return null;
        String d = numero.replaceAll("[^0-9]", "");
        return d.isEmpty() ? null : d.substring(Math.max(0, d.length() - 4));
    }

    private static Integer inteiro(Object v) {
        return v instanceof Number n ? n.intValue() : null;
    }

    private static String cortar(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
