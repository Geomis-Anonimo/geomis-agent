package com.geomis.modules;

import com.geomis.docs.DocPaths;
import com.geomis.lembretes.Aviso;
import com.geomis.lembretes.Recorrencia;
import com.geomis.notify.DiscordWebhooks;
import com.geomis.notify.PushHosts;
import com.geomis.sites.SiteRules;
import com.geomis.sites.SiteTokens;
import com.geomis.tarefas.TarefaRegras;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ModuleRulesTest {
    static ZonedDateTime sp(String iso) { return LocalDateTime.parse(iso).atZone(Recorrencia.FUSO); }

    @Test
    void recorrencias() {
        ZonedDateTime agora = sp("2026-12-11T14:30:00"); // sexta
        assertEquals(sp("2026-12-11T15:00:00"), new Recorrencia("DIARIA", null, LocalTime.of(15, 0), null, null).proxima(agora).orElseThrow());
        assertEquals(sp("2026-12-12T09:00:00"), new Recorrencia("DIARIA", null, LocalTime.of(9, 0), null, null).proxima(agora).orElseThrow());
        assertEquals(sp("2026-12-17T09:00:00"), new Recorrencia("SEMANAL", null, LocalTime.of(9, 0), DayOfWeek.THURSDAY, null).proxima(agora).orElseThrow());
        assertEquals(sp("2026-12-18T14:30:00"), new Recorrencia("SEMANAL", null, LocalTime.of(14, 30), DayOfWeek.FRIDAY, null).proxima(agora).orElseThrow());
        assertEquals(sp("2027-02-28T08:00:00"), new Recorrencia("MENSAL", null, LocalTime.of(8, 0), null, 31).proxima(sp("2027-01-31T09:00:00")).orElseThrow());
        assertTrue(new Recorrencia("UNICA", LocalDateTime.parse("2026-12-11T10:00:00"), null, null, null).proxima(agora).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new Recorrencia("SEMANAL", null, LocalTime.NOON, null, null).validar());
        assertEquals("⏰ Daqui 5 min: Reunião", Aviso.titulo("Reunião", sp("2026-12-11T15:00:00"), sp("2026-12-11T14:55:10")));
        assertEquals("Texto\n\n👥 Mario (empresa X), Carla\n📄 a/b.md",
                Aviso.corpo("Texto", null, List.of(new Aviso.Participante("Mario", "empresa X"), new Aviso.Participante("Carla", null)), "a/b.md"));
    }

    @Test
    void tarefas() {
        assertEquals(List.of("daily", "omne"), TarefaRegras.tags(List.of("Daily", "omne", "daily")));
        assertThrows(IllegalArgumentException.class, () -> TarefaRegras.tags(List.of("com espaço")));
        assertThrows(IllegalArgumentException.class, () -> TarefaRegras.motivo("BLOQUEADO", " "));
        assertNull(TarefaRegras.motivo("FAZENDO", "x"));
        assertEquals("guardian/dailies/d.md", TarefaRegras.link("guardian/dailies/d.md"));
        assertThrows(IllegalArgumentException.class, () -> TarefaRegras.link("../segredo.md"));
        assertThrows(IllegalArgumentException.class, () -> TarefaRegras.link("javascript:alert(1)"));
        assertThrows(IllegalArgumentException.class, () -> TarefaRegras.slug("Com Maiúscula"));
    }

    @Test
    void docs() {
        assertEquals("a/b/c.md", DocPaths.normalize("./a//b\\c.md/"));
        for (String bad : List.of("../x.md", "a/../b.md", "a/<b>.md", "", "a/b./c.md")) {
            assertThrows(IllegalArgumentException.class, () -> DocPaths.normalize(bad), bad);
        }
        assertTrue(DocPaths.isTextFile("x/README.md"));
        assertFalse(DocPaths.isTextFile("x/foto.png"));
        assertEquals(List.of("a", "a/b"), DocPaths.ancestors("a/b/c.md"));
    }

    @Test
    void sites() {
        assertEquals("site-vendas", SiteRules.slug("Site-Vendas"));
        for (String bad : List.of("www", "geomis-agent", "-x", "x-", "a_b", "xn--abc", "a".repeat(41))) {
            assertThrows(IllegalArgumentException.class, () -> SiteRules.slug(bad), bad);
        }
        assertEquals("index.html", SiteRules.filePath("/"));
        assertEquals("css/a.css", SiteRules.filePath("css/a.css"));
        for (String bad : List.of("../x.html", ".env", "a/.git/config", "x.php", "x.exe", "a/b/c/d/e/f/g.html")) {
            assertThrows(IllegalArgumentException.class, () -> SiteRules.filePath(bad), bad);
        }
        assertEquals(List.of("sobre.html", "sobre/index.html"), SiteRules.candidates("/sobre"));
        SiteTokens t = new SiteTokens("x".repeat(40));
        Instant now = Instant.parse("2026-12-11T12:00:00Z");
        String tok = t.issue("vendas", 2, now.plusSeconds(60));
        assertTrue(t.valid(tok, "vendas", 2, now));
        assertFalse(t.valid(tok, "outro", 2, now), "token de um site não vale em outro");
        assertFalse(t.valid(tok, "vendas", 3, now), "troca de acesso derruba quem já entrou");
        assertFalse(t.valid(tok, "vendas", 2, now.plusSeconds(61)), "expira");
        assertFalse(t.valid(tok.substring(0, tok.length() - 2) + "AA", "vendas", 2, now), "assinatura");
        String h = SiteTokens.hashPassword("senha-forte-123");
        assertTrue(SiteTokens.checkPassword("senha-forte-123", h));
        assertFalse(SiteTokens.checkPassword("senha-errada", h));
    }

    @Test
    void canais() {
        assertTrue(PushHosts.allowed("https://fcm.googleapis.com/fcm/send/abc"));
        assertFalse(PushHosts.allowed("https://fcm.googleapis.com.evil.com/x"));
        assertFalse(PushHosts.allowed("https://169.254.169.254/latest"));
        assertTrue(DiscordWebhooks.valid("https://discord.com/api/webhooks/123456789012/abcdefghijklmnopqrstuvwxyz_-123"));
        assertFalse(DiscordWebhooks.valid("https://discord.com.evil.com/api/webhooks/123456789012/abcdefghijklmnopqrstuvwxyz"));
    }
}
