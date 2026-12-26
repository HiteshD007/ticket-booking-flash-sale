package com.cricket.ticketing.booking.service;

import java.math.BigDecimal;
import java.util.UUID;

/** Event from payment-service. Our own copy of the record: only the JSON is shared. */
record PaymentCaptured(UUID paymentId, UUID bookingId, BigDecimal amount, String currency) { }
