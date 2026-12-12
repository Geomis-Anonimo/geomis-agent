package com.geomis.segredos;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Acha dados sensíveis num texto (REGRAS.md 21): tokens e chaves com formato conhecido, chaves privadas,
 * senha em URL, "Bearer ...", atribuições do tipo senha=..., token: ..., e números de cartão (Luhn).
 *
 * Só formatos de alta confiança: um falso positivo esconde o texto do modelo (ele vê &lt;secret_N&gt;), mas a
 * resposta volta com o valor certo; um falso negativo vaza. Na dúvida, um formato novo entra aqui com teste.
 */
public final class SecretDetector {

    public record Achado(int inicio, int fim, String valor) {}

    /** grupo = qual grupo do padrão é o segredo (0 = o trecho todo). */
    private record Regra(Pattern padrao, int grupo) {
        Regra(String regex, int grupo) { this(Pattern.compile(regex), grupo); }
    }

    private static final String FIM = "(?![A-Za-z0-9_-])";
    private static final String INICIO = "(?<![A-Za-z0-9_-])";

    private static final List<Regra> REGRAS = List.of(
            // Chaves privadas (PEM/OpenSSH) inteiras
            new Regra("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]{20,}?-----END [A-Z ]*PRIVATE KEY-----", 0),
            // Provedores de IA
            new Regra(INICIO + "sk-ant-[A-Za-z0-9_-]{20,}" + FIM, 0),
            new Regra(INICIO + "sk-(?:proj-|svcacct-|admin-)?[A-Za-z0-9_-]{20,}" + FIM, 0),
            new Regra(INICIO + "sk-or-v1-[a-f0-9]{32,}" + FIM, 0),
            new Regra(INICIO + "gsk_[A-Za-z0-9]{40,}" + FIM, 0),
            new Regra(INICIO + "hf_[A-Za-z0-9]{30,}" + FIM, 0),
            // GitHub / GitLab
            new Regra(INICIO + "gh[pousr]_[A-Za-z0-9]{36,}" + FIM, 0),
            new Regra(INICIO + "github_pat_[A-Za-z0-9_]{22,}" + FIM, 0),
            new Regra(INICIO + "glpat-[A-Za-z0-9_-]{20,}" + FIM, 0),
            // Slack, Discord, Telegram
            new Regra(INICIO + "xox[abposr]-[A-Za-z0-9-]{10,}" + FIM, 0),
            new Regra("https://hooks\\.slack\\.com/services/[A-Za-z0-9/_-]{20,}", 0),
            new Regra("https://(?:canary\\.|ptb\\.)?discord(?:app)?\\.com/api/webhooks/\\d+/[A-Za-z0-9_-]{20,}", 0),
            new Regra(INICIO + "[MNO][A-Za-z0-9_-]{23,27}\\.[A-Za-z0-9_-]{6}\\.[A-Za-z0-9_-]{27,}" + FIM, 0),
            new Regra("(?<![0-9])\\d{8,10}:AA[A-Za-z0-9_-]{33}" + FIM, 0),
            // Nuvem e pagamentos
            new Regra(INICIO + "(?:AKIA|ASIA)[0-9A-Z]{16}" + FIM, 0),
            new Regra(INICIO + "AIza[0-9A-Za-z_-]{35}" + FIM, 0),
            new Regra(INICIO + "ya29\\.[0-9A-Za-z_-]{20,}" + FIM, 0),
            new Regra(INICIO + "GOCSPX-[0-9A-Za-z_-]{20,}" + FIM, 0),
            new Regra(INICIO + "(?:sk|rk)_(?:live|test)_[0-9A-Za-z]{20,}" + FIM, 0),
            new Regra(INICIO + "APP_USR-[0-9a-f-]{20,}" + FIM, 0),
            new Regra(INICIO + "SG\\.[A-Za-z0-9_-]{16,}\\.[A-Za-z0-9_-]{16,}" + FIM, 0),
            new Regra(INICIO + "npm_[A-Za-z0-9]{36}" + FIM, 0),
            // JWT
            new Regra(INICIO + "eyJ[A-Za-z0-9_-]{10,}\\.eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}" + FIM, 0),
            // Senha dentro de URL: esquema://usuario:SENHA@host
            new Regra("[a-zA-Z][a-zA-Z0-9+.-]{1,20}://[^\\s:/@]{1,100}:([^\\s@/]{3,200})@", 1),
            // Authorization: Bearer XXX / Basic XXX
            new Regra("(?i)\\b(?:bearer|basic)\\s+([A-Za-z0-9._~+/=-]{20,})", 1),
            // Atribuições: senha=..., "token": "...", api_key: ..., PASSWORD=...
            new Regra("(?i)\\b(?:password|passwd|pwd|senha|secret|segredo|token|api[_-]?key|apikey|access[_-]?key"
                    + "|secret[_-]?key|client[_-]?secret|private[_-]?key|auth[_-]?token|access[_-]?token|refresh[_-]?token"
                    + "|webhook[_-]?url|[a-z0-9_]*_(?:token|secret|password|api_key))\\b[\"']?\\s*[:=]\\s*[\"']?"
                    + "([^\\s\"',;<>]{6,})", 1)
    );

