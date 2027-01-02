package com.geomis.segredos;

import com.geomis.tools.CredentialCipher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;

/**
 * Gateway de segredos entre o Geomis e o provedor de IA (REGRAS.md 21).
 *
 * Antes de sair para o agente, todo texto passa por {@link Mascara#ocultar}: cada dado sensível vira
 * &lt;secret_N&gt;. Quando a resposta volta, {@link Mascara#revelar} põe cada valor no lugar. O provedor nunca vê
 * o valor. O mapa fica no banco (secret_vault), cifrado e por conversa, para o mesmo segredo ter sempre o mesmo
 * número (a sessão do Claude retomada continua coerente).
 *
 * Ferramentas: o argumento só é revelado para as skills que guardam o dado no espaço do próprio usuário
 * ({@link #RECEBEM_SEGREDOS}). MCP externo, envio de WhatsApp para terceiros e sites públicos recebem o
 * &lt;secret_N&gt; literal: um modelo enganado por prompt injection não consegue mandar o segredo para fora.
 */
@Service
public class CofreDeSegredos {
    private static final Logger log = LoggerFactory.getLogger(CofreDeSegredos.class);

    /** Acima disso a conversa não guarda mais segredos novos: o valor some do texto, sem volta. */
    static final int MAX_POR_CONVERSA = 1000;
    /** Valores conhecidos menores que isso não são trocados fora do detector (evita trocar palavras comuns). */
    static final int MIN_CONHECIDO = 6;
    static final String REMOVIDO = "[segredo removido]";

    /** Skills internas que recebem o valor verdadeiro (guardam no espaço do usuário, nada sai do Geomis). */
    public static final Set<String> RECEBEM_SEGREDOS = Set.of(
            "geomis__criar_lembrete", "geomis__atualizar_lembrete",
            "geomis__criar_tarefa", "geomis__mover_tarefa",
            "geomis__salvar_doc", "geomis__buscar_docs");

    private final JdbcTemplate jdbc;
    private final CredentialCipher cipher;

    public CofreDeSegredos(JdbcTemplate jdbc, CredentialCipher cipher) {
        this.jdbc = jdbc;
        this.cipher = cipher;
    }

    /** Carrega o mapa da conversa. Barato: uma consulta; segredos são poucos. */
    public Mascara abrir(String conversationId) {
        Mascara m = new Mascara(conversationId);
        jdbc.query("SELECT numero, valor FROM secret_vault WHERE conversation_id = ? ORDER BY numero",
                rs -> {
                    try {
                        m.lembrar(rs.getInt(1), cipher.decrypt(rs.getString(2), aad(conversationId)));
                    } catch (IllegalStateException e) {
                        log.warn("Segredo {} da conversa não decifrou (chave trocada?)", rs.getInt(1));
                    }
                }, conversationId);
        return m;
    }

    /**
     * Mesma máscara, sem guardar nada no banco: para cópias que saem do Geomis e nunca voltam a ser reveladas
     * (arquivos de referência do agente de código, REGRAS.md 18.2). Os números valem só para este objeto.
     */
    public Mascara somenteOcultar() {
        return new Mascara(null);
    }

    /** Argumentos de uma ferramenta: revela só para as skills de {@link #RECEBEM_SEGREDOS}. */
    public Map<String, Object> argumentos(String conversationId, String toolKey, Map<String, Object> args) {
        if (args == null || args.isEmpty() || !RECEBEM_SEGREDOS.contains(toolKey)) return args;
        if (!temPlaceholder(args)) return args;
        return abrir(conversationId).revelar(args);
    }

    private static boolean temPlaceholder(Object o) {
        if (o instanceof String s) return SecretDetector.PLACEHOLDER.matcher(s).find();
        if (o instanceof Map<?, ?> m) return m.values().stream().anyMatch(CofreDeSegredos::temPlaceholder);
        if (o instanceof List<?> l) return l.stream().anyMatch(CofreDeSegredos::temPlaceholder);
        return false;
    }

    private static String aad(String conversationId) {
        return "secret_vault:" + conversationId;
    }

