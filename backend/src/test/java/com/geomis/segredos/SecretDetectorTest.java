package com.geomis.segredos;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Valores falsos montados no teste (nenhum é credencial de verdade). REGRAS.md 21. */
class SecretDetectorTest {

    private static List<String> valores(String texto) {
        return SecretDetector.achar(texto).stream().map(SecretDetector.Achado::valor).toList();
    }

    @Test
    void formatosConhecidos() {
        String anthropic = "sk-ant-api03-" + "Ab9x".repeat(10);
        String openai = "sk-proj-" + "Qw3e".repeat(8);
        String github = "ghp_" + "Zq7k".repeat(9);
        String aws = "AKIA" + "ABCD2345EFGH6789";
        String google = "AIza" + "Sy0123456789abcdefghijklmnopqrstuvw";
        String jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJ0ZXN0ZSJ9.c2lnbmF0dXJlLWZha2UtMTIz";
        String discord = "https://discord.com/api/webhooks/123456789/" + "abcDEF123_-".repeat(3);
        for (String s : List.of(anthropic, openai, github, aws, google, jwt, discord)) {
            assertEquals(List.of(s), valores("antes " + s + " depois"), s);
        }
    }

    @Test
    void chavePrivadaInteira() {
        String pem = "-----BEGIN OPENSSH PRIVATE KEY-----\nb3BlbnNzaC1rZXktdjEAAAAABG5vbmUAAAAEbm9uZQ\n-----END OPENSSH PRIVATE KEY-----";
        assertEquals(List.of(pem), valores("chave:\n" + pem + "\nfim"));
    }

    @Test
    void senhaEmUrlBearerEAtribuicoes() {
        assertEquals(List.of("S3nh4Forte"), valores("postgres://geomis:S3nh4Forte@db:5432/geomis"));
        assertEquals(List.of("abcdefghij0123456789XYZ"), valores("Authorization: Bearer abcdefghij0123456789XYZ"));
        assertEquals(List.of("minhaSenha!23"), valores("senha: minhaSenha!23"));
        assertEquals(List.of("v4l0r-s3cr3t0"), valores("{\"client_secret\": \"v4l0r-s3cr3t0\"}"));
        assertEquals(List.of("Tok3nDoBot99"), valores("DISCORD_BOT_TOKEN=Tok3nDoBot99"));
    }

    @Test
    void cartaoSoComLuhn() {
        assertEquals(List.of("4111 1111 1111 1111"), valores("cartão 4111 1111 1111 1111 ok"));
        assertTrue(valores("pedido 4111 1111 1111 1112").isEmpty(), "Luhn inválido não é cartão");
        assertTrue(valores("ligue 5511987654321").isEmpty(), "telefone não é cartão");
    }

    @Test
    void naoPegaTextoComum() {
        assertTrue(valores("A tarefa task-1234 e o projeto sk8-park foram criados.").isEmpty());
        assertTrue(valores("senha=******  token=xxxxxxxx  api_key=${OPENAI_API_KEY}").isEmpty(), "exemplos e variáveis");
        assertTrue(valores("token: <secret_3>").isEmpty(), "marcador já trocado");
        assertTrue(valores("o id 550e8400-e29b-41d4-a716-446655440000 da conversa").isEmpty(), "uuid não é segredo");
        assertTrue(valores("commit fc2f4be7a1b2c3d4e5f60718293a4b5c6d7e8f90").isEmpty(), "hash de commit não é segredo");
    }

    @Test
    void semSobreposicao() {
        // "token=" + chave conhecida: um achado só (o maior, que começa primeiro)
        String gh = "ghp_" + "Zq7k".repeat(9);
        assertEquals(1, SecretDetector.achar("GITHUB_TOKEN=" + gh).size());
    }
}
