package com.geomis.tools;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ToolPermissionRepository extends JpaRepository<ToolPermission, String> {
    @EntityGraph(attributePaths = "server")
    List<ToolPermission> findAllByOrderByToolKeyAsc();

    List<ToolPermission> findByServerIsNull();

    List<ToolPermission> findByServerId(Long serverId);
}
