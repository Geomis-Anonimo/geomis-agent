package com.geomis.usuarios;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Módulo Usuários (só admin: SecurityConfig exige ROLE_ADMIN em /api/usuarios/**).
 * /api/pessoas é o diretório que todos veem (para compartilhar conversas): só nome e e-mail.
 */
@RestController
public class UsuarioController {

    public record UsuarioDto(Long id, String email, String nome, boolean ativo, OffsetDateTime chaveAdminAte,
                             boolean chaveAdminValida, OffsetDateTime criadoEm) {}
    public record NovoUsuario(@NotBlank @Size(max = 255) String email, @Size(max = 120) String nome) {}
    public record Nome(@NotBlank @Size(max = 120) String nome) {}
    public record Ativo(boolean ativo) {}
    public record ChaveAdmin(OffsetDateTime ate) {}
    public record MeDto(String email, String nome, boolean admin) {}

    private final UsuarioService usuarios;

    public UsuarioController(UsuarioService usuarios) {
        this.usuarios = usuarios;
    }

    @GetMapping("/api/usuarios")
    public List<UsuarioDto> listar() {
        return usuarios.listar().stream().map(UsuarioController::dto).toList();
    }

    @PostMapping("/api/usuarios")
    @ResponseStatus(HttpStatus.CREATED)
    public UsuarioDto criar(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody NovoUsuario req) {
        return dto(usuarios.criar(req.email(), req.nome(), jwt.getSubject()));
    }

    @PutMapping("/api/usuarios/{id}/nome")
    public UsuarioDto renomear(@PathVariable long id, @Valid @RequestBody Nome req) {
        return dto(usuarios.renomear(id, req.nome()));
    }

    @PutMapping("/api/usuarios/{id}/ativo")
    public UsuarioDto ativo(@PathVariable long id, @RequestBody Ativo req) {
        return dto(usuarios.ativo(id, req.ativo()));
    }

    @PutMapping("/api/usuarios/{id}/chave-admin")
    public UsuarioDto chaveAdmin(@PathVariable long id, @RequestBody ChaveAdmin req) {
        return dto(usuarios.chaveAdmin(id, req.ate()));
    }

    @DeleteMapping("/api/usuarios/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remover(@PathVariable long id) {
        usuarios.remover(id);
    }

    @GetMapping("/api/pessoas")
    public List<UsuarioService.Pessoa> pessoas() {
        return usuarios.diretorio();
    }

    @GetMapping("/api/me")
    public MeDto me(@AuthenticationPrincipal Jwt jwt) {
        String e = jwt.getSubject();
        return new MeDto(e, usuarios.nome(e), usuarios.isAdmin(e));
    }

    @PutMapping("/api/me/nome")
    public MeDto meuNome(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Nome req) {
        usuarios.meuNome(jwt.getSubject(), req.nome());
        return me(jwt);
    }

    private static UsuarioDto dto(AppUser u) {
        return new UsuarioDto(u.getId(), u.getEmail(), u.getNome(), u.isAtivo(), u.getChaveAdminAte(),
                u.usaChaveAdmin(OffsetDateTime.now()), u.getCriadoEm());
    }
}
