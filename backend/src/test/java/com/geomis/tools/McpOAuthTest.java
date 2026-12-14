package com.geomis.tools;

import com.geomis.common.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class McpOAuthTest {

    @Test
    void escoposDoGoogleViramUrlCompleta() {
        String s = McpOAuth.normalizeScopes("calendar.events, calendar.calendarlist.readonly\nhttps://www.googleapis.com/auth/calendar.events",
                McpOAuth.DEFAULT_AUTHORIZE_URL);
        assertEquals("https://www.googleapis.com/auth/calendar.events https://www.googleapis.com/auth/calendar.calendarlist.readonly", s);
    }

    @Test
    void escoposDeOutroServidorFicamComoForam() {
        assertEquals("read write", McpOAuth.normalizeScopes("read write", "https://auth.exemplo.com/authorize"));
        assertThrows(BusinessException.class, () -> McpOAuth.normalizeScopes("a<b", "https://auth.exemplo.com/authorize"));
    }

    @Test
    void urlDeRetornoSoDoPainel() {
        assertDoesNotThrow(() -> McpOAuth.checkRedirect("https://painel.exemplo.com/api/mcp-oauth/callback"));
        assertDoesNotThrow(() -> McpOAuth.checkRedirect("http://localhost:3000/api/mcp-oauth/callback"));
        for (String ruim : List.of("http://painel.exemplo.com/api/mcp-oauth/callback",
                "https://painel.exemplo.com/outro", "https://painel.exemplo.com/api/mcp-oauth/callback?x=1",
                "https://u:p@painel.exemplo.com/api/mcp-oauth/callback", "")) {
            assertThrows(BusinessException.class, () -> McpOAuth.checkRedirect(ruim), ruim);
        }
    }

    @Test
    void variosCabecalhosValidam() {
        Map<String, String> ok = McpServerService.validHeaders(List.of(
                new McpServerService.Header("X-Api-Key", "abc"), new McpServerService.Header("X-Tenant", "t1")));
        assertEquals(List.of("X-Api-Key", "X-Tenant"), List.copyOf(ok.keySet()));
        for (List<McpServerService.Header> ruim : List.of(
                List.<McpServerService.Header>of(),
                List.of(new McpServerService.Header("Cookie", "x")),
                List.of(new McpServerService.Header("Mcp-Session-Id", "x")),
                List.of(new McpServerService.Header("X-A", "x"), new McpServerService.Header("x-a", "y")),
                List.of(new McpServerService.Header("X-A", "x\r\nInjetado: 1")),
                List.of(new McpServerService.Header("X-A", " ")))) {
            assertThrows(BusinessException.class, () -> McpServerService.validHeaders(ruim));
        }
    }
}
