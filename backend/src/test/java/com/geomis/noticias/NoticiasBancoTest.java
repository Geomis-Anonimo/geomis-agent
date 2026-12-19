package com.geomis.noticias;

import com.geomis.common.BusinessException;
import com.geomis.noticias.NoticiaStore.Filtro;
import com.geomis.noticias.NoticiaStore.Fonte;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** SQL e fluxo do módulo Notícias num Postgres de verdade. Sem Docker, é pulado. */
@Testcontainers(disabledWithoutDocker = true)
class NoticiasBancoTest {
    static final PostgreSQLContainer PG = new PostgreSQLContainer("postgres:16-alpine");
    static JdbcTemplate jdbc;

    static {
        if (DockerClientFactory.instance().isDockerAvailable()) {
            PG.start();
            Flyway.configure().dataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword()).locations("classpath:db/migration").load().migrate();
            jdbc = new JdbcTemplate(new DriverManagerDataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword()));
        }
    }

    NoticiaStore store;
    NoticiasConfig config;
    final Instant agora = Instant.now();

    @BeforeEach
    void prepara() {
        for (String t : new String[]{"noticia_aviso", "noticia_estado", "noticia_palavra", "noticia"}) jdbc.update("DELETE FROM " + t);
        jdbc.update("UPDATE noticia_fonte SET estado = 'aguardando', mensagem = NULL, itens = 0, ultima_busca = NULL");
        jdbc.update("DELETE FROM noticia_config WHERE chave = 'ultima_busca'");
        jdbc.update("UPDATE noticia_config SET valor = CASE chave WHEN 'hora' THEN '06:00' WHEN 'retencao_dias' THEN '30' WHEN 'ativa' THEN 'true' ELSE 'busca' END");
        store = new NoticiaStore(jdbc);
        config = new NoticiasConfig(jdbc);
    }

    static FeedParser.Item item(String chave, String titulo, Instant quando) {
        return new FeedParser.Item(chave, titulo, "resumo de " + titulo, "https://exemplo.com/" + chave, quando);
    }

    long fonteId(String nome) {
        return store.fontes().stream().filter(f -> f.nome().equals(nome)).findFirst().orElseThrow().id();
    }

    @Test
    void primeiraExecucaoTemCategoriasEFontesIniciais() {
        assertEquals(List.of("Segurança", "Brasil", "Mundo", "Nuvem e dev", "Linguagens", "Cinema"), store.categorias().stream().map(c -> c.nome()).toList());
        assertEquals(16, store.fontes().size());
        Fonte tecnoblog = store.fontes().stream().filter(f -> f.nome().equals("Tecnoblog")).findFirst().orElseThrow();
        assertEquals("https://tecnoblog.net/feed/", tecnoblog.url());
        assertEquals("PT", tecnoblog.idioma());
        assertEquals("Brasil", tecnoblog.categoria());
        long cinema = store.categorias().stream().filter(c -> c.nome().equals("Cinema")).findFirst().orElseThrow().id();
        assertTrue(store.fontes().stream().noneMatch(f -> f.categoriaId() == cinema), "Cinema vem sem fontes");
        assertEquals("06:00", config.hora().toString());
        assertEquals(30, config.retencaoDias());
        assertEquals("busca", config.modoAviso());
    }

    @Test
    void semDuplicadas() {
        long f = fonteId("Go");
        Instant corte = agora.minus(Duration.ofDays(30));
        var itens = List.of(item("g1", "Um", agora), item("g2", "Dois", agora));
        assertEquals(2, store.gravar(f, itens, agora, corte));
        assertEquals(0, store.gravar(f, itens, agora, corte), "mesmo guid não entra de novo");
        assertEquals(1, store.gravar(f, List.of(item("g1", "Um", agora), item("g3", "Três", agora)), agora, corte));
        assertEquals(3, store.listar("a@x.com", Filtro.todas(), 100).size());
    }

    @Test
    void itemMaisAntigoQueAGuardaNaoEntra() {
        long f = fonteId("Go");
        assertEquals(0, store.gravar(f, List.of(item("velho", "Velho", agora.minus(Duration.ofDays(400)))), agora, agora.minus(Duration.ofDays(30))));
    }

    @Test
    void retencaoApagaAntigasMasFavoritasFicam() {
        long f = fonteId("Go");
        Instant velha = agora.minus(Duration.ofDays(40));
        Instant corteAgora = agora.minus(Duration.ofDays(60)); // para conseguir inserir as antigas
        store.gravar(f, List.of(item("nova", "Nova", agora), item("velha", "Velha", velha), item("velha-fav", "Velha favorita", velha),
                item("velha-fav-outro", "Favorita de outro usuário", velha)), agora, corteAgora);
        long idFav = store.listar("a@x.com", Filtro.todas(), 100).stream().filter(i -> i.titulo().equals("Velha favorita")).findFirst().orElseThrow().id();
        long idFavOutro = store.listar("a@x.com", Filtro.todas(), 100).stream().filter(i -> i.titulo().startsWith("Favorita de outro")).findFirst().orElseThrow().id();
        store.marcarFavorita("a@x.com", idFav, true);
        store.marcarFavorita("b@x.com", idFavOutro, true);

        int apagadas = store.apagarAntigas(agora.minus(Duration.ofDays(30)));
        assertEquals(1, apagadas, "só a velha sem estrela");
        var restam = store.listar("a@x.com", Filtro.todas(), 100).stream().map(i -> i.titulo()).toList();
        assertEquals(3, restam.size());
        assertTrue(restam.contains("Velha favorita") && restam.contains("Favorita de outro usuário") && restam.contains("Nova"));
        // tirar a estrela libera para a próxima retenção
        store.marcarFavorita("a@x.com", idFav, false);
        assertEquals(1, store.apagarAntigas(agora.minus(Duration.ofDays(30))));
    }

    @Test
    void lidaEFavoritaSaoPorUsuario() {
        long f = fonteId("Go");
        store.gravar(f, List.of(item("1", "Um", agora), item("2", "Dois", agora.minusSeconds(60))), agora, agora.minus(Duration.ofDays(30)));
        long um = store.listar("ana@x.com", Filtro.todas(), 10).get(0).id();
        store.marcarLida("ana@x.com", um, true);
        store.marcarFavorita("ana@x.com", um, true);
        assertEquals(1, store.naoLidas("ana@x.com"));
        assertEquals(2, store.naoLidas("bia@x.com"), "a leitura da Ana não afeta a Bia");
        assertTrue(store.listar("bia@x.com", new Filtro("favoritas", null, null, null, null, null), 10).isEmpty());
        assertEquals(1, store.listar("ana@x.com", new Filtro("favoritas", null, null, null, null, null), 10).size());
        assertEquals(1, store.listar("ana@x.com", new Filtro("nao_lidas", null, null, null, null, null), 10).size());
        assertThrows(BusinessException.class, () -> store.marcarLida("ana@x.com", 999_999, true));
    }

    @Test
    void marcarTodasComoLidasRespeitaCategoria() {
        store.gravar(fonteId("Go"), List.of(item("1", "Go um", agora), item("2", "Go dois", agora)), agora, agora.minus(Duration.ofDays(30)));
        store.gravar(fonteId("Tecnoblog"), List.of(item("3", "Tec um", agora)), agora, agora.minus(Duration.ofDays(30)));
        long linguagens = store.categorias().stream().filter(c -> c.nome().equals("Linguagens")).findFirst().orElseThrow().id();
        assertEquals(2, store.marcarTodasLidas("ana@x.com", new Filtro("todas", linguagens, null, null, null, null)));
        assertEquals(1, store.naoLidas("ana@x.com"));
        assertEquals(3, store.naoLidas("bia@x.com"));
        store.marcarTodasLidas("ana@x.com", Filtro.todas());
        assertEquals(0, store.naoLidas("ana@x.com"));
    }

    @Test
    void contagemPorCategoriaEFiltroDeIdioma() {
        store.gravar(fonteId("Go"), List.of(item("1", "Go um", agora)), agora, agora.minus(Duration.ofDays(30)));
        store.gravar(fonteId("Tecnoblog"), List.of(item("3", "Tec um", agora), item("4", "Tec dois", agora)), agora, agora.minus(Duration.ofDays(30)));
        var cont = store.contagemPorCategoria("ana@x.com", Filtro.todas());
        assertEquals(3, cont.values().stream().mapToInt(Integer::intValue).sum());
        var soPt = store.listar("ana@x.com", new Filtro("todas", null, "PT", null, null, null), 10);
        assertEquals(2, soPt.size());
        assertTrue(soPt.stream().allMatch(i -> i.idioma().equals("PT")));
    }

    @Test
    void categoriasCrud() {
        long fonte = fonteId("Go");
        long linguagens = store.fontes().stream().filter(f -> f.id() == fonte).findFirst().orElseThrow().categoriaId();
        var e = assertThrows(BusinessException.class, () -> store.apagarCategoria(linguagens));
        assertTrue(e.getMessage().contains("Mova as fontes"));
        var nova = store.criarCategoria("Games");
        assertThrows(BusinessException.class, () -> store.criarCategoria("games"), "nome repetido (sem diferenciar maiúsculas)");
        store.renomearCategoria(nova.id(), "Jogos");
        assertTrue(store.categorias().stream().anyMatch(c -> c.nome().equals("Jogos")));
        store.apagarCategoria(nova.id());
        assertTrue(store.categorias().stream().noneMatch(c -> c.nome().equals("Jogos")));
    }

    // ---------- busca completa com transporte simulado ----------

    static final byte[] RSS_OK = ("<rss><channel>"
            + "<item><title>Falha CVE-2026-9 no Java</title><link>https://exemplo.com/a</link><guid>a</guid><description>patch urgente</description>"
            + "<pubDate>" + DateTimeFormatter.RFC_1123_DATE_TIME.format(Instant.now().atOffset(ZoneOffset.UTC)) + "</pubDate></item>"
            + "<item><title>Receita de bolo</title><link>https://exemplo.com/b</link><guid>b</guid><description>nada a ver</description>"
            + "<pubDate>" + DateTimeFormatter.RFC_1123_DATE_TIME.format(Instant.now().atOffset(ZoneOffset.UTC)) + "</pubDate></item>"
            + "</channel></rss>").getBytes(StandardCharsets.UTF_8);

    record Envio(String admin, AvisoMensagem.Mensagem msg) {}

    @Test
    void fonteComErroNaoInterrompeAsOutrasEAvisoSaiUmaVezSo() {
        // Todas as fontes dão certo, menos o BleepingComputer (403) e o Rust (fora do ar)
        FeedFetcher.Transporte t = (uri, ua, timeout) -> {
            if (uri.getHost().contains("bleepingcomputer")) return new FeedFetcher.Resposta(403, null, null, 0, new ByteArrayInputStream(new byte[0]));
            if (uri.getHost().contains("rust-lang")) throw new IOException("fora");
            return new FeedFetcher.Resposta(200, null, null, RSS_OK.length, new ByteArrayInputStream(RSS_OK));
        };
        FeedFetcher fetcher = new FeedFetcher(t, h -> new InetAddress[]{InetAddress.getByName("8.8.8.8")}, Duration.ofSeconds(5));
        List<Envio> enviados = new ArrayList<>();
        AvisoService avisos = new AvisoService(store, config, (admin, m) -> { enviados.add(new Envio(admin, m)); return true; }, Set.of("admin@x.com"));
        BuscaService busca = new BuscaService(store, config, fetcher, avisos);

        long seguranca = store.categorias().stream().filter(c -> c.nome().equals("Segurança")).findFirst().orElseThrow().id();
        store.criarPalavra("java", null);
        store.criarPalavra("cve", seguranca);

        assertTrue(busca.executar());
        var fontes = store.fontes();
        assertEquals("bloqueado", fontes.stream().filter(f -> f.nome().equals("BleepingComputer")).findFirst().orElseThrow().estado());
        assertEquals("erro", fontes.stream().filter(f -> f.nome().equals("Rust")).findFirst().orElseThrow().estado());
        assertEquals(14, fontes.stream().filter(f -> f.estado().equals("ok")).count(), "as outras 14 funcionaram");
        assertTrue(config.ultimaBusca().isPresent());

        // 14 fontes com a mesma notícia: "java" casa em todas; "cve" só nas de Segurança. UMA mensagem na busca, para o admin.
        assertEquals(1, enviados.size(), "uma mensagem por busca");
        String corpo = enviados.get(0).msg().corpo();
        assertEquals("admin@x.com", enviados.get(0).admin());
        assertTrue(corpo.contains("• [cve, java] Falha CVE-2026-9 no Java — The Hacker News"), corpo);
        assertTrue(corpo.contains("• [java] Falha CVE-2026-9 no Java — Tecnoblog"), corpo);
        assertFalse(corpo.contains("Receita de bolo"));

        // Segunda busca: nada novo, nada a avisar; a mesma notícia nunca é avisada duas vezes
        assertTrue(busca.executar());
        assertEquals(1, enviados.size());
        assertEquals(0, avisos.avisarNovas());
        assertFalse(store.enviadasDesde(agora.minusSeconds(3600)).isEmpty());
    }

    @Test
    void semPalavraOuSemAcertoNaoEnviaNada() {
        List<Envio> enviados = new ArrayList<>();
        AvisoService avisos = new AvisoService(store, config, (admin, m) -> { enviados.add(new Envio(admin, m)); return true; }, Set.of("admin@x.com"));
        store.gravar(fonteId("Go"), List.of(item("1", "Go 1.26", agora)), agora, agora.minus(Duration.ofDays(30)));
        assertEquals(0, avisos.avisarNovas(), "sem palavras-chave");
        store.criarPalavra("kubernetes", null);
        assertEquals(0, avisos.avisarNovas(), "palavra sem acerto");
        assertTrue(enviados.isEmpty());
    }

    @Test
    void falhaNoEnvioMantemParaTentarDepoisENaoDuplica() {
        boolean[] funciona = {false};
        List<Envio> enviados = new ArrayList<>();
        AvisoService avisos = new AvisoService(store, config, (admin, m) -> { if (funciona[0]) enviados.add(new Envio(admin, m)); return funciona[0]; }, Set.of("admin@x.com"));
        store.gravar(fonteId("Go"), List.of(item("1", "Go 1.26 e Java", agora)), agora, agora.minus(Duration.ofDays(30)));
        store.criarPalavra("java", null);
        assertEquals(0, avisos.avisarNovas());
        funciona[0] = true;
        assertEquals(1, avisos.avisarNovas());
        assertEquals(0, avisos.avisarNovas());
        assertEquals(1, enviados.size());
    }

    @Test
    void modoUmaMensagemPorNoticia() {
        List<Envio> enviados = new ArrayList<>();
        AvisoService avisos = new AvisoService(store, config, (admin, m) -> { enviados.add(new Envio(admin, m)); return true; }, Set.of("admin@x.com"));
        store.gravar(fonteId("Go"), List.of(item("1", "Java um", agora), item("2", "Java dois", agora)), agora, agora.minus(Duration.ofDays(30)));
        store.criarPalavra("java", null);
        config.salvar(new NoticiasConfig.Ajustes(null, null, null, "noticia"));
        assertEquals(2, avisos.avisarNovas());
        assertEquals(2, enviados.size());
    }

    @Test
    void noticiaAntigaOuColetadaHaMuitoTempoNaoViraAviso() {
        List<Envio> enviados = new ArrayList<>();
        AvisoService avisos = new AvisoService(store, config, (admin, m) -> { enviados.add(new Envio(admin, m)); return true; }, Set.of("admin@x.com"));
        store.gravar(fonteId("Go"), List.of(item("1", "Java antigo", agora.minus(Duration.ofDays(10)))), agora, agora.minus(Duration.ofDays(30)));
        store.criarPalavra("java", null);
        assertEquals(0, avisos.avisarNovas(), "publicada há 10 dias: não é novidade");
        assertTrue(enviados.isEmpty());
    }

    @Test
    void ajustesValidam() {
        config.salvar(new NoticiasConfig.Ajustes("07:30", 15, false, "noticia"));
        assertEquals("07:30", config.hora().toString());
        assertEquals(15, config.retencaoDias());
        assertFalse(config.ativa());
        assertEquals("noticia", config.modoAviso());
        assertThrows(BusinessException.class, () -> config.salvar(new NoticiasConfig.Ajustes("25:99", null, null, null)));
        assertThrows(BusinessException.class, () -> config.salvar(new NoticiasConfig.Ajustes(null, 0, null, null)));
        assertThrows(BusinessException.class, () -> config.salvar(new NoticiasConfig.Ajustes(null, null, null, "tudo")));
        config.salvar(new NoticiasConfig.Ajustes("06:00", 30, true, "busca"));
    }

    // ---------- chat ----------

    @Test
    void chatListaNoMaximoDezEFiltraPorPalavraCategoriaEPeriodo() {
        List<FeedParser.Item> muitas = new ArrayList<>();
        for (int i = 0; i < 15; i++) muitas.add(item("j" + i, "Java " + i + " lançado", agora.minusSeconds(i)));
        muitas.add(item("x", "Receita de bolo", agora));
        store.gravar(fonteId("Go"), muitas, agora, agora.minus(Duration.ofDays(30)));
        store.gravar(fonteId("Krebs on Security"), List.of(item("k", "Alerta CVE-2026-7", agora)), agora, agora.minus(Duration.ofDays(30)));
        var skill = new NoticiasSkills().listarNoticiasSkill(store);
        var ctx = new com.geomis.tools.InternalSkill.Context("c", "web");

        String r = com.geomis.usuarios.Atual.como("ana@x.com", () -> skill.run(java.util.Map.of("palavras", List.of("java", "CVE"), "periodo", "semana"), ctx));
        long itens = r.lines().filter(l -> l.matches("^\\d+\\. .*")).count();
        assertEquals(10, itens, r);
        assertTrue(r.contains("Mostrando 10 de 16"), r);
        assertTrue(r.contains("[java]"), "selo da palavra que casou");
        assertTrue(r.contains("https://exemplo.com/"), "link");
        assertTrue(r.contains("EN"), "idioma");
        assertFalse(r.contains("Receita de bolo"));

        String seg = com.geomis.usuarios.Atual.como("ana@x.com", () -> skill.run(java.util.Map.of("categoria", "seguranca", "palavras", List.of("cve")), ctx));
        assertTrue(seg.contains("Alerta CVE-2026-7") && seg.contains("[cve]") && !seg.contains("Java 1"), seg);
        String cinema = com.geomis.usuarios.Atual.como("ana@x.com", () -> skill.run(java.util.Map.of("categoria", "Cinema", "periodo", "semana"), ctx));
        assertTrue(cinema.startsWith("Nenhuma notícia"), cinema);
        String inexistente = com.geomis.usuarios.Atual.como("ana@x.com", () -> skill.run(java.util.Map.of("categoria", "Esportes"), ctx));
        assertTrue(inexistente.contains("Categorias:"), inexistente);
        assertThrows(BusinessException.class, () -> com.geomis.usuarios.Atual.como("ana@x.com", () -> skill.run(java.util.Map.of("periodo", "ano"), ctx)));
    }

    @Test
    void chatFavoritaPorUsuario() {
        store.gravar(fonteId("Go"), List.of(item("1", "Go 1.26", agora)), agora, agora.minus(Duration.ofDays(30)));
        long id = store.listar("ana@x.com", Filtro.todas(), 10).get(0).id();
        var fav = new NoticiasSkills().favoritarNoticiaSkill(store);
        var ctx = new com.geomis.tools.InternalSkill.Context("c", "web");
        String r = com.geomis.usuarios.Atual.como("ana@x.com", () -> fav.run(java.util.Map.of("id", id), ctx));
        assertTrue(r.contains("Favoritada"), r);
        assertEquals(1, store.listar("ana@x.com", new Filtro("favoritas", null, null, null, null, null), 10).size());
        assertTrue(store.listar("bia@x.com", new Filtro("favoritas", null, null, null, null, null), 10).isEmpty());
        assertThrows(BusinessException.class, () -> com.geomis.usuarios.Atual.como("ana@x.com", () -> fav.run(java.util.Map.of("id", 999_999L), ctx)));
    }
}