    /** Cartão de crédito: 15 ou 16 dígitos (com espaço ou hífen a cada grupo), começando com 3, 4, 5 ou 6. */
    private static final Pattern CARTAO = Pattern.compile(
            "(?<![0-9])[3-6]\\d{3}(?:[ -]?\\d{4}){2}[ -]?\\d{3,4}(?![0-9])");

    /** Placeholder que já está no texto: não é segredo novo. */
    static final Pattern PLACEHOLDER = Pattern.compile("<secret_(\\d{1,6})>");

    private SecretDetector() {}

    /** Achados sem sobreposição, na ordem do texto. */
    public static List<Achado> achar(String texto) {
        if (texto == null || texto.isEmpty()) return List.of();
        List<Achado> todos = new ArrayList<>();
        for (Regra r : REGRAS) {
            Matcher m = r.padrao().matcher(texto);
            while (m.find()) {
                int i = m.start(r.grupo()), f = m.end(r.grupo());
                String v = texto.substring(i, f);
                if (!PLACEHOLDER.matcher(v).find() && !generico(v)) todos.add(new Achado(i, f, v));
            }
        }
        Matcher c = CARTAO.matcher(texto);
        while (c.find()) {
            String digitos = c.group().replaceAll("[ -]", "");
            if (luhn(digitos)) todos.add(new Achado(c.start(), c.end(), c.group()));
        }
        // Mais cedo primeiro; no mesmo início, o maior. Descarta o que sobrepõe um já escolhido.
        todos.sort(Comparator.comparingInt(Achado::inicio).thenComparing(Comparator.comparingInt(Achado::fim).reversed()));
        List<Achado> out = new ArrayList<>();
        int ate = -1;
        for (Achado a : todos) {
            if (a.inicio() >= ate) {
                out.add(a);
                ate = a.fim();
            }
        }
        return out;
    }

    /** Valores de exemplo que não são segredo (ex.: senha=******, token=xxxxxx, api_key=${VAR}). */
    static boolean generico(String v) {
        if (v.startsWith("${") || v.startsWith("{{") || v.startsWith("$")) return true;
        if (v.chars().distinct().count() <= 2) return true; // ******, xxxxxx, 000000
        String l = v.toLowerCase();
        return l.equals("undefined") || l.equals("null") || l.equals("true") || l.equals("false")
                || l.startsWith("<") || l.contains("example") || l.contains("exemplo") || l.contains("placeholder")
                || l.equals("required") || l.equals("optional");
    }

    static boolean luhn(String digitos) {
        int soma = 0;
        boolean dobra = false;
        for (int i = digitos.length() - 1; i >= 0; i--) {
            int d = digitos.charAt(i) - '0';
            if (dobra) {
                d *= 2;
                if (d > 9) d -= 9;
            }
            soma += d;
            dobra = !dobra;
        }
        return soma % 10 == 0;
    }
}
