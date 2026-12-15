package com.geomis.evolucao;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PedidoRepository extends JpaRepository<Pedido, UUID> {
    /** Pedidos abertos: sempre à vista, todos. */
    List<Pedido> findByStatusNotInOrderByCriadoEmDesc(Collection<String> fechados);

    /** Pedidos encerrados (feitos): paginados, o mais recente primeiro. */
    List<Pedido> findByStatusInOrderByCriadoEmDesc(Collection<String> fechados, Pageable page);
    List<Pedido> findByStatus(String status);
    /** O aprovado mais recente (só ele pode ser revertido). */
    java.util.Optional<Pedido> findFirstByStatusOrderByCriadoEmDesc(String status);
    boolean existsByStatusNotIn(Collection<String> fechados);
}
