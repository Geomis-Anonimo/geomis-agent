package com.geomis.evolucao;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class EvolucaoTest {

    static String[] chaves() throws Exception {
        KeyPair kp = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        return new String[]{Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded()),
                Base64.getEncoder().encodeToString(kp.getPublic().getEncoded())};
    }

    @Test
    void ticketValeUmaVezSoNoPrazo() throws Exception {
        String[] k = chaves();
        Clock agora = Clock.fixed(Instant.parse("2026-12-12T10:00:00Z"), ZoneOffset.UTC);
        String t = HmlTicket.sign(k[0], "dono@exemplo.com", agora);
        HmlTicket.Verifier v = new HmlTicket.Verifier(k[1], agora);
        assertEquals("dono@exemplo.com", v.verify(t).orElseThrow());
        assertTrue(v.verify(t).isEmpty(), "uso único");

        String t2 = HmlTicket.sign(k[0], "dono@exemplo.com", agora);
        Clock depois = Clock.offset(agora, java.time.Duration.ofSeconds(HmlTicket.TTL_SECONDS + 1));
        assertTrue(new HmlTicket.Verifier(k[1], depois).verify(t2).isEmpty(), "expirado");
    }

    @Test
    void ticketDeOutraChaveOuAlteradoNaoEntra() throws Exception {
        String[] a = chaves(), b = chaves();
        Clock c = Clock.systemUTC();
        String t = HmlTicket.sign(a[0], "dono@exemplo.com", c);
        assertTrue(new HmlTicket.Verifier(b[1], c).verify(t).isEmpty());
        String body = t.substring(0, t.indexOf('.'));
        String outro = Base64.getUrlEncoder().withoutPadding().encodeToString(
                new String(Base64.getUrlDecoder().decode(body), StandardCharsets.UTF_8)
                        .replace("dono@exemplo.com", "outro@exemplo.com").getBytes(StandardCharsets.UTF_8));
        assertTrue(new HmlTicket.Verifier(a[1], c).verify(outro + t.substring(t.indexOf('.'))).isEmpty());
        assertTrue(new HmlTicket.Verifier(a[1], c).verify("lixo").isEmpty());
        assertTrue(new HmlTicket.Verifier(a[1], c).verify(null).isEmpty());
        assertThrows(IllegalStateException.class, () -> new HmlTicket.Verifier("nao-e-chave", c));
    }

    @Test
    void branchSemAcentoEComSufixo() {
        String b = EvolucaoTexto.branch("Quadro a mais no Kanban: Revisão!", new SecureRandom());
        assertTrue(b.matches("agente/quadro-a-mais-no-kanban-revisao-[0-9a-f]{6}"), b);
        assertTrue(GitHubEvolucao.BRANCH.matcher(b).matches());
        assertTrue(EvolucaoTexto.branch("??", new SecureRandom()).startsWith("agente/mudanca-"));
        String longo = EvolucaoTexto.branch("a".repeat(200), new SecureRandom());
        assertTrue(GitHubEvolucao.BRANCH.matcher(longo).matches(), longo);
    }

    @Test
    void instrucoesCortamAsFalasMaisAntigasMasNuncaAUltima() {
        UUID id = UUID.randomUUID();
        List<PedidoMensagem> conversa = new ArrayList<>();
        for (int i = 0; i < 10; i++) conversa.add(new PedidoMensagem(id, PedidoMensagem.ADMIN, "fala " + i + " " + "x".repeat(9_000)));
        conversa.add(new PedidoMensagem(id, PedidoMensagem.ADMIN, "ULTIMA"));
        String s = EvolucaoTexto.instrucoes("Kanban", 3, conversa);
        assertTrue(s.length() <= EvolucaoTexto.MAX_INSTRUCOES);
        assertTrue(s.startsWith("Pedido: Kanban\nRodada 3."));
        assertTrue(s.contains("[admin] ULTIMA"));
        assertFalse(s.contains("fala 0 "));
        assertTrue(s.contains("omitidas"));

        String curto = EvolucaoTexto.instrucoes("K", 1, List.of(new PedidoMensagem(id, PedidoMensagem.ADMIN, "  oi  ")));
        assertTrue(curto.endsWith("[admin] oi\n\n"));
    }

    @Test
    void lerArquivoDoArtefato() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("resposta.md"));
            zip.write("Feito: coluna Revisão.".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        assertEquals("Feito: coluna Revisão.", GitHubEvolucao.unzipText(bytes.toByteArray(), "resposta.md"));
        assertNull(GitHubEvolucao.unzipText(bytes.toByteArray(), "outro.txt"));
    }

    @Test
    void tituloDaExecucao() {
        Pedido p = new Pedido("dono@exemplo.com", "Kanban", "agente/kanban-abc123");
        assertEquals("evolucao " + p.getId() + " #2", EvolucaoService.runTitle(p, 2));
    }
}
