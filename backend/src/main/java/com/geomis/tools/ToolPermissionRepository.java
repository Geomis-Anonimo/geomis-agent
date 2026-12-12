package com.geomis.tools;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

/** Permissões de ferramenta de cada usuário (filtradas pelo dono, @TenantId). */
public interface ToolPermissionRepository extends JpaRepository<ToolPermission, Long> {
    // Sem @EntityGraph("server"): join fetch entre duas tabelas com dono deixa o filtro do @TenantId ambíguo.
    // O servidor é carregado sob demanda, dentro da transação (ToolCatalog).
    List<ToolPermission> findAllByOrderByToolKeyAsc();

    Optional<ToolPermission> findByToolKey(String toolKey);

    List<ToolPermission> findByServerIsNull();

    List<ToolPermission> findByServerId(Long serverId);

    /** Rodando como sistema: os usuários que já têm permissões (para atualizar as skills internas de cada um). */
    @Query("select distinct p.owner from ToolPermission p")
    List<String> owners();
}
