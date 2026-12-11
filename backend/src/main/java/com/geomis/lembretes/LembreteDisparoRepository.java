package com.geomis.lembretes;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.OffsetDateTime;

public interface LembreteDisparoRepository extends JpaRepository<LembreteDisparo, Long> {
    boolean existsByLembreteIdAndOcorrencia(Long lembreteId, OffsetDateTime ocorrencia);
}
