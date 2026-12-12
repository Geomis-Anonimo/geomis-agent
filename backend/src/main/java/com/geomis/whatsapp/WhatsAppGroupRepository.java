package com.geomis.whatsapp;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface WhatsAppGroupRepository extends JpaRepository<WhatsAppGroup, Long> {
    Optional<WhatsAppGroup> findByJid(String jid);

    List<WhatsAppGroup> findAllByOrderByNameAsc();
}
