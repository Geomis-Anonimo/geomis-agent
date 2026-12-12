package com.geomis.usuarios;

import jakarta.persistence.*;
import org.hibernate.SessionFactory;
import org.hibernate.annotations.TenantId;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Prova, nesta versão do Hibernate, o que o isolamento entre usuários assume (REGRAS.md 19):
 * consulta filtrada, busca por id filtrada, dono preenchido ao gravar e o sistema enxergando tudo.
 */
class TenantIsolamentoTest {

    @Entity(name = "Nota")
    @Table(name = "nota")
    public static class Nota {
        @Id @GeneratedValue(strategy = GenerationType.IDENTITY) Long id;
        @TenantId String owner;
        String texto;
        public Nota() {}
        Nota(String texto) { this.texto = texto; }
    }

    static SessionFactory sf;

    @BeforeAll
    static void init() {
        sf = new Configuration()
                .addAnnotatedClass(Nota.class)
                .setProperty(AvailableSettings.JAKARTA_JDBC_URL, "jdbc:h2:mem:tenant;DB_CLOSE_DELAY=-1")
                .setProperty(AvailableSettings.HBM2DDL_AUTO, "create-drop")
                .setProperty(AvailableSettings.SHOW_SQL, "false")
                .setCurrentTenantIdentifierResolver(new TenantResolver())
                .buildSessionFactory();
    }

    @AfterAll
    static void fim() { sf.close(); }

    static Long grava(String email, String texto) {
        return Atual.como(email, () -> sf.fromTransaction(s -> { Nota n = new Nota(texto); s.persist(n); return n.id; }));
    }

    @Test
    void cadaUmVeSoOSeu() {
        Long a = grava("a@x.com", "da A");
        Long b = grava("b@x.com", "da B");

        List<String> daA = Atual.como("a@x.com", () -> sf.fromSession(s ->
                s.createSelectionQuery("select n.texto from Nota n", String.class).list()));
        assertTrue(daA.contains("da A"));
        assertFalse(daA.contains("da B"));

        // busca por id de outro usuário não encontra
        assertNull(Atual.como("a@x.com", () -> sf.fromSession(s -> s.find(Nota.class, b))));
        assertNotNull(Atual.como("a@x.com", () -> sf.fromSession(s -> s.find(Nota.class, a))));

        // o dono vem do contexto ao gravar
        assertEquals("b@x.com", Atual.sistema(() -> sf.fromSession(s -> s.find(Nota.class, b).owner)));
    }

    @Test
    void sistemaEnxergaTodos() {
        grava("c@x.com", "da C");
        grava("d@x.com", "da D");
        List<String> todas = Atual.sistema(() -> sf.fromSession(s ->
                s.createSelectionQuery("select n.texto from Nota n", String.class).list()));
        assertTrue(todas.containsAll(List.of("da C", "da D")));
    }

    @Test
    void naoAlteraLinhaDeOutroUsuario() {
        Long b = grava("e@x.com", "original");
        int n = Atual.como("f@x.com", () -> sf.fromTransaction(s ->
                s.createMutationQuery("update Nota set texto = 'mexi' where id = :id").setParameter("id", b).executeUpdate()));
        assertEquals(0, n);
        assertEquals("original", Atual.sistema(() -> sf.fromSession(s -> s.find(Nota.class, b).texto)));
    }
}
