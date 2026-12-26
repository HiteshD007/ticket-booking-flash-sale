package com.cricket.auth.session;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

interface SessionRepository extends JpaRepository<SessionEntity, UUID> {

    /** FOR UPDATE: two refreshes at once run one after the other, so only one of them rotates the token. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from SessionEntity s where s.id = :id")
    Optional<SessionEntity> findForUpdate(UUID id);

    @Modifying
    @Query("delete from SessionEntity s where s.expiresAt < :now")
    int deleteExpired(Instant now);
}
