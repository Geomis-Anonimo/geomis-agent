package com.geomis.usuarios;

import com.geomis.auth.SenhaService;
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
                             boolean chaveAdminValida, OffsetDateTime criadoEm, boolean temSenha) {}
    /** senha = temporária: o usuário troca no primeiro acesso. */
    public record NovoUsuario(@NotBlank @Size(max = 255) String email, @Size(max = 120) String nome,
                              @NotBlank @Size(max = 200) String senha) {}
    public record SenhaTemporaria(@NotBlank @Size(max = 200) String senha) {}
    public record Nome(@NotBlank @Size(max = 120) String nome) {}
    public record Ativo(boolean ativo) {}
    public record ChaveAdmin(OffsetDateTime ate) {}
    /** trocarSenha: senha inicial ou temporária; o painel só libera depois da troca. */
    public record MeDto(String email, String nome, boolean admin, boolean trocarSenha) {}

    private final UsuarioService usuarios;
    private final SenhaService senhas;

    public UsuarioController(UsuarioService usuarios, SenhaService senhas) {
        this.usuarios = usuarios;
        this.senhas = senhas;
    }

    @GetMapping("/api/usuarios")
    public List<UsuarioDto> listar() {
        return usuarios.listar().stream().map(this::dto).toList();
    }

    @PostMapping("/api/usuarios")
    @ResponseStatus(HttpStatus.CREATED)
    public UsuarioDto criar(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody NovoUsuario req) {
        SenhaService.validar(req.email().trim().toLowerCase(), req.senha()); // antes de criar: senha ruim não deixa usuário pela metade
        AppUser u = usuarios.criar(req.email(), req.nome(), jwt.getSubject());
        senhas.temporaria(u.getEmail(), req.senha());
        return dto(u);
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

    /** Senha temporária (cadastro antigo sem senha ou "esqueci a senha"): troca obrigatória e as sessões dele caem. */
    @PutMapping("/api/usuarios/{id}/senha")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void senhaTemporaria(@PathVariable long id, @Valid @RequestBody SenhaTemporaria req) {
        String email = usuarios.emailDe(id);
        senhas.temporaria(email, req.senha());
        usuarios.revogarSessoes(email);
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
        return new MeDto(e, usuarios.nome(e), usuarios.isAdmin(e), senhas.precisaTrocar(e));
    }

    @PutMapping("/api/me/nome")
    public MeDto meuNome(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Nome req) {
        usuarios.meuNome(jwt.getSubject(), req.nome());
        return me(jwt);
    }

    private UsuarioDto dto(AppUser u) {
        return new UsuarioDto(u.getId(), u.getEmail(), u.getNome(), u.isAtivo(), u.getChaveAdminAte(),
                u.usaChaveAdmin(OffsetDateTime.now()), u.getCriadoEm(), senhas.temSenha(u.getEmail()));
    }
}
