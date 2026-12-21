package com.geomis.k8s;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;

/** Token da Ponte: 256 bits aleatórios (por isso SHA-256 basta como hash). Aparece uma vez; no banco só o hash. */
public final class PonteToken {
    public static final String PREFIXO = "geo_pt_";
    private static final SecureRandom RND = new SecureRandom();

    private PonteToken() {}

    public static String gerar() {
        byte[] b = new byte[32];
        RND.nextBytes(b);
        return PREFIXO + HexFormat.of().formatHex(b);
    }

    public static String hash(String token) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Formato plausível (evita consultar o banco com lixo). */
    public static boolean formatoValido(String token) {
        return token != null && token.length() == PREFIXO.length() + 64 && token.startsWith(PREFIXO)
                && token.substring(PREFIXO.length()).matches("[0-9a-f]{64}");
    }

    public static String fim(String token) {
        return token.substring(token.length() - 4);
    }

    /** Comparação em tempo constante de dois hashes hexadecimais. */
    public static boolean iguais(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
