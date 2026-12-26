package com.cricket.ticketing.booking.dto;

import java.time.Instant;
import java.util.UUID;

/** @param payBy the gateway stops accepting money then */
public record PaymentLink(UUID paymentId, String checkoutUrl, Instant payBy) { }
