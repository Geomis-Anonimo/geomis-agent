package com.geomis.tools;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface McpServerRepository extends JpaRepository<McpServer, Long> {
    boolean existsBySlug(String slug);
    List<McpServer> findAllByOrderByIdAsc();
}
