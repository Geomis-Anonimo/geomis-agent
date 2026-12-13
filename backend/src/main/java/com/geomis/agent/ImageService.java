package com.geomis.agent;

import com.geomis.common.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.*;

/**
 * Imagens do chat do painel (REGRAS.md 13.2.3): JPEG, PNG, GIF ou WebP, até 5 MB, até 5 por mensagem.
 * O formato vem dos primeiros bytes do arquivo, nunca do nome nem do tipo que o navegador diz.
 */
@Service
public class ImageService {
    private static final Logger log = LoggerFactory.getLogger(ImageService.class);

    public static final int MAX_BYTES = 5 * 1024 * 1024;
    public static final int MAX_PER_MESSAGE = 5;

    /** Imagem pronta para o agente. */
    public record Loaded(String nome, String mime, String base64) {}

    private final ImageRepository repo;

    public ImageService(ImageRepository repo) {
        this.repo = repo;
    }

    @Transactional
    public Image create(String owner, String nome, String base64) {
        String name = nome == null ? "" : nome.replaceAll("[\\r\\n/\\\\\\p{Cntrl}]", " ").strip();
        if (name.isEmpty()) name = "imagem";
        if (name.length() > 200) name = name.substring(name.length() - 200);
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64 == null ? "" : base64);
        } catch (IllegalArgumentException e) {
            throw new BusinessException("Imagem inválida.");
        }
        if (bytes.length == 0) throw new BusinessException("Imagem vazia.");
        if (bytes.length > MAX_BYTES) throw new BusinessException("Imagem maior que 5 MB.");
        String mime = tipo(bytes);
        if (mime == null) throw new BusinessException("Formato não aceito: envie JPEG, PNG, GIF ou WebP.");
        return repo.save(new Image(owner, name, mime, bytes));
    }

    /** Tipo pelos primeiros bytes; null se não é uma das quatro imagens aceitas. */
    static String tipo(byte[] b) {
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) return "image/jpeg";
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G'
                && b[4] == 0x0D && b[5] == 0x0A && b[6] == 0x1A && b[7] == 0x0A) return "image/png";
        if (b.length >= 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8' && (b[4] == '7' || b[4] == '9') && b[5] == 'a') {
            return "image/gif";
        }
        if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return "image/webp";
        return null;
    }

    /** Imagens do dono, na ordem pedida. Id de outro dono ou que não existe: erro (a imagem some em 30 dias). */
    @Transactional(readOnly = true)
    public List<Image> owned(String owner, List<UUID> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        if (ids.size() > MAX_PER_MESSAGE) throw new BusinessException("No máximo " + MAX_PER_MESSAGE + " imagens por mensagem.");
        List<Image> out = new ArrayList<>();
        for (UUID id : new LinkedHashSet<>(ids)) {
            out.add(repo.findById(id).filter(x -> x.getOwner().equals(owner))
                    .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Imagem não encontrada (envie de novo).")));
        }
        return out;
    }

    public static List<Loaded> carregar(List<Image> imagens) {
        return imagens.stream().map(i -> new Loaded(i.getNome(), i.getMime(), Base64.getEncoder().encodeToString(i.getDados()))).toList();
    }

    /** Marca que fica no histórico da conversa (a imagem em si não entra no histórico). */
    public static String marca(List<Image> imagens) {
        StringBuilder sb = new StringBuilder();
        for (Image i : imagens) sb.append("\n🖼 ").append(i.getNome());
        return sb.toString();
    }

    @Scheduled(cron = "0 20 4 * * *", zone = "America/Sao_Paulo")
    @Transactional
    public void limparAntigas() {
        int n = repo.deleteOlderThan(OffsetDateTime.now().minusDays(30));
        if (n > 0) log.info("Imagens antigas apagadas: {}", n);
    }
}