    /** Grava (ou acha) o segredo e devolve o número; null se a conversa já passou do limite. */
    Integer registrar(String conversationId, String valor) {
        String hash = cipher.mac(aad(conversationId), valor);
        String cifrado = cipher.encrypt(valor, aad(conversationId));
        for (int tentativa = 0; tentativa < 5; tentativa++) {
            List<Integer> ja = jdbc.queryForList(
                    "SELECT numero FROM secret_vault WHERE conversation_id = ? AND hash = ?", Integer.class, conversationId, hash);
            if (!ja.isEmpty()) return ja.getFirst();
            Integer max = jdbc.queryForObject(
                    "SELECT COALESCE(MAX(numero), 0) FROM secret_vault WHERE conversation_id = ?", Integer.class, conversationId);
            if (max != null && max >= MAX_POR_CONVERSA) return null;
            // Duas mensagens ao mesmo tempo podem disputar o número: ON CONFLICT ignora e a volta seguinte relê
            jdbc.update("INSERT INTO secret_vault (conversation_id, numero, hash, valor) VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING",
                    conversationId, (max == null ? 0 : max) + 1, hash, cifrado);
        }
        throw new IllegalStateException("Não foi possível registrar o segredo");
    }

    /** O mapa de uma conversa durante uma mensagem. Não é thread-safe: um por chamada. */
    public final class Mascara {
        private final String conversationId;
        private final Map<Integer, String> porNumero = new HashMap<>();
        private final Map<String, Integer> porValor = new LinkedHashMap<>();

        private Mascara(String conversationId) {
            this.conversationId = conversationId;
        }

        void lembrar(int numero, String valor) {
            porNumero.put(numero, valor);
            porValor.put(valor, numero);
        }

        public int quantos() { return porNumero.size(); }

        /** Troca cada dado sensível por &lt;secret_N&gt; (grava os novos no cofre). */
        public String ocultar(String texto) {
            if (texto == null || texto.isEmpty()) return texto;
            List<SecretDetector.Achado> achados = SecretDetector.achar(texto);
            StringBuilder sb = new StringBuilder(texto.length());
            int pos = 0;
            for (SecretDetector.Achado a : achados) {
                sb.append(texto, pos, a.inicio()).append(marca(a.valor()));
                pos = a.fim();
            }
            sb.append(texto, pos, texto.length());
            String out = sb.toString();
            // Um segredo já conhecido pode aparecer sozinho, sem o formato que o detector reconhece
            // (ex.: a senha de "senha=XYZ" repetida depois). Os maiores primeiro.
            if (!porValor.isEmpty()) {
                List<String> conhecidos = new ArrayList<>(porValor.keySet());
                conhecidos.sort(Comparator.comparingInt(String::length).reversed());
                for (String v : conhecidos) {
                    if (v.length() >= MIN_CONHECIDO && out.contains(v)) out = out.replace(v, "<secret_" + porValor.get(v) + ">");
                }
            }
            return out;
        }

        private String marca(String valor) {
            Integer n = porValor.get(valor);
            if (n == null) {
                n = conversationId == null ? Integer.valueOf(porNumero.size() + 1) : registrar(conversationId, valor);
                if (n == null) return REMOVIDO;
                lembrar(n, valor);
            }
            return "<secret_" + n + ">";
        }

        /** Põe cada valor de volta no lugar do &lt;secret_N&gt;. Número desconhecido fica como está. */
        public String revelar(String texto) {
            if (texto == null || porNumero.isEmpty() || !texto.contains("<secret_")) return texto;
            Matcher m = SecretDetector.PLACEHOLDER.matcher(texto);
            StringBuilder sb = new StringBuilder();
            while (m.find()) {
                String v = porNumero.get(Integer.parseInt(m.group(1)));
                m.appendReplacement(sb, Matcher.quoteReplacement(v != null ? v : m.group()));
            }
            m.appendTail(sb);
            return sb.toString();
        }

        @SuppressWarnings("unchecked")
        public <T> T revelar(T valor) {
            if (valor instanceof String s) return (T) revelar(s);
            if (valor instanceof Map<?, ?> mapa) {
                Map<Object, Object> out = new LinkedHashMap<>();
                mapa.forEach((k, v) -> out.put(k, revelar(v)));
                return (T) out;
            }
            if (valor instanceof List<?> lista) {
                List<Object> out = new ArrayList<>();
                lista.forEach(v -> out.add(revelar(v)));
                return (T) out;
            }
            return valor;
        }
    }
}
