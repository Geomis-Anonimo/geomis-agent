package com.geomis.monitor;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface MonitorRuleRepository extends JpaRepository<MonitorRule, Long> {
    List<MonitorRule> findByActiveTrueOrderByIdAsc();
    Optional<MonitorRule> findFirstByChatJidAndActiveTrue(String chatJid);
    Optional<MonitorRule> findByIdAndActiveTrue(Long id);
}
