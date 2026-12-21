package com.geomis.k8s;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MascaraSegredosTest {
    @Test
    void mascaraOsPadroesComuns() {
        String log = String.join("\n",
                "INFO ok iniciando",
                "Authorization: Bearer abcdef1234567890abcdef",
                "authorization=Basic dXNlcjpwYXNz",
                "token=s3cr3tvalue123",
                "DB_PASSWORD: \"hunter2hunter2\"",
                "api_key=AKIA1234567890ABCDEF",
                "client_secret: xyz-987",
                "conectando em postgres://app:minhasenha@db:5432/x",
                "-----BEGIN RSA PRIVATE KEY-----\nMIIEvQIBADANBgkq\nabc\n-----END RSA PRIVATE KEY-----",
                "fim");
        String out = MascaraSegredos.mascarar(log);
        for (String segredo : List.of("abcdef1234567890abcdef", "dXNlcjpwYXNz", "s3cr3tvalue123", "hunter2hunter2", "AKIA1234567890ABCDEF",
                "xyz-987", "minhasenha", "MIIEvQIBADANBgkq", "BEGIN RSA PRIVATE KEY")) {
            assertFalse(out.contains(segredo), "vazou: " + segredo + "\n" + out);
        }
        assertTrue(out.contains("INFO ok iniciando"));
        assertTrue(out.contains("fim"));
        assertTrue(out.contains("***"));
    }

    @Test
    void textoSemSegredoFicaIgual() {
        String t = "09:41:05 INFO  lote de 500 mensagens\n09:41:08 ERROR java.lang.OutOfMemoryError: Java heap";
        assertEquals(t, MascaraSegredos.mascarar(t));
        assertEquals("", MascaraSegredos.mascarar(null));
    }

    @Test
    void mascaraValoresDeEnvEAnotacaoComManifesto() {
        Map<String, Object> pod = Map.of(
                "metadata", Map.of("annotations", Map.of("kubectl.kubernetes.io/last-applied-configuration", "{...senha...}", "a", "b")),
                "spec", Map.of("containers", List.of(Map.of("name", "app", "env", List.of(
                        Map.of("name", "DB_PASSWORD", "value", "hunter2"),
                        Map.of("name", "REGIAO", "value", "sa-east-1"))))));
        String s = String.valueOf(MascaraSegredos.mascararObjeto(pod));
        assertFalse(s.contains("hunter2"));
        assertFalse(s.contains("last-applied"));
        assertTrue(s.contains("sa-east-1"));
    }
}
