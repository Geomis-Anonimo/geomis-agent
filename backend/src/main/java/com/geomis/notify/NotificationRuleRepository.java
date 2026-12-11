package com.geomis.notify;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface NotificationRuleRepository extends JpaRepository<NotificationRule, NotificationRule.Key> {
    List<NotificationRule> findAllByOrderByEventAscChannelAsc();
    List<NotificationRule> findByEventAndEnabledTrue(String event);
}
