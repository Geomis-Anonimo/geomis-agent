package com.geomis.docs;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.List;

/** O caminho vai no corpo ou na query (?path=), nunca no path da URL: evita problemas de encoding e traversal. */
@RestController
@RequestMapping("/api/docs")
public class DocController {

    public record EntryDto(String path, boolean folder, int size, OffsetDateTime updatedAt) {}
    public record FileDto(String path, String content, OffsetDateTime updatedAt) {}
    public record WriteRequest(@NotBlank @Size(max = 500) String path, @Size(max = 1_000_000) String content) {}
    public record PathRequest(@NotBlank @Size(max = 500) String path) {}
    public record MoveRequest(@NotBlank @Size(max = 500) String from, @NotBlank @Size(max = 500) String to) {}
    public record ImportRequest(@Size(max = 500) String prefix, List<DocService.ImportFile> files) {}
    public record CountDto(int removed) {}
    public record CheckRequest(@NotBlank @Size(max = 500) String path, boolean folder) {}
    public record CheckDto(List<String> avisos) {}

    private final DocService service;
    private final AreaAgenteService area;

    public DocController(DocService service, AreaAgenteService area) {
        this.service = service;
        this.area = area;
    }

    @GetMapping("/tree")
    public List<EntryDto> tree() {
        area.garantir(); // a área Sistema/Módulos (mantida pelo agente) nasce para cada dono (REGRAS.md 15.3)
        return service.tree().stream().map(e -> new EntryDto(e.path(), e.folder(), e.sizeBytes(), e.updatedAt())).toList();
    }

    @GetMapping("/file")
    public FileDto file(@RequestParam String path) {
        DocNode n = service.read(path);
        return new FileDto(n.getPath(), n.getContent(), n.getUpdatedAt());
    }

    @PutMapping("/file")
    public FileDto write(@Valid @RequestBody WriteRequest r) {
        DocNode n = service.write(r.path(), r.content());
        return new FileDto(n.getPath(), n.getContent(), n.getUpdatedAt());
    }

    /** Confere um caminho novo contra o padrão de pastas antes de criar (a tela pergunta se quer seguir assim). */
    @PostMapping("/check")
    public CheckDto check(@Valid @RequestBody CheckRequest r) {
        return new CheckDto(service.avisos(r.path(), r.folder()));
    }

    @PostMapping("/folder")
    public EntryDto mkdir(@Valid @RequestBody PathRequest r) {
        DocNode n = service.mkdir(r.path());
        return new EntryDto(n.getPath(), true, 0, n.getUpdatedAt());
    }

    @PostMapping("/delete")
    public CountDto delete(@Valid @RequestBody PathRequest r) {
        return new CountDto(service.delete(r.path()));
    }

    @PostMapping("/move")
    public void move(@Valid @RequestBody MoveRequest r) {
        service.move(r.from(), r.to());
    }

    @GetMapping("/search")
    public List<DocService.SearchHit> search(@RequestParam String q, @RequestParam(defaultValue = "20") int limit) {
        return service.search(q, limit);
    }

    @PostMapping("/import")
    public DocService.ImportResult importBatch(@RequestBody ImportRequest r) {
        return service.importBatch(r.files(), r.prefix());
    }
}
