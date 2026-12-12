package com.geomis.whatsapp;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.OffsetDateTime;
import java.util.List;

public interface ScheduledMessageRepository extends JpaRepository<ScheduledMessage, Long> {
    List<ScheduledMessage> findByStatusAndSendAtLessThanEqualOrderBySendAtAsc(String status, OffsetDateTime until);
    List<ScheduledMessage> findByStatusOrderBySendAtAsc(String status);
    List<ScheduledMessage> findByStatusAndChatJid(String status, String chatJid);
    List<ScheduledMessage> findAllByOrderByCreatedAtDesc(Pageable page);
}
