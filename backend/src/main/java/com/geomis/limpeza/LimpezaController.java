package com.geomis.limpeza;

import com.geomis.common.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Cartão "Limpeza" em Métricas → Ajustes (REGRAS.md 25). Só o admin, conferido em cada chamada. */
@RestController
@RequestMapping("/api/metricas/limpeza")
public class LimpezaController {
    public record RegraDto(String tabela, String grupo, String rotulo, String chaveDias, int padrao, boolean permiteNunca) {}

    private final LimpezaService limpeza;
    private final LimpezaConfig config;

    public LimpezaController(LimpezaService limpeza, LimpezaConfig config) {
        this.limpeza = limpeza;
        this.config = config;
    }

    private static void exigirAdmin(Authentication a) {
        if (a == null || a.getAuthorities().stream().noneMatch(g -> "ROLE_ADMIN".equals(g.getAuthority()))) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "Só o administrador vê a limpeza do banco.");
        }
    }

    @GetMapping
    public Map<String, Object> estado(Authentication auth) {
        exigirAdmin(auth);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("config", config.todos());
        out.put("regras", Catalogo.REGRAS.stream().map(r -> new RegraDto(r.tabela(), r.grupo().name(), r.rotulo(), r.chaveDias(),
                r.padrao(), r.permiteNunca())).toList());
        out.put("rodando", limpeza.rodando());
        out.put("execucoes", limpeza.ultimas(5));
        return out;
    }

    @GetMapping("/inventario")
    public List<LimpezaService.Linha> inventario(Authentication auth) {
        exigirAdmin(auth);
        return limpeza.inventario();
    }

    @PutMapping
    public Map<String, Object> salvar(Authentication auth, @RequestBody Map<String, String> novos) {
        exigirAdmin(auth);
        config.salvar(novos);
        return estado(auth);
    }

    /** "Simular agora": nunca apaga, qualquer que seja o ajuste. */
    @PostMapping("/simular")
    public LimpezaService.Rodada simular(Authentication auth) {
        exigirAdmin(auth);
        return rodar(true);
    }

    /** Executa agora no modo configurado (em dry-run, só simula). */
    @PostMapping("/executar")
    public LimpezaService.Rodada executar(Authentication auth) {
        exigirAdmin(auth);
        return rodar(config.simulacao());
    }

    private LimpezaService.Rodada rodar(boolean simular) {
        LimpezaService.Rodada r = limpeza.executar("manual", simular);
        if (r == null) throw new BusinessException(HttpStatus.CONFLICT, "Já há uma limpeza em andamento.");
        return r;
    }
}
