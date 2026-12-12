package com.geomis.whatsapp;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface WriteTargetRepository extends JpaRepository<WriteTarget, Long> {
    boolean existsByChatJid(String chatJid);
    List<WriteTarget> findAllByOrderByChatNameAsc();
}
