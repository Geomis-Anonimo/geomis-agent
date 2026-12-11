package com.geomis.tarefas;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface TarefaRepository extends JpaRepository<Tarefa, Long> {
    List<Tarefa> findAllByOrderBySquadIdAscStatusAscOrdemAsc();
    List<Tarefa> findBySquadIdAndStatusOrderByOrdemAsc(Long squadId, String status);
    boolean existsBySquadId(Long squadId);
    boolean existsByProjetoId(Long projetoId);

    @Query("select coalesce(max(t.ordem), 0) from Tarefa t where t.squadId = :squadId and t.status = :status")
    int maxOrdem(Long squadId, String status);
}
