package com.geomis.noticias;

import com.geomis.common.BusinessException;
import com.geomis.noticias.NoticiaStore.Categoria;
import com.geomis.noticias.NoticiaStore.Filtro;
import com.geomis.noticias.NoticiaStore.Fonte;
import com.geomis.noticias.NoticiaStore.Item;
import com.geomis.noticias.PalavraMatcher.Palavra;
import com.geomis.tools.UrlGuard;
import com.geomis.usuarios.Atual;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Módulo Notícias (REGRAS.md 23). A lista é geral; lida e favorita são de cada usuário (sempre pelo {@link Atual}).
 * Categorias, fontes, palavras e ajustes: só o admin altera (conferido aqui, a cada chamada).
 */
@RestController
@RequestMapping("/api/noticias")
public class NoticiasController {
    public record EstadoReq(Boolean lida, Boolean favorita) {}
    public record LidasReq(Long categoria, String idioma) {}
    public record NomeReq(String nome) {}
    public record FonteReq(String nome, String url, Long categoriaId, String idioma, Boolean ativa) {}
    public record PalavraReq(String palavra, Long categoriaId, Boolean todasCategorias, Boolean ativa) {}

    private final NoticiaStore store;
    private final NoticiasConfig config;
    private final BuscaService busca;
    private final AvisoService avisos;

    public NoticiasController(NoticiaStore store, NoticiasConfig config, BuscaService busca, AvisoService avisos) {
        this.store = store;
        this.config = config;
        this.busca = busca;
        this.avisos = avisos;
    }

    static boolean admin(Authentication a) {
        return a != null && a.getAuthorities().stream().anyMatch(g -> "ROLE_ADMIN".equals(g.getAuthority()));
    }

    static void exigirAdmin(Authentication a) {
        if (!admin(a)) throw new BusinessException(HttpStatus.FORBIDDEN, "Só o administrador altera fontes, categorias, palavras e ajustes de Notícias.");
    }

    static String leitura(String v) {
        return "nao_lidas".equals(v) || "favoritas".equals(v) ? v : "todas";
    }

    static String idioma(String v) {
        return "PT".equals(v) || "EN".equals(v) ? v : null;
    }

    // ---------- leitura ----------

