package com.geomis.notify;

import com.geomis.usuarios.Atual;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/** Sininho do painel: os avisos que saíram por push, só do usuário atual (REGRAS.md 16). */
@Service
public class CaixaNotificacoes {
    static final int LIMITE = 100;

    private final NotificacaoRepository repo;

    public CaixaNotificacoes(NotificacaoRepository repo) {
        this.repo = repo;
    }

    /** Guarda o aviso e apaga os mais antigos além do limite. Sem usuário no contexto, não guarda. */
    @Transactional
    public Optional<Long> guardar(String event, String title, String body, String url) {
        if (Atual.opcional().isEmpty()) return Optional.empty();
        Long id = repo.save(new Notificacao(event, cortar(title, 300), cortar(body, 2000),
                url == null || url.length() > 500 ? "/" : url)).getId();
        List<Notificacao> todas = repo.findAllByOrderByIdDesc();
        if (todas.size() > LIMITE) repo.deleteAll(todas.subList(LIMITE, todas.size()));
        return Optional.of(id);
    }

    @Transactional(readOnly = true)
    public List<Notificacao> listar() {
        return repo.findAllByOrderByIdDesc();
    }

    @Transactional
    public void marcarLida(long id) {
        repo.findById(id).ifPresent(Notificacao::marcarLida);
    }

    @Transactional
    public void marcarTodasLidas() {
        repo.findByReadAtIsNull().forEach(Notificacao::marcarLida);
    }

    @Transactional
    public void remover(long id) {
        repo.findById(id).ifPresent(repo::delete);
    }

    /** Apaga só os do usuário atual (o findAll é filtrado; um delete em massa não seria). */
    @Transactional
    public void limpar() {
        repo.deleteAll(repo.findAllByOrderByIdDesc());
    }

    private static String cortar(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
