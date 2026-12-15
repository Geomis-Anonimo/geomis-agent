package com.geomis.docs;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface DocVersaoRepository extends JpaRepository<DocVersao, Long> {
    /** Da mais nova para a mais antiga. */
    List<DocVersao> findByPathOrderByIdDesc(String path);

    /** Versões de um caminho e de tudo abaixo dele (usado ao mover uma pasta). */
    List<DocVersao> findByPathStartingWith(String prefixo);

    Optional<DocVersao> findByIdAndPath(Long id, String path);
}