    @GetMapping
    public Map<String, Object> listar(@RequestParam(required = false) String leitura, @RequestParam(required = false) Long categoria,
                                      @RequestParam(required = false) String idioma, @RequestParam(defaultValue = "150") int limit) {
        String dono = Atual.email();
        Filtro f = new Filtro(leitura(leitura), categoria, idioma(idioma), null, null, null);
        List<Item> itens = store.listar(dono, f, Math.min(Math.max(limit, 1), 300));
        List<Palavra> palavras = store.palavrasAtivas();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Item n : itens) out.add(dto(n, PalavraMatcher.casadas(n.titulo(), n.resumo(), n.categoriaId(), palavras)));
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("itens", out);
        r.put("contagem", store.contagemPorCategoria(dono, f));
        r.put("naoLidas", store.naoLidas(dono));
        return r;
    }

    @GetMapping("/nao-lidas")
    public Map<String, Object> naoLidas() {
        return Map.of("naoLidas", store.naoLidas(Atual.email()));
    }

    static Map<String, Object> dto(Item n, List<Palavra> casadas) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", n.id());
        m.put("titulo", n.titulo());
        m.put("resumo", n.resumo());
        m.put("link", n.link());
        m.put("fonteId", n.fonteId());
        m.put("fonte", n.fonte());
        m.put("categoriaId", n.categoriaId());
        m.put("categoria", n.categoria());
        m.put("idioma", n.idioma());
        m.put("publicadaEm", n.publicadaEm());
        m.put("lida", n.lida());
        m.put("favorita", n.favorita());
        m.put("palavras", casadas.stream().map(Palavra::texto).toList());
        return m;
    }

    @PutMapping("/{id}/estado")
    public Map<String, Object> estado(@PathVariable long id, @RequestBody EstadoReq req) {
        String dono = Atual.email();
        if (req.lida() != null) store.marcarLida(dono, id, req.lida());
        if (req.favorita() != null) store.marcarFavorita(dono, id, req.favorita());
        Item n = store.item(dono, id).orElseThrow(() -> NoticiaStore.naoEncontrada("Notícia"));
        return Map.of("lida", n.lida(), "favorita", n.favorita(), "naoLidas", store.naoLidas(dono));
    }

    @PostMapping("/lidas")
    public Map<String, Object> todasLidas(@RequestBody(required = false) LidasReq req) {
        String dono = Atual.email();
        Filtro f = new Filtro("todas", req == null ? null : req.categoria(), req == null ? null : idioma(req.idioma()), null, null, null);
        int n = store.marcarTodasLidas(dono, f);
        return Map.of("marcadas", n, "naoLidas", store.naoLidas(dono));
    }

    // ---------- painel lateral e ajustes (dados gerais) ----------

    @GetMapping("/resumo")
    public Map<String, Object> resumo() {
        String dono = Atual.email();
        List<Fonte> fontes = store.fontes();
        List<Categoria> categorias = store.categorias();
        Map<Long, String> nomeCat = new HashMap<>();
        categorias.forEach(c -> nomeCat.put(c.id(), c.nome()));
        Instant inicioDoDia = LocalDate.now(NoticiasConfig.FUSO).atStartOfDay(NoticiasConfig.FUSO).toInstant();
        Map<String, Integer> enviadas = store.enviadasDesde(inicioDoDia);

        // Contagem de notícias que casam com cada palavra ativa (entre as guardadas)
        List<Item> guardadas = store.listar(dono, Filtro.todas(), 1500);
        List<Map<String, Object>> palavras = new ArrayList<>();
        for (NoticiaStore.PalavraCfg p : store.palavras()) {
            int total = 0;
            if (p.ativa()) {
                for (Item n : guardadas) {
                    if (p.categoriaId() != null && p.categoriaId() != n.categoriaId()) continue;
                    if (PalavraMatcher.contem(n.titulo(), n.resumo(), p.palavra())) total++;
                }
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", p.id());
            m.put("palavra", p.palavra());
            m.put("categoriaId", p.categoriaId());
            m.put("categoria", p.categoriaId() == null ? null : nomeCat.get(p.categoriaId()));
            m.put("ativa", p.ativa());
            m.put("total", total);
            m.put("enviadasHoje", enviadas.getOrDefault(p.palavra(), 0));
            palavras.add(m);
        }
        int ativas = (int) fontes.stream().filter(Fonte::ativa).count();
        int ok = (int) fontes.stream().filter(f -> f.ativa() && "ok".equals(f.estado())).count();
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("naoLidas", store.naoLidas(dono));
        r.put("categorias", categorias);
        r.put("fontes", fontes);
        r.put("palavras", palavras);
        r.put("fontesAtivas", ativas);
        r.put("fontesOk", ok);
        r.put("ultimaBusca", config.ultimaBusca().orElse(null));
        r.put("buscando", busca.buscando());
        Map<String, Object> aj = new LinkedHashMap<>();
        aj.put("hora", config.hora().toString());
        aj.put("retencaoDias", config.retencaoDias());
        aj.put("ativa", config.ativa());
        aj.put("modoAviso", config.modoAviso());
        r.put("ajustes", aj);
        return r;
    }

    @PostMapping("/atualizar")
    public Map<String, Object> atualizar(Authentication auth) {
        String recusa = busca.pedirAgora(admin(auth));
        if (recusa != null) throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, recusa);
        return Map.of("iniciada", true);
    }

    @GetMapping("/previa")
    public Map<String, Object> previa(Authentication auth) {
        exigirAdmin(auth);
        return Map.of("mensagens", avisos.previa().stream().map(m -> Map.of("titulo", m.titulo(), "corpo", m.corpo())).toList());
    }

    // ---------- ajustes (admin) ----------

    @PutMapping("/ajustes")
    public Map<String, Object> ajustes(Authentication auth, @RequestBody NoticiasConfig.Ajustes req) {
        exigirAdmin(auth);
        config.salvar(req);
        return resumo();
    }

    @PostMapping("/categorias")
    public Categoria criarCategoria(Authentication auth, @RequestBody NomeReq req) {
        exigirAdmin(auth);
        return store.criarCategoria(req.nome());
    }

    @PutMapping("/categorias/{id}")
    public Map<String, Object> renomear(Authentication auth, @PathVariable long id, @RequestBody NomeReq req) {
        exigirAdmin(auth);
        store.renomearCategoria(id, req.nome());
        return Map.of("ok", true);
    }

    @DeleteMapping("/categorias/{id}")
    public Map<String, Object> apagarCategoria(Authentication auth, @PathVariable long id) {
        exigirAdmin(auth);
        store.apagarCategoria(id);
        return Map.of("ok", true);
    }

    // ---------- fontes (admin) ----------

    static String urlSegura(String url) {
        try {
            return FeedGuard.verificar(url, UrlGuard.DNS).toString();
        } catch (IllegalArgumentException e) {
            throw new BusinessException(e.getMessage());
        }
    }

    /** Cadastra e já testa o feed: devolve a fonte e quantos itens achou (ou o erro). A fonte fica cadastrada mesmo se o teste falhar. */
    @PostMapping("/fontes")
    public Map<String, Object> criarFonte(Authentication auth, @RequestBody FonteReq req) {
        exigirAdmin(auth);
        Fonte f = store.criarFonte(new NoticiaStore.DadosFonte(req.nome(), null, req.categoriaId(), req.idioma(), req.ativa()), urlSegura(req.url()));
        return Map.of("fonte", f, "teste", busca.buscarFonte(f));
    }

    @PutMapping("/fontes/{id}")
    public Map<String, Object> editarFonte(Authentication auth, @PathVariable long id, @RequestBody FonteReq req) {
        exigirAdmin(auth);
        boolean mudouUrl = req.url() != null && !req.url().isBlank();
        Fonte f = store.editarFonte(id, new NoticiaStore.DadosFonte(req.nome(), null, req.categoriaId(), req.idioma(), req.ativa()),
                mudouUrl ? urlSegura(req.url()) : null);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("fonte", f);
        if (mudouUrl) r.put("teste", busca.buscarFonte(f));
        return r;
    }

    @PostMapping("/fontes/{id}/testar")
    public Map<String, Object> testar(Authentication auth, @PathVariable long id) {
        exigirAdmin(auth);
        Fonte f = store.fonte(id).orElseThrow(() -> NoticiaStore.naoEncontrada("Fonte"));
        return Map.of("teste", busca.buscarFonte(f));
    }

    @DeleteMapping("/fontes/{id}")
    public Map<String, Object> apagarFonte(Authentication auth, @PathVariable long id) {
        exigirAdmin(auth);
        store.apagarFonte(id);
        return Map.of("ok", true);
    }

    // ---------- palavras-chave (admin) ----------

    @PostMapping("/palavras")
    public NoticiaStore.PalavraCfg criarPalavra(Authentication auth, @RequestBody PalavraReq req) {
        exigirAdmin(auth);
        return store.criarPalavra(req.palavra(), Boolean.TRUE.equals(req.todasCategorias()) ? null : req.categoriaId());
    }

    @PutMapping("/palavras/{id}")
    public Map<String, Object> editarPalavra(Authentication auth, @PathVariable long id, @RequestBody PalavraReq req) {
        exigirAdmin(auth);
        store.editarPalavra(id, req.palavra(), req.categoriaId(), Boolean.TRUE.equals(req.todasCategorias()), req.ativa());
        return Map.of("ok", true);
    }

    @DeleteMapping("/palavras/{id}")
    public Map<String, Object> apagarPalavra(Authentication auth, @PathVariable long id) {
        exigirAdmin(auth);
        store.apagarPalavra(id);
        return Map.of("ok", true);
    }
}
