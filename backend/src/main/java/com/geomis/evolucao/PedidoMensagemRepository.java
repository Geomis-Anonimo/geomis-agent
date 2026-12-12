package com.geomis.evolucao;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface PedidoMensagemRepository extends JpaRepository<PedidoMensagem, Long> {
    List<PedidoMensagem> findByPedidoIdOrderByIdAsc(UUID pedidoId);
}
