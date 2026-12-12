package com.geomis.notify;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** Regras de notificação de cada usuário (filtradas pelo dono, @TenantId). */
public interface NotificationRuleRepository extends JpaRepository<NotificationRule, Long> {
    List<NotificationRule> findAllByOrderByEventAscChannelAsc();
    Optional<NotificationRule> findByEventAndChannel(String event, String channel);
}
