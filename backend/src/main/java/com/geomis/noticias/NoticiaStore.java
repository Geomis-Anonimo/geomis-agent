package com.geomis.noticias;

import com.geomis.common.BusinessException;
import com.geomis.noticias.PalavraMatcher.Palavra;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * SQL do módulo Notícias. Fontes, categorias, notícias e palavras são gerais (sem dono); lida e favorita
 * são de cada usuário e SEMPRE filtradas pelo {@code owner} informado (REGRAS.md 23.1).
 */
@Repository
public class NoticiaStore {
    public record Categoria(long id, String nome, int ordem) {}
    public record Fonte(long id, String nome, String url, long categoriaId, String categoria, String idioma, boolean ativa,
                        String estado, String mensagem, int itens, Instant ultimaBusca) {}
    public record Item(long id, String titulo, String resumo, String link, long fonteId, String fonte, long categoriaId, String categoria,
                       String idioma, Instant publicadaEm, boolean lida, boolean favorita) {}
    public record PalavraCfg(long id, String palavra, Long categoriaId, boolean ativa) {}

    /** Filtro da lista. {@code leitura}: todas | nao_lidas | favoritas. Campos nulos não filtram. */
    public record Filtro(String leitura, Long categoriaId, String idioma, Long fonteId, Instant desde, Instant ate) {
        public static Filtro todas() { return new Filtro("todas", null, null, null, null, null); }
        public Filtro comDesde(Instant d) { return new Filtro(leitura, categoriaId, idioma, fonteId, d, ate); }
        Filtro semCategoria() { return new Filtro(leitura, null, idioma, fonteId, desde, ate); }
    }

    private final JdbcTemplate jdbc;

    public NoticiaStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static Timestamp ts(Instant i) { return i == null ? null : Timestamp.from(i); }
    private static Instant inst(java.sql.ResultSet rs, String col) throws java.sql.SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    // ---------- categorias ----------

    public List<Categoria> categorias() {
        return jdbc.query("SELECT id, nome, ordem FROM noticia_categoria ORDER BY ordem, lower(nome)",
                (rs, i) -> new Categoria(rs.getLong(1), rs.getString(2), rs.getInt(3)));
    }

    private static String nomeCategoria(String nome) {
        String n = nome == null ? "" : nome.trim().replaceAll("\\s+", " ");
        if (n.isEmpty() || n.length() > 40) throw new BusinessException("O nome da categoria deve ter de 1 a 40 caracteres.");
        return n;
    }

    public Categoria criarCategoria(String nome) {
        String n = nomeCategoria(nome);
        try {
            long id = jdbc.queryForObject("INSERT INTO noticia_categoria (nome, ordem) VALUES (?, (SELECT coalesce(max(ordem),0)+1 FROM noticia_categoria)) RETURNING id", Long.class, n);
            return new Categoria(id, n, 0);
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException("Já existe uma categoria com esse nome.");
        }
    }

    public void renomearCategoria(long id, String nome) {
        String n = nomeCategoria(nome);
        try {
            if (jdbc.update("UPDATE noticia_categoria SET nome = ? WHERE id = ?", n, id) == 0) throw naoEncontrada("Categoria");
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException("Já existe uma categoria com esse nome.");
        }
    }

    /** Apagar com fontes pede para mover as fontes antes (REGRAS.md 23.2). As palavras ligadas a ela saem junto. */
    public void apagarCategoria(long id) {
        Integer fontes = jdbc.queryForObject("SELECT count(*) FROM noticia_fonte WHERE categoria_id = ?", Integer.class, id);
        if (fontes != null && fontes > 0) {
            throw new BusinessException("Essa categoria tem " + fontes + (fontes == 1 ? " fonte" : " fontes") + ". Mova as fontes para outra categoria antes de apagar.");
        }
        if (jdbc.update("DELETE FROM noticia_categoria WHERE id = ?", id) == 0) throw naoEncontrada("Categoria");
    }

    // ---------- fontes ----------

    private static final String SQL_FONTE = "SELECT f.id, f.nome, f.url, f.categoria_id, c.nome, f.idioma, f.ativa, f.estado, f.mensagem, f.itens, f.ultima_busca "
            + "FROM noticia_fonte f JOIN noticia_categoria c ON c.id = f.categoria_id ";

    private static Fonte fonte(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new Fonte(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getString(5), rs.getString(6),
                rs.getBoolean(7), rs.getString(8), rs.getString(9), rs.getInt(10), inst(rs, "ultima_busca"));
    }

