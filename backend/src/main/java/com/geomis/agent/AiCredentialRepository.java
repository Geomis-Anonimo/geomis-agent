package com.geomis.agent;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** Chaves de IA do usuário atual (filtradas pelo dono, @TenantId). */
public interface AiCredentialRepository extends JpaRepository<AiCredential, Long> {
    Optional<AiCredential> findByProvedor(String provedor);

    List<AiCredential> findAllByOrderByProvedorAsc();
}
