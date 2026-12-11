package com.geomis.monitor;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface MonitorAlertRepository extends JpaRepository<MonitorAlert, Long> {
    @EntityGraph(attributePaths = "rule")
    List<MonitorAlert> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
