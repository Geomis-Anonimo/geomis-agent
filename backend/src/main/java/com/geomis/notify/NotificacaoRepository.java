package com.geomis.notify;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Avisos do sininho de cada usuário (filtrados pelo dono, @TenantId). */
public interface NotificacaoRepository extends JpaRepository<Notificacao, Long> {
    List<Notificacao> findAllByOrderByIdDesc();
    List<Notificacao> findByReadAtIsNull();
}
