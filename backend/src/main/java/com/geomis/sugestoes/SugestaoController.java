package com.geomis.sugestoes;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Módulo Sugestões (REGRAS.md 20): todos os logados; o serviço decide o que cada um vê e pode fazer. */
@RestController
@RequestMapping("/api/sugestoes")
public class SugestaoController {

    public record NovaSugestao(@NotBlank @Size(max = SugestaoService.MAX_TEXTO) String texto) {}

    private final SugestaoService sugestoes;

    public SugestaoController(SugestaoService sugestoes) {
        this.sugestoes = sugestoes;
    }

    @GetMapping
    public List<SugestaoService.Sugestao> listar(@AuthenticationPrincipal Jwt jwt) {
        return sugestoes.listar(jwt.getSubject());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SugestaoService.Sugestao criar(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody NovaSugestao req) {
        return sugestoes.criar(jwt.getSubject(), req.texto());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void apagar(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        sugestoes.apagar(jwt.getSubject(), id);
    }
}
