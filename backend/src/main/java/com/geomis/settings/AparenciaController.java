package com.geomis.settings;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.regex.Pattern;

/**
 * Cores do painel de cada usuário (Configurações › Aparência). Guarda só a escolha (id de um preset ou "#rrggbb");
 * as cores derivadas são calculadas no navegador. Vai no app_setting, que já é separado por dono (REGRAS.md 19).
 * Vazio = padrão.
 */
@RestController
@RequestMapping("/api/aparencia")
public class AparenciaController {
    static final String FUNDO_CLARO = "aparencia_fundo_claro";
    static final String FUNDO_ESCURO = "aparencia_fundo_escuro";
    static final String DESTAQUE = "aparencia_destaque";
    private static final Pattern VALOR = Pattern.compile("^(#[0-9a-fA-F]{6}|[a-z][a-z0-9-]{0,24})?$");

    public record AparenciaDto(String fundoClaro, String fundoEscuro, String destaque) {}
    public record AparenciaRequest(@Size(max = 25) String fundoClaro, @Size(max = 25) String fundoEscuro, @Size(max = 25) String destaque) {}

    private final SettingsService settings;

    public AparenciaController(SettingsService settings) {
        this.settings = settings;
    }

    @GetMapping
    public AparenciaDto get() {
        return new AparenciaDto(settings.get(FUNDO_CLARO).orElse(""), settings.get(FUNDO_ESCURO).orElse(""), settings.get(DESTAQUE).orElse(""));
    }

    @PutMapping
    public AparenciaDto put(@Valid @RequestBody AparenciaRequest r) {
        String claro = limpo(r.fundoClaro()), escuro = limpo(r.fundoEscuro()), destaque = limpo(r.destaque());
        settings.set(FUNDO_CLARO, claro);
        settings.set(FUNDO_ESCURO, escuro);
        settings.set(DESTAQUE, destaque);
        return get();
    }

    static String limpo(String v) {
        String s = v == null ? "" : v.strip();
        if (!VALOR.matcher(s).matches()) throw new com.geomis.common.BusinessException("Cor inválida.");
        return s.startsWith("#") ? s.toLowerCase() : s;
    }
}
