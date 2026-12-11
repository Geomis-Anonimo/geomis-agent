package com.geomis.sites;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class GitHubSitesTest {
    @Test
    void entradasSoDentroDaPastaDoSite() {
        var entries = GitHubSites.treeEntries("vendas", Map.of("index.html", "<h1>oi</h1>"),
                Set.of("sites/vendas/index.html", "sites/vendas/velho.css", "sites/outro/index.html", "backend/pom.xml"));
        assertEquals(2, entries.size());
        assertEquals("sites/vendas/index.html", entries.get(0).get("path"));
        assertEquals("sites/vendas/velho.css", entries.get(1).get("path"));
        assertTrue(entries.get(1).containsKey("sha") && entries.get(1).get("sha") == null, "apaga o que saiu do site");
        assertThrows(IllegalStateException.class, () -> new GitHubSites("t", "dono/repo", "main"), "nunca na main");
    }
}
