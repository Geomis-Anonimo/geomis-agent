package com.geomis.whatsapp;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface WhatsAppGroupRepository extends JpaRepository<WhatsAppGroup, String> {
    List<WhatsAppGroup> findAllByOrderByNameAsc();
}
