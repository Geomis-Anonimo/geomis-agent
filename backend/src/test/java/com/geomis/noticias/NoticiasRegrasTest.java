package com.geomis.noticias;

import com.geomis.common.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NoticiasRegrasTest {
    @Test
    void soAdminAltera() {
        var admin = new UsernamePasswordAuthenticationToken("a@x.com", "n", List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        var user = new UsernamePasswordAuthenticationToken("b@x.com", "n", List.of(new SimpleGrantedAuthority("ROLE_USER")));
        assertDoesNotThrow(() -> NoticiasController.exigirAdmin(admin));
        var e = assertThrows(BusinessException.class, () -> NoticiasController.exigirAdmin(user));
        assertEquals(403, e.status().value());
        assertThrows(BusinessException.class, () -> NoticiasController.exigirAdmin(null));
    }

    @Test
    void periodosDoChatEmHorarioDeSaoPaulo() {
        ZonedDateTime agora = ZonedDateTime.parse("2026-12-19T01:30:00-03:00[America/Sao_Paulo]");
        Instant[] hoje = NoticiasSkills.janela("hoje", agora);
        assertEquals(Instant.parse("2026-12-19T03:00:00Z"), hoje[0]);
        assertNull(hoje[1]);
        Instant[] ontem = NoticiasSkills.janela("ontem", agora);
        assertEquals(Instant.parse("2026-12-18T03:00:00Z"), ontem[0]);
        assertEquals(hoje[0], ontem[1]);
        assertEquals(Instant.parse("2026-12-13T03:00:00Z"), NoticiasSkills.janela("semana", agora)[0]);
        assertNull(NoticiasSkills.janela("ano", agora));
    }

    @Test
    void normalizacaoDeLink() {
        assertEquals("https://exemplo.com/a", LinkNormal.normalizar("HTTPS://Exemplo.com/a/?utm_source=x&fbclid=1#topo"));
        assertEquals("https://exemplo.com/a?id=2", LinkNormal.normalizar("https://exemplo.com/a?id=2&utm_medium=y"));
        assertNull(LinkNormal.seguro("javascript:alert(1)"));
        assertNull(LinkNormal.seguro("https://exemplo.com/a b"));
    }
}
