package com.geomis.tarefas;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ProjetoRepository extends JpaRepository<Projeto, Long> {
    List<Projeto> findAllByOrderByNomeAsc();
    List<Projeto> findBySquadIdOrderByNomeAsc(Long squadId);
    boolean existsBySquadIdAndSlug(Long squadId, String slug);
    boolean existsBySquadIdAndSlugAndIdNot(Long squadId, String slug, Long id);
    boolean existsBySquadId(Long squadId);
    List<Projeto> findByPastaIsNotNull();
}
