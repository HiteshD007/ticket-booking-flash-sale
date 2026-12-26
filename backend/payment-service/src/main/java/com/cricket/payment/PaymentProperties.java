package com.cricket.payment;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * @param returnUrl  where the gateway sends the browser afterwards; {bookingId} is filled in. Proves nothing about the payment
 * @param firstCheck how long to wait for the webhook before asking the gateway
 * @param checkEvery and how often after that
 */
@ConfigurationProperties("payment")
public record PaymentProperties(
        String returnUrl,
        @DefaultValue("1m") Duration firstCheck,
        @DefaultValue("30s") Duration checkEvery,
        Gateway gateway) {

    /**
     * @param url           the gateway's API
     * @param apiKey        proves to the gateway that it's us
     * @param webhookSecret signs the webhooks: proves to us that it's the gateway
     * @param webhookUrl    where the gateway reaches us, from its point of view
     */
    public record Gateway(String url, String apiKey, String webhookSecret, String webhookUrl) { }
}
