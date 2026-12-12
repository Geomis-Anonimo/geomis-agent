package com.geomis.monitor;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Sem @EntityGraph: join fetch entre duas tabelas com dono deixa o filtro do @TenantId ambíguo (REGRAS.md 19). */
public interface MonitorAlertRepository extends JpaRepository<MonitorAlert, Long> {
    List<MonitorAlert> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