    public List<Fonte> fontes() {
        return jdbc.query(SQL_FONTE + "ORDER BY c.ordem, lower(f.nome)", NoticiaStore::fonte);
    }

    public Optional<Fonte> fonte(long id) {
        return jdbc.query(SQL_FONTE + "WHERE f.id = ?", NoticiaStore::fonte, id).stream().findFirst();
    }

    public record DadosFonte(String nome, String url, Long categoriaId, String idioma, Boolean ativa) {}

    private static String nomeFonte(String nome) {
        String n = nome == null ? "" : nome.trim();
        if (n.isEmpty() || n.length() > 80) throw new BusinessException("O nome da fonte deve ter de 1 a 80 caracteres.");
        return n;
    }

    private static String idioma(String i) {
        String v = i == null ? "" : i.trim().toUpperCase();
        if (!v.equals("PT") && !v.equals("EN")) throw new BusinessException("Idioma deve ser PT ou EN.");
        return v;
    }

    public Fonte criarFonte(DadosFonte d, String urlVerificada) {
        if (d.categoriaId() == null) throw new BusinessException("Escolha a categoria da fonte.");
        try {
            long id = jdbc.queryForObject("INSERT INTO noticia_fonte (nome, url, categoria_id, idioma, ativa) VALUES (?,?,?,?,?) RETURNING id", Long.class,
                    nomeFonte(d.nome()), urlVerificada, d.categoriaId(), idioma(d.idioma()), d.ativa() == null || d.ativa());
            return fonte(id).orElseThrow();
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException("Essa URL já está cadastrada ou a categoria não existe.");
        }
    }

    public Fonte editarFonte(long id, DadosFonte d, String urlVerificada) {
        Fonte atual = fonte(id).orElseThrow(() -> naoEncontrada("Fonte"));
        try {
            jdbc.update("UPDATE noticia_fonte SET nome = ?, url = ?, categoria_id = ?, idioma = ?, ativa = ? WHERE id = ?",
                    d.nome() == null ? atual.nome() : nomeFonte(d.nome()),
                    urlVerificada == null ? atual.url() : urlVerificada,
                    d.categoriaId() == null ? atual.categoriaId() : d.categoriaId(),
                    d.idioma() == null ? atual.idioma() : idioma(d.idioma()),
                    d.ativa() == null ? atual.ativa() : d.ativa(), id);
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException("Essa URL já está cadastrada ou a categoria não existe.");
        }
        return fonte(id).orElseThrow();
    }

    public void apagarFonte(long id) {
        if (jdbc.update("DELETE FROM noticia_fonte WHERE id = ?", id) == 0) throw naoEncontrada("Fonte");
    }

    public void registrarBuscaDaFonte(long id, String estado, String mensagem, int itens, Instant quando) {
        jdbc.update("UPDATE noticia_fonte SET estado = ?, mensagem = ?, itens = ?, ultima_busca = ? WHERE id = ?",
                estado, mensagem == null ? null : mensagem.substring(0, Math.min(300, mensagem.length())), itens, ts(quando), id);
    }

    // ---------- notícias ----------

    /** Grava só o que ainda não existe (chave = guid ou link normalizado, por fonte). Devolve quantas eram novas. */
    @Transactional
    public int gravar(long fonteId, List<FeedParser.Item> itens, Instant agora, Instant corte) {
        int novas = 0;
        for (FeedParser.Item it : itens) {
            if (it.publicadaEm().isBefore(corte)) continue; // fora da guarda: se entrasse, seria apagada e voltaria na busca seguinte
            novas += jdbc.update("INSERT INTO noticia (fonte_id, chave, titulo, resumo, link, publicada_em, coletada_em) VALUES (?,?,?,?,?,?,?) "
                            + "ON CONFLICT (fonte_id, chave) DO NOTHING",
                    fonteId, it.chave(), it.titulo(), it.resumo(), it.link(), ts(it.publicadaEm()), ts(agora));
        }
        return novas;
    }

    /** Retenção: apaga o que passou do corte, menos as favoritadas por qualquer usuário. */
    public int apagarAntigas(Instant corte) {
        return jdbc.update("DELETE FROM noticia n WHERE n.publicada_em < ? AND NOT EXISTS "
                + "(SELECT 1 FROM noticia_estado e WHERE e.noticia_id = n.id AND e.favorita)", ts(corte));
    }

