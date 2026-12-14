package com.geomis.docs;

import com.geomis.usuarios.Atual;
import com.geomis.common.BusinessException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Supplier;

/** Documentos migrados para a VPS (árvore estilo VS Code). Guardados no Postgres: entram no backup. */
@Service
public class DocService {
    public static final int MAX_FILES = 5000;
    public static final int MAX_IMPORT_BATCH = 200;

    public record ImportFile(String path, String content) {}
    public record ImportResult(int created, int updated, List<String> skipped) {}
    public record SearchHit(String path, String snippet) {}

    private final DocNodeRepository repo;
    private final org.springframework.context.ApplicationEventPublisher events;

    public DocService(DocNodeRepository repo, org.springframework.context.ApplicationEventPublisher events) {
        this.repo = repo;
        this.events = events;
    }

    public List<DocEntry> tree() {
        return repo.tree();
    }

    /** Avisos do padrão de pastas para criar este caminho (DocPattern). Caminho que já existe não gera aviso. */
    public List<String> avisos(String rawPath, boolean folder) {
        String path = path(rawPath);
        return repo.existsByPath(path) ? List.of() : DocPattern.avisos(path, folder);
    }

    public DocNode read(String rawPath) {
        String path = path(rawPath);
        DocNode n = repo.findByPath(path).orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Documento não encontrado: " + path));
        if (n.isFolder()) throw new BusinessException("É uma pasta: " + path);
        return n;
    }

    @Transactional
    public DocNode write(String rawPath, String content) {
        String path = path(rawPath);
        if (!DocPaths.isTextFile(path)) throw new BusinessException("Só arquivos de texto (.md, .txt, .json, .yaml…).");
        String c = content == null ? "" : content;
        if (c.getBytes(StandardCharsets.UTF_8).length > DocPaths.MAX_FILE_BYTES) throw new BusinessException("Arquivo maior que 1 MB.");
        DocNode n = repo.findByPath(path).orElse(null);
        if (n != null && n.isFolder()) throw new BusinessException("Já existe uma pasta com esse nome.");
        if (n == null) {
            if (repo.countByFolderFalse() >= MAX_FILES) throw new BusinessException("Limite de " + MAX_FILES + " documentos.");
            ensureFolders(path);
            events.publishEvent(new DocsChanged(Atual.email())); // arquivo novo (ex.: README de projeto)
            n = new DocNode(path, false);
        }
        n.setContent(c);
        return repo.save(n);
    }

    @Transactional
    public DocNode mkdir(String rawPath) {
        String path = path(rawPath);
        if (repo.existsByPath(path)) throw new BusinessException(HttpStatus.CONFLICT, "Já existe: " + path);
        ensureFolders(path + "/x");
        events.publishEvent(new DocsChanged(Atual.email()));
        return repo.findByPath(path).orElseThrow();
    }

    @Transactional
    public int delete(String rawPath) {
        String path = path(rawPath);
        List<DocNode> nodes = repo.subtree(path);
        if (nodes.isEmpty()) throw new BusinessException(HttpStatus.NOT_FOUND, "Não encontrado: " + path);
        repo.deleteAll(nodes);
        events.publishEvent(new DocsChanged(Atual.email()));
        return nodes.size();
    }

    /** Renomeia ou move um arquivo ou pasta inteira. */
    @Transactional
    public void move(String rawFrom, String rawTo) {
        String from = path(rawFrom);
        String to = path(rawTo);
        if (to.equals(from) || to.startsWith(from + "/")) throw new BusinessException("Destino inválido.");
        if (repo.existsByPath(to)) throw new BusinessException(HttpStatus.CONFLICT, "Já existe: " + to);
        List<DocNode> nodes = repo.subtree(from);
        if (nodes.isEmpty()) throw new BusinessException(HttpStatus.NOT_FOUND, "Não encontrado: " + from);
        ensureFolders(to);
        for (DocNode n : nodes) n.setPath(to + n.getPath().substring(from.length()));
        // síncrono, na mesma transação: vínculos do board (time, projeto, tarefa, lembrete) acompanham o caminho novo
        events.publishEvent(new DocsMoved(Atual.email(), from, to));
        events.publishEvent(new DocsChanged(Atual.email()));
    }

    public List<SearchHit> search(String q, int limit) {
        String query = q == null ? "" : q.trim();
        if (query.length() < 2) return List.of();
        String esc = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return repo.search(esc.length() > 100 ? esc.substring(0, 100) : esc, PageRequest.of(0, Math.min(Math.max(limit, 1), 50)))
                .stream().map(n -> new SearchHit(n.getPath(), snippet(n.getContent(), query))).toList();
    }

    @Transactional
    public ImportResult importBatch(List<ImportFile> files, String prefix) {
        if (files == null || files.isEmpty()) return new ImportResult(0, 0, List.of());
        if (files.size() > MAX_IMPORT_BATCH) throw new BusinessException("Envie no máximo " + MAX_IMPORT_BATCH + " arquivos por vez.");
        String base = prefix == null || prefix.isBlank() ? "" : path(prefix) + "/";
        int created = 0;
        int updated = 0;
        List<String> skipped = new java.util.ArrayList<>();
        for (ImportFile f : files) {
            try {
                String p = DocPaths.normalize(base + (f.path() == null ? "" : f.path()));
                if (!DocPaths.isTextFile(p)) { skipped.add(f.path() + " (não é texto)"); continue; }
                boolean exists = repo.existsByPath(p);
                write(p, f.content());
                if (exists) updated++; else created++;
            } catch (IllegalArgumentException | BusinessException e) {
                skipped.add(f.path() + " (" + e.getMessage() + ")");
            }
        }
        return new ImportResult(created, updated, skipped);
    }

    private void ensureFolders(String filePath) {
        for (String folder : DocPaths.ancestors(filePath)) {
            DocNode existing = repo.findByPath(folder).orElse(null);
            if (existing == null) repo.save(new DocNode(folder, true));
            else if (!existing.isFolder()) throw new BusinessException("\"" + folder + "\" é um arquivo, não uma pasta.");
        }
    }

    static String snippet(String content, String q) {
        if (content == null) return "";
        int i = content.toLowerCase().indexOf(q.toLowerCase());
        if (i < 0) return content.substring(0, Math.min(160, content.length())).replaceAll("\\s+", " ");
        int start = Math.max(0, i - 60);
        int end = Math.min(content.length(), i + q.length() + 100);
        return (start > 0 ? "…" : "") + content.substring(start, end).replaceAll("\\s+", " ") + (end < content.length() ? "…" : "");
    }

    private static String path(String raw) {
        return wrap(() -> DocPaths.normalize(raw));
    }

    private static <T> T wrap(Supplier<T> s) {
        try {
            return s.get();
        } catch (IllegalArgumentException e) {
            throw new BusinessException(e.getMessage());
        }
    }
}
