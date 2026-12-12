package com.geomis.evolucao;

import com.geomis.tools.MiniJson;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Entrada na homologação sem senha e sem o Gmail: a produção assina (Ed25519, chave privada) um ticket
 * de 60 segundos; a homologação confere com a chave pública. Assim, mesmo que um código de PR na
 * homologação leia a chave dela, só consegue a pública: não forja entrada em lugar nenhum.
 * Formato: base64url(json{aud,sub,exp,n}) "." base64url(assinatura).
 */
public final class HmlTicket {
    static final String AUD = "geomis-hml";
    static final long TTL_SECONDS = 60;
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder D64 = Base64.getUrlDecoder();

    private HmlTicket() {}

    /** Produção: emite o ticket para o e-mail do admin. */
    public static String sign(String privateKeyB64, String email, Clock clock) {
        try {
            PrivateKey key = KeyFactory.getInstance("Ed25519")
                    .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(privateKeyB64.strip())));
            byte[] nonce = new byte[16];
            new SecureRandom().nextBytes(nonce);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("aud", AUD);
            payload.put("sub", email);
            payload.put("exp", Instant.now(clock).getEpochSecond() + TTL_SECONDS);
            payload.put("n", B64.encodeToString(nonce));
            String body = B64.encodeToString(MiniJson.stringify(payload).getBytes(StandardCharsets.UTF_8));
            Signature s = Signature.getInstance("Ed25519");
            s.initSign(key);
            s.update(body.getBytes(StandardCharsets.US_ASCII));
            return body + "." + B64.encodeToString(s.sign());
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("HML_SSO_PRIVATE_KEY inválida.");
        }
    }

    /** Homologação: confere o ticket. Uso único (nonce lembrado até expirar). */
    public static final class Verifier {
        private final PublicKey key;
        private final Clock clock;
        private final Map<String, Long> used = new ConcurrentHashMap<>();

        public Verifier(String publicKeyB64, Clock clock) {
            try {
                this.key = KeyFactory.getInstance("Ed25519")
                        .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(publicKeyB64.strip())));
            } catch (GeneralSecurityException | IllegalArgumentException e) {
                throw new IllegalStateException("HML_SSO_PUBLIC_KEY inválida.");
            }
            this.clock = clock;
        }

        /** O e-mail do ticket, ou vazio se inválido, expirado ou já usado. */
        public Optional<String> verify(String ticket) {
            if (ticket == null || ticket.length() > 1000) return Optional.empty();
            int dot = ticket.indexOf('.');
            if (dot <= 0 || dot != ticket.lastIndexOf('.')) return Optional.empty();
            String body = ticket.substring(0, dot);
            try {
                Signature s = Signature.getInstance("Ed25519");
                s.initVerify(key);
                s.update(body.getBytes(StandardCharsets.US_ASCII));
                if (!s.verify(D64.decode(ticket.substring(dot + 1)))) return Optional.empty();
                Map<String, Object> p = MiniJson.parseObject(new String(D64.decode(body), StandardCharsets.UTF_8));
                long now = Instant.now(clock).getEpochSecond();
                if (!AUD.equals(p.get("aud")) || !(p.get("exp") instanceof Number exp) || !(p.get("n") instanceof String n)
                        || !(p.get("sub") instanceof String sub)) return Optional.empty();
                long e = exp.longValue();
                if (e < now || e > now + TTL_SECONDS + 5) return Optional.empty();
                used.values().removeIf(t -> t < now);
                if (used.putIfAbsent(n, e) != null) return Optional.empty();
                return Optional.of(sub);
            } catch (GeneralSecurityException | RuntimeException e) {
                return Optional.empty();
            }
        }
    }
}
