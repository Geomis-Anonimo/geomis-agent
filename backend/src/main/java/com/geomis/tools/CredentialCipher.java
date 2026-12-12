package com.geomis.tools;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Criptografia das credenciais de MCP (AES-256-GCM). A chave vem de MCP_ENCRYPTION_KEY
 * (64 caracteres hex = 32 bytes) e nunca vai para o banco.
 * Formato gravado: base64( iv[12] | texto cifrado + tag[16] ).
 */
public final class CredentialCipher {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int IV_LEN = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;

    public CredentialCipher(String hexKey) {
        if (hexKey == null || !hexKey.matches("[0-9a-fA-F]{64}")) {
            throw new IllegalArgumentException("MCP_ENCRYPTION_KEY precisa ter 64 caracteres hex (openssl rand -hex 32)");
        }
        this.key = new SecretKeySpec(HexFormat.of().parseHex(hexKey), "AES");
    }

    /** aad amarra o texto cifrado ao servidor: copiar a credencial de um MCP para outro não funciona. */
    public String encrypt(String plain, String aad) {
        try {
            byte[] iv = new byte[IV_LEN];
            RANDOM.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            c.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(IV_LEN + ct.length).put(iv).put(ct).array());
        } catch (Exception e) {
            throw new IllegalStateException("Falha ao criptografar credencial", e);
        }
    }

    public String decrypt(String stored, String aad) {
        try {
            byte[] all = Base64.getDecoder().decode(stored);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, all, 0, IV_LEN));
            c.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            byte[] plain = c.doFinal(all, IV_LEN, all.length - IV_LEN);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("Credencial inválida ou chave errada");
        }
    }

    /**
     * HMAC-SHA256 (hex) para achar um valor sem decifrar (cofre de segredos, REGRAS.md 21).
     * Usa uma chave derivada, não a de criptografia: cada chave com um uso só.
     */
    public String mac(String contexto, String valor) {
        try {
            javax.crypto.Mac derivar = javax.crypto.Mac.getInstance("HmacSHA256");
            derivar.init(new SecretKeySpec(key.getEncoded(), "HmacSHA256"));
            byte[] chaveMac = derivar.doFinal("geomis:mac:v1".getBytes(StandardCharsets.UTF_8));
            javax.crypto.Mac m = javax.crypto.Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(chaveMac, "HmacSHA256"));
            m.update(contexto.getBytes(StandardCharsets.UTF_8));
            m.update((byte) 0);
            return HexFormat.of().formatHex(m.doFinal(valor.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("Falha no HMAC", e);
        }
    }

    public static String hint(String secret) {
        if (secret == null || secret.length() < 8) return "••••";
        return secret.substring(secret.length() - 4);
    }
}
