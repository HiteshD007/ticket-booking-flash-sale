package com.cricket.payment;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

interface PaymentRepository extends JpaRepository<PaymentEntity, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PaymentEntity p where p.id = :id")
    Optional<PaymentEntity> findForUpdate(@Param("id") UUID id);

    List<PaymentEntity> findByBookingIdAndUserIdOrderByCreatedAtDesc(UUID bookingId, UUID userId);

    Optional<PaymentEntity> findByBookingIdAndUserIdAndAmountAndStatus(UUID bookingId, UUID userId, BigDecimal amount,
                                                                       PaymentEntity.Status status);
}
