package com.cricket.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Free stand-in for SMS. A real one also needs the phone number, which only auth-service knows. */
@Component
class LogNotificationSender implements NotificationSender {

    private static final Logger log = LoggerFactory.getLogger(LogNotificationSender.class);

    @Override
    public void send(UUID userId, String key, String text) {
        log.info("Message to user {} [{}]:\n{}", userId, key, text);
    }
}
