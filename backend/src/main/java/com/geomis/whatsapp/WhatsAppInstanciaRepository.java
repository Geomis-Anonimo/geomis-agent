package com.geomis.whatsapp;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface WhatsAppInstanciaRepository extends JpaRepository<WhatsAppInstancia, String> {
    Optional<WhatsAppInstancia> findByInstancia(String instancia);
}
