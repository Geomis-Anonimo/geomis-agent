package com.geomis.docs;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface DocNodeRepository extends JpaRepository<DocNode, Long> {
    Optional<DocNode> findByPath(String path);
    boolean existsByPath(String path);

    /** Árvore sem o conteúdo (leve). */
    @Query("select new com.geomis.docs.DocEntry(d.path, d.folder, d.sizeBytes, d.updatedAt) from DocNode d order by d.path")
    List<DocEntry> tree();

    @Query("select d from DocNode d where d.path = :prefix or d.path like concat(:prefix, '/%')")
    List<DocNode> subtree(String prefix);

    @Query("select d from DocNode d where d.folder = false and (lower(d.path) like lower(concat('%', :q, '%')) escape '\\' "
            + "or lower(d.content) like lower(concat('%', :q, '%')) escape '\\') order by d.path")
    List<DocNode> search(String q, Pageable page);

    long countByFolderFalse();

    /** Rodando como sistema: os usuários que têm documentos. */
    @Query("select distinct d.owner from DocNode d")
    List<String> owners();
}