    private static final String SQL_ITEM = "SELECT n.id, n.titulo, n.resumo, n.link, f.id, f.nome, c.id, c.nome, f.idioma, n.publicada_em, "
            + "coalesce(e.lida, false), coalesce(e.favorita, false) "
            + "FROM noticia n JOIN noticia_fonte f ON f.id = n.fonte_id JOIN noticia_categoria c ON c.id = f.categoria_id "
            + "LEFT JOIN noticia_estado e ON e.noticia_id = n.id AND e.owner = ? ";

    private static Item item(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new Item(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5), rs.getString(6), rs.getLong(7),
                rs.getString(8), rs.getString(9), inst(rs, "publicada_em"), rs.getBoolean(11), rs.getBoolean(12));
    }

    /** Monta o WHERE; os parâmetros entram em {@code p}. */
    private static String onde(Filtro f, List<Object> p) {
        StringBuilder w = new StringBuilder(" WHERE true");
        if ("nao_lidas".equals(f.leitura())) w.append(" AND coalesce(e.lida, false) = false");
        if ("favoritas".equals(f.leitura())) w.append(" AND coalesce(e.favorita, false) = true");
        if (f.categoriaId() != null) { w.append(" AND c.id = ?"); p.add(f.categoriaId()); }
        if (f.idioma() != null) { w.append(" AND f.idioma = ?"); p.add(f.idioma()); }
        if (f.fonteId() != null) { w.append(" AND f.id = ?"); p.add(f.fonteId()); }
        if (f.desde() != null) { w.append(" AND n.publicada_em >= ?"); p.add(ts(f.desde())); }
        if (f.ate() != null) { w.append(" AND n.publicada_em < ?"); p.add(ts(f.ate())); }
        return w.toString();
    }

    public List<Item> listar(String owner, Filtro f, int limite) {
        List<Object> p = new ArrayList<>();
        p.add(owner);
        String sql = SQL_ITEM + onde(f, p) + " ORDER BY n.publicada_em DESC, n.id DESC LIMIT ?";
        p.add(Math.max(1, Math.min(limite, 2000)));
        return jdbc.query(sql, NoticiaStore::item, p.toArray());
    }

    public Optional<Item> item(String owner, long id) {
        return jdbc.query(SQL_ITEM + " WHERE n.id = ?", NoticiaStore::item, owner, id).stream().findFirst();
    }

    /** Contagem por categoria respeitando os demais filtros (a categoria escolhida não restringe os chips). */
    public java.util.Map<Long, Integer> contagemPorCategoria(String owner, Filtro f) {
        List<Object> p = new ArrayList<>();
        p.add(owner);
        String sql = "SELECT c.id, count(*) FROM noticia n JOIN noticia_fonte f ON f.id = n.fonte_id JOIN noticia_categoria c ON c.id = f.categoria_id "
                + "LEFT JOIN noticia_estado e ON e.noticia_id = n.id AND e.owner = ? " + onde(f.semCategoria(), p) + " GROUP BY c.id";
        java.util.Map<Long, Integer> m = new java.util.HashMap<>();
        jdbc.query(sql, rs -> { m.put(rs.getLong(1), rs.getInt(2)); }, p.toArray());
        return m;
    }

    public int naoLidas(String owner) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM noticia n LEFT JOIN noticia_estado e ON e.noticia_id = n.id AND e.owner = ? "
                + "WHERE coalesce(e.lida, false) = false", Integer.class, owner);
        return n == null ? 0 : n;
    }

    // ---------- lida / favorita (por usuário) ----------

    public void marcarLida(String owner, long id, boolean lida) {
        garantir(id);
        jdbc.update("INSERT INTO noticia_estado (owner, noticia_id, lida) VALUES (?,?,?) ON CONFLICT (owner, noticia_id) DO UPDATE SET lida = EXCLUDED.lida", owner, id, lida);
    }

    public void marcarFavorita(String owner, long id, boolean favorita) {
        garantir(id);
        jdbc.update("INSERT INTO noticia_estado (owner, noticia_id, favorita) VALUES (?,?,?) ON CONFLICT (owner, noticia_id) DO UPDATE SET favorita = EXCLUDED.favorita", owner, id, favorita);
    }

    /** "Marcar todas como lidas" dentro do filtro atual (categoria, idioma). Devolve quantas mudaram. */
    public int marcarTodasLidas(String owner, Filtro f) {
        List<Object> p = new ArrayList<>();
        p.add(owner);
        p.add(owner);
        String sql = "INSERT INTO noticia_estado (owner, noticia_id, lida) SELECT ?, n.id, true FROM noticia n "
                + "JOIN noticia_fonte f ON f.id = n.fonte_id JOIN noticia_categoria c ON c.id = f.categoria_id "
                + "LEFT JOIN noticia_estado e ON e.noticia_id = n.id AND e.owner = ? "
                + onde(new Filtro("nao_lidas", f.categoriaId(), f.idioma(), f.fonteId(), f.desde(), f.ate()), p)
                + " ON CONFLICT (owner, noticia_id) DO UPDATE SET lida = true";
        return jdbc.update(sql, p.toArray());
    }

    private void garantir(long id) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM noticia WHERE id = ?", Integer.class, id);
        if (n == null || n == 0) throw naoEncontrada("Notícia");
    }

    // ---------- palavras-chave ----------

    public List<PalavraCfg> palavras() {
        return jdbc.query("SELECT id, palavra, categoria_id, ativa FROM noticia_palavra ORDER BY lower(palavra)",
                (rs, i) -> new PalavraCfg(rs.getLong(1), rs.getString(2), (Long) rs.getObject(3), rs.getBoolean(4)));
    }

    public List<Palavra> palavrasAtivas() {
        return palavras().stream().filter(PalavraCfg::ativa).map(p -> new Palavra(p.id(), p.palavra(), p.categoriaId())).toList();
    }

    private static String textoPalavra(String p) {
        String v = p == null ? "" : p.trim().replaceAll("\\s+", " ");
        if (v.isEmpty() || v.length() > 60) throw new BusinessException("A palavra-chave deve ter de 1 a 60 caracteres.");
        return v;
    }

    public PalavraCfg criarPalavra(String palavra, Long categoriaId) {
        String v = textoPalavra(palavra);
        Integer total = jdbc.queryForObject("SELECT count(*) FROM noticia_palavra", Integer.class);
        if (total != null && total >= 100) throw new BusinessException("Limite de 100 palavras-chave.");
        try {
            long id = jdbc.queryForObject("INSERT INTO noticia_palavra (palavra, categoria_id) VALUES (?,?) RETURNING id", Long.class, v, categoriaId);
            return new PalavraCfg(id, v, categoriaId, true);
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException("Categoria não encontrada.");
        }
    }

    public void editarPalavra(long id, String palavra, Long categoriaId, boolean todasCategorias, Boolean ativa) {
        PalavraCfg atual = palavras().stream().filter(p -> p.id() == id).findFirst().orElseThrow(() -> naoEncontrada("Palavra-chave"));
        try {
            jdbc.update("UPDATE noticia_palavra SET palavra = ?, categoria_id = ?, ativa = ? WHERE id = ?",
                    palavra == null ? atual.palavra() : textoPalavra(palavra),
                    todasCategorias ? null : categoriaId != null ? categoriaId : atual.categoriaId(),
                    ativa == null ? atual.ativa() : ativa, id);
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException("Categoria não encontrada.");
        }
    }

    public void apagarPalavra(long id) {
        if (jdbc.update("DELETE FROM noticia_palavra WHERE id = ?", id) == 0) throw naoEncontrada("Palavra-chave");
    }

    /** Quantas notícias já foram avisadas hoje por palavra (texto da palavra → total). */
    public java.util.Map<String, Integer> enviadasDesde(Instant desde) {
        java.util.Map<String, Integer> m = new java.util.HashMap<>();
        jdbc.query("SELECT palavra, count(*) FROM noticia_aviso WHERE enviado_em >= ? GROUP BY palavra",
                rs -> { m.put(rs.getString(1), rs.getInt(2)); }, ts(desde));
        return m;
    }

    // ---------- avisos ----------

    /** Candidatas ao aviso: ainda não avisadas, coletadas há pouco e publicadas há poucos dias. */
    public List<Item> candidatasAoAviso(Instant coletadasDesde, Instant publicadasDesde) {
        return jdbc.query(SQL_ITEM + " WHERE n.avisada_em IS NULL AND n.coletada_em >= ? AND n.publicada_em >= ? ORDER BY n.publicada_em",
                NoticiaStore::item, "-", ts(coletadasDesde), ts(publicadasDesde));
    }

    @Transactional
    public void marcarAvisada(long noticiaId, List<String> palavras, Instant quando) {
        jdbc.update("UPDATE noticia SET avisada_em = ? WHERE id = ?", ts(quando), noticiaId);
        for (String p : palavras) {
            jdbc.update("INSERT INTO noticia_aviso (noticia_id, palavra, enviado_em) VALUES (?,?,?) ON CONFLICT DO NOTHING", noticiaId, p, ts(quando));
        }
    }

    static BusinessException naoEncontrada(String o) {
        return new BusinessException(HttpStatus.NOT_FOUND, o + " não encontrada.");
    }
}
