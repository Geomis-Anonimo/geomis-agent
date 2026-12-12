package com.geomis.agent;

import com.geomis.common.BusinessException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * Anexos do chat do painel (REGRAS.md, seção 13.4): TXT (e outros textos) e PDF viram texto.
 * O texto vai junto da mensagem para o modelo como DADO (conteúdo de fora), nunca como instrução.
 */
@Service
public class AttachmentService {
    private static final Logger log = LoggerFactory.getLogger(AttachmentService.class);

    /** 7 MB: em base64 (+33%) fica abaixo dos 10 MB que o proxy do Next aceita no corpo. */
    public static final int MAX_BYTES = 7 * 1024 * 1024;
    public static final int MAX_CHARS = 500_000;
    /** Quanto dos anexos vai direto na mensagem; o resto o agente lê em partes com geomis__ler_anexo. */
    public static final int INLINE_CHARS = 200_000;
    public static final int MAX_PER_MESSAGE = 5;
    /** Cabe no limite de resultado de ferramenta (ToolResults.MAX_CHARS = 20.000). */
    public static final int PAGE = 18_000;
    static final Set<String> TEXT_EXT = Set.of("txt", "md", "markdown", "csv", "json", "vtt", "srt", "log", "yaml", "yml", "xml", "html");

    private final AttachmentRepository repo;

    public AttachmentService(AttachmentRepository repo) {
        this.repo = repo;
    }

    @Transactional
    public Attachment create(String owner, String nome, String base64) {
        String name = nome == null ? "" : nome.replaceAll("[\\r\\n/\\\\]", " ").strip();
        if (name.isEmpty()) throw new BusinessException("Informe o nome do arquivo.");
        if (name.length() > 200) name = name.substring(name.length() - 200);
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64 == null ? "" : base64);
        } catch (IllegalArgumentException e) {
            throw new BusinessException("Arquivo inválido.");
        }
        if (bytes.length == 0) throw new BusinessException("Arquivo vazio.");
        if (bytes.length > MAX_BYTES) throw new BusinessException("Arquivo maior que 7 MB.");
        String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
        String texto = extrair(ext, bytes);
        if (texto.isBlank()) throw new BusinessException("Não achei texto no arquivo.");
        if (texto.length() > MAX_CHARS) {
            texto = texto.substring(0, MAX_CHARS) + "\n[… arquivo cortado em " + MAX_CHARS + " caracteres]";
        }
        return repo.save(new Attachment(owner, name, ext.isEmpty() ? "txt" : ext, texto));
    }

    static String extrair(String ext, byte[] bytes) {
        if (ext.equals("pdf")) return pdf(bytes);
        if (TEXT_EXT.contains(ext) || ext.isEmpty()) return limpar(decodificar(bytes));
        throw new BusinessException("Formato não aceito: envie TXT ou PDF (também .md, .vtt, .srt, .csv, .json).");
    }

    private static String pdf(byte[] bytes) {
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            if (doc.getNumberOfPages() > 2000) throw new BusinessException("PDF com páginas demais (máx. 2.000).");
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            String t = limpar(stripper.getText(doc));
            if (t.isBlank()) throw new BusinessException("O PDF não tem texto (deve ser imagem escaneada). Envie em TXT.");
            return t;
        } catch (InvalidPasswordException e) {
            throw new BusinessException("PDF protegido por senha.");
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("PDF não lido: {}", e.getClass().getSimpleName());
            throw new BusinessException("Não consegui ler o PDF.");
        }
    }

    /** UTF-8 (com ou sem BOM); se não for UTF-8 válido, Windows-1252 (exportações antigas do Windows). */
    static String decodificar(byte[] bytes) {
        int off = bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF ? 3 : 0;
        ByteBuffer buf = ByteBuffer.wrap(bytes, off, bytes.length - off);
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(buf).toString();
        } catch (CharacterCodingException e) {
            return new String(bytes, off, bytes.length - off, Charset.forName("windows-1252"));
        }
    }

    private static String limpar(String s) {
        return s.replace("\r\n", "\n").replace('\r', '\n').replace("\u0000", "").replaceAll("\n{4,}", "\n\n\n").strip();
    }

    /** Anexos do dono, na ordem pedida. Id de outro dono ou que não existe: erro. */
    public List<Attachment> owned(String owner, List<UUID> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        if (ids.size() > MAX_PER_MESSAGE) throw new BusinessException("No máximo " + MAX_PER_MESSAGE + " anexos por mensagem.");
        List<Attachment> out = new ArrayList<>();
        for (UUID id : new LinkedHashSet<>(ids)) {
            Attachment a = repo.findById(id).filter(x -> x.getOwner().equals(owner))
                    .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Anexo não encontrado (envie o arquivo de novo)."));
            out.add(a);
        }
        return out;
    }

    /** Bloco que vai na mensagem para o modelo: o texto dos anexos até INLINE_CHARS no total. */
    public static String bloco(List<Attachment> anexos) {
        StringBuilder sb = new StringBuilder();
        int restante = INLINE_CHARS;
        for (Attachment a : anexos) {
            sb.append("### Anexo: ").append(a.getNome()).append(" (id ").append(a.getId()).append(", ")
              .append(a.getChars()).append(" caracteres)\n");
            if (restante <= 0) {
                sb.append("[não coube nesta mensagem: leia com geomis__ler_anexo id=").append(a.getId()).append(" inicio=0]\n\n");
                continue;
            }
            // o anexo não pode se passar pela mensagem do dono (o prompt separa as duas com essa linha)
            String t = a.getTexto().replace("Mensagem do dono:", "Mensagem do dono (trecho do anexo):");
            if (t.length() > restante) {
                sb.append(t, 0, restante).append("\n[… cortado aqui: continue com geomis__ler_anexo id=").append(a.getId())
                  .append(" inicio=").append(restante).append("]\n\n");
                restante = 0;
            } else {
                sb.append(t).append("\n\n");
                restante -= t.length();
            }
        }
        return sb.toString();
    }

    /** Marca que fica no histórico da conversa (o texto do anexo não entra no histórico). */
    public static String marca(List<Attachment> anexos) {
        StringBuilder sb = new StringBuilder();
        for (Attachment a : anexos) {
            sb.append("\n📎 ").append(a.getNome()).append(" · ").append(a.getChars()).append(" caracteres · anexo ").append(a.getId());
        }
        return sb.toString();
    }

    /** Parte do texto de um anexo (para o agente reler anexos grandes ou de mensagens anteriores). */
    public String pagina(UUID id, int inicio) {
        Attachment a = repo.findById(id)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "Anexo não encontrado (anexos são apagados após 30 dias)."));
        int from = Math.max(0, Math.min(inicio, a.getChars()));
        int to = Math.min(a.getChars(), from + PAGE);
        String fim = to < a.getChars() ? "\n[continua: geomis__ler_anexo id=" + id + " inicio=" + to + "]" : "\n[fim do anexo]";
        return a.getNome() + " · caracteres " + from + "–" + to + " de " + a.getChars() + "\n\n" + a.getTexto().substring(from, to) + fim;
    }

    @Scheduled(cron = "0 15 4 * * *", zone = "America/Sao_Paulo")
    @Transactional
    public void limparAntigos() {
        int n = repo.deleteOlderThan(OffsetDateTime.now().minusDays(30));
        if (n > 0) log.info("Anexos antigos apagados: {}", n);
    }
}
