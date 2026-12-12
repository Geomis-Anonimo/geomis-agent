package com.geomis.sugestoes;

import com.geomis.common.BusinessException;
import com.geomis.usuarios.UsuarioService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Sugestões (REGRAS.md 20). Cada usuário escreve e vê só as próprias; o admin vê as de todos e só apaga
 * (não escreve). A tabela não tem @TenantId de propósito (o admin lê todas): quem filtra é este serviço.
 */
@Service
public class SugestaoService {
    static final int MAX_TEXTO = 4000;
    /** Por usuário: evita encher o banco (ou a tela do admin) sem querer. */
    static final int MAX_POR_USUARIO = 200;

    public record Sugestao(long id, String autor, String autorNome, String texto, OffsetDateTime criadaEm, boolean minha) {}

    private final JdbcTemplate jdbc;
    private final UsuarioService usuarios;

    public SugestaoService(JdbcTemplate jdbc, UsuarioService usuarios) {
        this.jdbc = jdbc;
        this.usuarios = usuarios;
    }

    public List<Sugestao> listar(String email) {
        boolean admin = usuarios.isAdmin(email);
        String sql = "SELECT id, autor, texto, criada_em FROM sugestao"
                + (admin ? "" : " WHERE autor = ?") + " ORDER BY criada_em DESC, id DESC LIMIT 500";
        Object[] params = admin ? new Object[0] : new Object[]{email};
        List<Linha> linhas = jdbc.query(sql, (rs, i) -> new Linha(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getObject(4, OffsetDateTime.class)), params);
        Map<String, String> nomes = usuarios.nomes(linhas.stream().map(Linha::autor).collect(Collectors.toSet()));
        return linhas.stream().map(l -> new Sugestao(l.id(), l.autor(), nomes.getOrDefault(l.autor(), l.autor()),
                l.texto(), l.criadaEm(), l.autor().equalsIgnoreCase(email))).toList();
    }

    private record Linha(long id, String autor, String texto, OffsetDateTime criadaEm) {}

    public Sugestao criar(String email, String texto) {
        if (usuarios.isAdmin(email)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "O admin só visualiza as sugestões dos usuários.");
        }
        String t = texto == null ? "" : texto.strip();
        if (t.isEmpty()) throw new BusinessException("Escreva a sugestão.");
        if (t.length() > MAX_TEXTO) throw new BusinessException("A sugestão passa de " + MAX_TEXTO + " caracteres.");
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM sugestao WHERE autor = ?", Integer.class, email);
        if (n != null && n >= MAX_POR_USUARIO) {
            throw new BusinessException("Você chegou ao limite de " + MAX_POR_USUARIO + " sugestões. Apague alguma antiga.");
        }
        Long id = jdbc.queryForObject("INSERT INTO sugestao (autor, texto) VALUES (?, ?) RETURNING id", Long.class, email, t);
        return listar(email).stream().filter(s -> s.id() == id).findFirst().orElseThrow();
    }

    /** O admin apaga qualquer uma; o usuário, só as próprias. A de outro usuário responde 404 (não revela que existe). */
    public void apagar(String email, long id) {
        int n = usuarios.isAdmin(email)
                ? jdbc.update("DELETE FROM sugestao WHERE id = ?", id)
                : jdbc.update("DELETE FROM sugestao WHERE id = ? AND autor = ?", id, email);
        if (n == 0) throw new BusinessException(HttpStatus.NOT_FOUND, "Sugestão não encontrada.");
    }
}
