package com.geomis.notify;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.*;
import java.util.Arrays;
import java.util.Base64;

/**
 * Web Push sem biblioteca externa: criptografia do conteúdo (RFC 8291, aes128gcm)
 * e assinatura VAPID (RFC 8292, ES256). Só usa o JDK.
 */
public final class WebPushCrypto {
    private WebPushCrypto() {}

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder B64URL = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64URL_DEC = Base64.getUrlDecoder();
    private static final int RECORD_SIZE = 4096;

    public record VapidKeys(String publicKey, String privateKey) {} // base64url: ponto não comprimido (65 B) e escalar (32 B)

    public static VapidKeys generateVapid() {
        KeyPair kp = newKeyPair();
        return new VapidKeys(B64URL.encodeToString(raw((ECPublicKey) kp.getPublic())),
                B64URL.encodeToString(scalar((ECPrivateKey) kp.getPrivate())));
    }

    /** Corpo cifrado (aes128gcm) para a assinatura do navegador. */
    public static byte[] encrypt(byte[] plaintext, String p256dhB64, String authB64) throws GeneralSecurityException {
        byte[] uaPublic = decode(p256dhB64);
        byte[] authSecret = decode(authB64);
        if (uaPublic.length != 65 || uaPublic[0] != 4 || authSecret.length != 16) {
            throw new GeneralSecurityException("Assinatura de push inválida");
        }
        if (plaintext.length > RECORD_SIZE - 17 - 86) throw new GeneralSecurityException("Mensagem grande demais");

        KeyPair as = newKeyPair();
        byte[] asPublic = raw((ECPublicKey) as.getPublic());
        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(as.getPrivate());
        ka.doPhase(toPublicKey(uaPublic), true);
        byte[] ecdhSecret = ka.generateSecret();

        // IKM = HKDF(auth_secret, ecdh_secret, "WebPush: info\0" || ua_public || as_public, 32)
        byte[] keyInfo = concat("WebPush: info\0".getBytes(StandardCharsets.US_ASCII), uaPublic, asPublic);
        byte[] ikm = hkdf(authSecret, ecdhSecret, keyInfo, 32);

        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        byte[] cek = hkdf(salt, ikm, "Content-Encoding: aes128gcm\0".getBytes(StandardCharsets.US_ASCII), 16);
        byte[] nonce = hkdf(salt, ikm, "Content-Encoding: nonce\0".getBytes(StandardCharsets.US_ASCII), 12);

        byte[] padded = Arrays.copyOf(plaintext, plaintext.length + 1);
        padded[plaintext.length] = 2; // delimitador do último registro
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(cek, "AES"), new GCMParameterSpec(128, nonce));
        byte[] ct = c.doFinal(padded);

        ByteBuffer header = ByteBuffer.allocate(16 + 4 + 1 + asPublic.length);
        header.put(salt).putInt(RECORD_SIZE).put((byte) asPublic.length).put(asPublic);
        return concat(header.array(), ct);
    }

    /** Cabeçalho Authorization: vapid t=<jwt>, k=<chave pública>. */
    public static String vapidAuthorization(String endpoint, String subject, VapidKeys keys, long nowEpochSec)
            throws GeneralSecurityException {
        URI u = URI.create(endpoint);
        String aud = u.getScheme() + "://" + u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "");
        String header = B64URL.encodeToString("{\"typ\":\"JWT\",\"alg\":\"ES256\"}".getBytes(StandardCharsets.UTF_8));
        String claims = B64URL.encodeToString(("{\"aud\":\"" + aud + "\",\"exp\":" + (nowEpochSec + 12 * 3600)
                + ",\"sub\":\"" + subject.replace("\"", "") + "\"}").getBytes(StandardCharsets.UTF_8));
        String signingInput = header + "." + claims;
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(toPrivateKey(decode(keys.privateKey())));
        s.update(signingInput.getBytes(StandardCharsets.US_ASCII));
        String jwt = signingInput + "." + B64URL.encodeToString(derToJose(s.sign()));
        return "vapid t=" + jwt + ", k=" + keys.publicKey();
    }

    // ---------- utilitários ----------

    static byte[] hkdf(byte[] salt, byte[] ikm, byte[] info, int len) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(salt, "HmacSHA256"));
        byte[] prk = mac.doFinal(ikm);
        mac.init(new SecretKeySpec(prk, "HmacSHA256"));
        mac.update(info);
        mac.update((byte) 1);
        return Arrays.copyOf(mac.doFinal(), len); // len <= 32: um bloco basta
    }

    private static KeyPair newKeyPair() {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"), RANDOM);
            return g.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ECParameterSpec params() throws GeneralSecurityException {
        AlgorithmParameters p = AlgorithmParameters.getInstance("EC");
        p.init(new ECGenParameterSpec("secp256r1"));
        return p.getParameterSpec(ECParameterSpec.class);
    }

    static PublicKey toPublicKey(byte[] raw) throws GeneralSecurityException {
        ECPoint point = new ECPoint(new BigInteger(1, Arrays.copyOfRange(raw, 1, 33)),
                new BigInteger(1, Arrays.copyOfRange(raw, 33, 65)));
        return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(point, params()));
    }

    static PrivateKey toPrivateKey(byte[] scalar) throws GeneralSecurityException {
        return KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(new BigInteger(1, scalar), params()));
    }

    static byte[] raw(ECPublicKey k) {
        return concat(new byte[]{4}, fixed(k.getW().getAffineX()), fixed(k.getW().getAffineY()));
    }

    static byte[] scalar(ECPrivateKey k) {
        return fixed(k.getS());
    }

    private static byte[] fixed(BigInteger v) {
        byte[] b = v.toByteArray();
        if (b.length == 32) return b;
        byte[] out = new byte[32];
        if (b.length > 32) System.arraycopy(b, b.length - 32, out, 0, 32);
        else System.arraycopy(b, 0, out, 32 - b.length, b.length);
        return out;
    }

    /** ECDSA do JDK sai em DER; o JWT (ES256) usa r||s com 32 bytes cada. */
    static byte[] derToJose(byte[] der) {
        int offset = 2;
        if ((der[1] & 0xff) == 0x81) offset = 3;
        int rLen = der[offset + 1];
        byte[] r = Arrays.copyOfRange(der, offset + 2, offset + 2 + rLen);
        int sStart = offset + 2 + rLen;
        int sLen = der[sStart + 1];
        byte[] s = Arrays.copyOfRange(der, sStart + 2, sStart + 2 + sLen);
        return concat(fixed(new BigInteger(1, r)), fixed(new BigInteger(1, s)));
    }

    static byte[] decode(String b64) {
        String s = b64.trim().replace('+', '-').replace('/', '_').replace("=", "");
        return B64URL_DEC.decode(s);
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.writeBytes(p);
        return out.toByteArray();
    }
}
