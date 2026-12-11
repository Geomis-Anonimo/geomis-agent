package com.geomis.sites;

import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Sessão de visitante de um site protegido (senha ou login) e hash da senha do site.
 * Token = base64url("slug|versão|expira") + "." + HMAC-SHA256. Trocar o acesso do site muda a versão
 * e invalida todos os tokens já emitidos.
 */
public final class SiteTokens {
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder D64 = Base64.getUrlDecoder();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int PBKDF2_ITER = 210_000;

    private final byte[] key;

    public SiteTokens(String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            this.key = mac.doFinal("geomis-site-token-v1".getBytes(StandardCharsets.UTF_8)); // chave derivada, separada do JWT
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public String issue(String slug, int version, Instant expires) {
        String payload = B64.encodeToString((slug + "|" + version + "|" + expires.getEpochSecond()).getBytes(StandardCharsets.UTF_8));
        return payload + "." + B64.encodeToString(hmac(payload));
    }

    public boolean valid(String token, String slug, int version, Instant now) {
        if (token == null || token.length() > 300) return false;
        int dot = token.indexOf('.');
        if (dot <= 0) return false;
        String payload = token.substring(0, dot);
        byte[] sig;
        try {
            sig = D64.decode(token.substring(dot + 1));
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (!MessageDigest.isEqual(sig, hmac(payload))) return false;
        String[] parts;
        try {
            parts = new String(D64.decode(payload), StandardCharsets.UTF_8).split("\\|");
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (parts.length != 3) return false;
        try {
            return parts[0].equals(slug) && Integer.parseInt(parts[1]) == version
                    && Long.parseLong(parts[2]) > now.getEpochSecond();
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private byte[] hmac(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---------- senha do site (PBKDF2, só JDK) ----------

    public static String hashPassword(String password) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        return "pbkdf2$" + PBKDF2_ITER + "$" + B64.encodeToString(salt) + "$" + B64.encodeToString(pbkdf2(password, salt, PBKDF2_ITER));
    }

    public static boolean checkPassword(String password, String stored) {
        if (password == null || stored == null) return false;
        String[] p = stored.split("\\$");
        if (p.length != 4 || !p[0].equals("pbkdf2")) return false;
        int iter = Integer.parseInt(p[1]);
        return MessageDigest.isEqual(D64.decode(p[3]), pbkdf2(password, D64.decode(p[2]), iter));
    }

    private static byte[] pbkdf2(String password, byte[] salt, int iter) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iter, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Código de uso único (SSO do painel para o site) e o hash que vai para o banco. */
    public static String newCode() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return B64.encodeToString(b);
    }

    public static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
