package com.geomis.lembretes;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.OffsetDateTime;
import java.util.List;

public interface LembreteRepository extends JpaRepository<Lembrete, Long> {
    List<Lembrete> findByAtivoTrueAndProximoDisparoLessThanEqual(OffsetDateTime limite);
    List<Lembrete> findByAtivoOrderByProximaOcorrenciaAsc(boolean ativo);
    List<Lembrete> findAllByOrderByAtivoDescProximaOcorrenciaAsc();
}
