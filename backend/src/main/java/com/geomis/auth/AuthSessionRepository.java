package com.geomis.auth;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.OffsetDateTime;
import java.util.List;

public interface AuthSessionRepository extends JpaRepository<AuthSession, String> {

    List<AuthSession> findByEmailAndRevokedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(String email, OffsetDateTime now);

    @Modifying
    @Query("update AuthSession s set s.revokedAt = :now where s.email = :email and s.revokedAt is null")
    int revokeAll(String email, OffsetDateTime now);

    @Modifying
    @Query("update AuthSession s set s.revokedAt = :now where s.email = :email and s.revokedAt is null and s.jti <> :keep")
    int revokeOthers(String email, String keep, OffsetDateTime now);
}
