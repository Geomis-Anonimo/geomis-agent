package com.geomis.auth;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * Geração e verificação dos códigos de login. Sem dependência de Spring.
 * O código nunca é gravado: só o HMAC-SHA256 dele (com um segredo do servidor).
 */
public final class OtpCodes {
    private static final SecureRandom RANDOM = new SecureRandom();

    private final byte[] key;

    public OtpCodes(String secret) {
        if (secret == null || secret.length() < 32) {
            throw new IllegalArgumentException("Segredo do OTP precisa ter ao menos 32 caracteres");
        }
        this.key = secret.getBytes(StandardCharsets.UTF_8);
    }

    /** 6 dígitos, distribuição uniforme (000000 a 999999). */
    public static String newCode() {
        return String.format("%06d", RANDOM.nextInt(1_000_000));
    }

    /** O e-mail entra no HMAC: um hash vazado não serve para outro e-mail. */
    public String hash(String email, String code) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] out = mac.doFinal((normalizeEmail(email) + ":" + code).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(out);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Comparação em tempo constante. */
    public boolean matches(String email, String code, String expectedHash) {
        if (code == null || !code.matches("\\d{6}") || expectedHash == null) return false;
        byte[] a = hash(email, code).getBytes(StandardCharsets.UTF_8);
        byte[] b = expectedHash.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(a, b);
    }

    public static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase();
    }

    /** Para mostrar na tela sem expor o e-mail inteiro: se•••••@gmail.com */
    public static String mask(String email) {
        String e = normalizeEmail(email);
        int at = e.indexOf('@');
        if (at <= 0) return "•••";
        String user = e.substring(0, at);
        String visible = user.length() <= 2 ? user.substring(0, 1) : user.substring(0, 2);
        return visible + "•••••" + e.substring(at);
    }
}
