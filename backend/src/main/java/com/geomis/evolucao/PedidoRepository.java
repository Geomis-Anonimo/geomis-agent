package com.geomis.evolucao;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PedidoRepository extends JpaRepository<Pedido, UUID> {
    List<Pedido> findTop50ByOrderByCriadoEmDesc();
    List<Pedido> findByStatus(String status);
    boolean existsByStatusNotIn(Collection<String> fechados);
}
