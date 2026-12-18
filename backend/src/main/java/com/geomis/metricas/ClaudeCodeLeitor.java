package com.geomis.metricas;

import com.geomis.metricas.ClaudeCodeJanelas.Evento;
import com.geomis.tools.MiniJson;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Lê os registros locais do Claude Code (arquivos .jsonl em ~/.claude/projects ou na pasta CLAUDE_CODE_LOGS_DIR).
 * Só lê números (data, modelo, tokens): o texto das mensagens nunca é aproveitado nem guardado.
 * Sem acesso à pasta (o caso comum quando a API roda em contêiner), devolve vazio e o motivo.
 */
@Component
public class ClaudeCodeLeitor {
    private static final Logger log = LoggerFactory.getLogger(ClaudeCodeLeitor.class);

    public record Leitura(List<Evento> eventos, String motivoSemDados) {}

    private final Path raiz;

    public ClaudeCodeLeitor() {
        String env = System.getenv("CLAUDE_CODE_LOGS_DIR");
        this.raiz = env != null && !env.isBlank() ? Path.of(env) : Path.of(System.getProperty("user.home", "/root"), ".claude", "projects");
    }

    ClaudeCodeLeitor(Path raiz) {
        this.raiz = raiz;
    }

    /** Eventos dos últimos {@code dias} dias. */
    public Leitura ler(Instant agora, int dias) {
        if (!Files.isDirectory(raiz) || !Files.isReadable(raiz)) {
            return new Leitura(List.of(), "O servidor não tem acesso aos registros do Claude Code (pasta " + raiz.getFileName()
                    + " inexistente ou sem permissão). Para ver o uso, monte essa pasta no servidor e informe CLAUDE_CODE_LOGS_DIR.");
        }
        Instant desde = agora.minus(Duration.ofDays(dias));
        List<Evento> out = new ArrayList<>();
        Set<String> vistos = new HashSet<>();
        try (Stream<Path> arquivos = Files.walk(raiz, 4)) {
            for (Path f : (Iterable<Path>) arquivos.filter(p -> p.toString().endsWith(".jsonl")).filter(p -> recente(p, desde))::iterator) {
                lerArquivo(f, desde, vistos, out);
            }
        } catch (IOException | RuntimeException e) {
            log.warn("Não consegui ler os registros do Claude Code: {}", e.getClass().getSimpleName());
            return new Leitura(List.of(), "Não consegui ler os registros do Claude Code.");
        }
        return new Leitura(out, out.isEmpty() ? "Nenhuma mensagem do Claude Code nos últimos " + dias + " dias." : null);
    }

    private static boolean recente(Path p, Instant desde) {
        try {
            return Files.getLastModifiedTime(p).toInstant().isAfter(desde);
        } catch (IOException e) {
            return false;
        }
    }

    private void lerArquivo(Path f, Instant desde, Set<String> vistos, List<Evento> out) {
        try (BufferedReader in = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
            for (String linha; (linha = in.readLine()) != null; ) {
                if (!linha.contains("\"usage\"")) continue;
                Evento e = evento(linha, vistos);
                if (e != null && !e.quando().isBefore(desde)) out.add(e);
            }
        } catch (IOException | RuntimeException e) {
            log.debug("Arquivo ignorado ({})", e.getClass().getSimpleName());
        }
    }

    /** Uma linha do registro → evento (null se não for resposta do assistente com uso). Repetidas (mesmo id) contam uma vez. */
    static Evento evento(String linha, Set<String> vistos) {
        Map<String, Object> m;
        try {
            m = MiniJson.parseObject(linha);
        } catch (RuntimeException e) {
            return null;
        }
        if (!(m.get("message") instanceof Map<?, ?> msg) || !(msg.get("usage") instanceof Map<?, ?> uso)) return null;
        if (!(m.get("timestamp") instanceof String ts)) return null;
        Object id = msg.get("id");
        if (id instanceof String s && !vistos.add(s + "|" + m.get("requestId"))) return null;
        Instant quando;
        try {
            quando = Instant.parse(ts);
        } catch (RuntimeException e) {
            return null;
        }
        long tokens = num(uso.get("input_tokens")) + num(uso.get("output_tokens")) + num(uso.get("cache_creation_input_tokens"));
        boolean opus = msg.get("model") instanceof String mo && mo.toLowerCase().contains("opus");
        return new Evento(quando, tokens, opus);
    }

    private static long num(Object o) {
        return o instanceof Number n ? n.longValue() : 0;
    }
}
