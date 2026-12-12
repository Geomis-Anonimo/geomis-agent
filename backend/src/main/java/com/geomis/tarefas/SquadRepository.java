package com.geomis.tarefas;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SquadRepository extends JpaRepository<Squad, Long> {
    List<Squad> findAllByOrderByOrdemAscNomeAsc();
    boolean existsBySlug(String slug);
    boolean existsBySlugAndIdNot(String slug, Long id);
    List<Squad> findByPastaIsNotNull();
}
