package com.geomis.sites;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/sites")
public class SiteController {

    public record SiteDto(Long id, String slug, String titulo, String acesso, String ultimoCommit,
                          OffsetDateTime sincronizadoEm, OffsetDateTime atualizadoEm, boolean github) {}
    public record FileDto(String path, int size, OffsetDateTime updatedAt) {}
    public record FileContentDto(String path, String content, OffsetDateTime updatedAt) {}
    public record CreateRequest(@NotBlank @Size(max = 40) String slug, @Size(max = 120) String titulo) {}
    public record RenameRequest(@NotBlank @Size(max = 120) String titulo) {}
    public record AccessRequest(@NotBlank String acesso, @Size(max = 200) String senha) {}
    public record WriteRequest(@NotBlank @Size(max = 200) String path, @Size(max = 600_000) String content) {}
    public record PathRequest(@NotBlank @Size(max = 200) String path) {}
    public record VersaoDto(Long id, int size, OffsetDateTime createdAt) {}
    public record RestoreRequest(@NotBlank @Size(max = 200) String path, @NotNull Long versao) {}
    public record VersionRequest(@Size(max = 150) String mensagem) {}
    public record CommitDto(String sha) {}
    public record CodeDto(String code) {}

    private final SiteService service;

    public SiteController(SiteService service) {
        this.service = service;
    }

    @GetMapping
    public List<SiteDto> list() {
        return service.list().stream().map(this::dto).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SiteDto create(@Valid @RequestBody CreateRequest r) {
        return dto(service.create(r.slug(), r.titulo()));
    }

    @PutMapping("/{slug}/titulo")
    public SiteDto rename(@PathVariable String slug, @Valid @RequestBody RenameRequest r) {
        return dto(service.rename(slug, r.titulo()));
    }

    @PutMapping("/{slug}/acesso")
    public SiteDto access(@PathVariable String slug, @Valid @RequestBody AccessRequest r) {
        return dto(service.setAccess(slug, r.acesso(), r.senha()));
    }

    @DeleteMapping("/{slug}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String slug) {
        service.delete(slug);
    }

    @GetMapping("/{slug}/files")
    public List<FileDto> files(@PathVariable String slug) {
        return service.files(slug).stream().map(f -> new FileDto(f.getPath(), f.getContent().length(), f.getUpdatedAt())).toList();
    }

    @GetMapping("/{slug}/file")
    public FileContentDto read(@PathVariable String slug, @RequestParam String path) {
        SiteFile f = service.readFile(slug, path);
        return new FileContentDto(f.getPath(), f.getContent(), f.getUpdatedAt());
    }

    @PutMapping("/{slug}/file")
    public FileContentDto write(@PathVariable String slug, @Valid @RequestBody WriteRequest r) {
        SiteFile f = service.writeFile(slug, r.path(), r.content());
        return new FileContentDto(f.getPath(), f.getContent(), f.getUpdatedAt());
    }

    @PostMapping("/{slug}/file/delete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteFile(@PathVariable String slug, @Valid @RequestBody PathRequest r) {
        service.deleteFile(slug, r.path());
    }

    @GetMapping("/{slug}/file/versoes")
    public List<VersaoDto> versions(@PathVariable String slug, @RequestParam String path) {
        return service.versions(slug, path).stream().map(v -> new VersaoDto(v.getId(), v.getSize(), v.getCreatedAt())).toList();
    }

    /** O clique do dono no painel é a própria aprovação. */
    @PostMapping("/{slug}/file/restaurar")
    public FileContentDto restore(@PathVariable String slug, @Valid @RequestBody RestoreRequest r) {
        SiteFile f = service.restoreVersion(slug, r.path(), r.versao()).arquivo();
        return new FileContentDto(f.getPath(), f.getContent(), f.getUpdatedAt());
    }

    @PostMapping("/{slug}/versao")
    public CommitDto version(@PathVariable String slug, @Valid @RequestBody VersionRequest r) {
        return new CommitDto(service.saveVersion(slug, r.mensagem()));
    }

    /** Dono logado no painel ganha um código de 60 s para entrar no site com acesso "login". */
    @PostMapping("/{slug}/sso-code")
    public CodeDto sso(@PathVariable String slug) {
        return new CodeDto(service.issueSsoCode(slug));
    }

    private SiteDto dto(Site s) {
        return new SiteDto(s.getId(), s.getSlug(), s.getTitulo(), s.getAcesso(), s.getUltimoCommit(), s.getSincronizadoEm(),
                s.getAtualizadoEm(), service.githubConfigured());
    }
}
