package com.cricket.notification;

import java.util.UUID;

/** How a message reaches the user. An SMS or email provider would be another implementation (D-041). */
interface NotificationSender {

    /**
     * May throw: the event is then tried again. After a crash right after sending, the same message can go out twice;
     * a real provider should get `key` as its idempotency key.
     */
    void send(UUID userId, String key, String text);
}
