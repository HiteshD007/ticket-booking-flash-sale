package com.cricket.payment.gateway;

import com.cricket.payment.PaymentProperties;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/** Talks to infra/fake-gateway, which works like Razorpay: amounts in paise, HMAC-SHA256 signature over the body. */
@Component
class FakeGateway implements PaymentGateway {

    static final String SIGNATURE_HEADER = "X-Signature";

    private record OrderRequest(UUID reference, long amount, String currency, Instant expiresAt, String returnUrl, String webhookUrl) { }
    private record OrderResponse(String id, String checkoutUrl, String status, String paymentId, long amount, boolean refunded) { }
    private record RefundResponse(String refundId) { }
    private record Webhook(String type, UUID reference, String paymentId, long amount) { }

    private final PaymentProperties props;
    private final JsonMapper json;
    private final GatewayCalls calls;
    private final RestClient http;

    FakeGateway(PaymentProperties props, JsonMapper json, GatewayCalls calls, ObservationRegistry observations) {
        this.props = props;
        this.json = json;
        this.calls = calls;
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(1)).build());
        // Two tries and the pause between them take 3.9 s at most. The user is waiting; the callers above allow 6 s and 10 s.
        requests.setReadTimeout(Duration.ofMillis(1800));
        this.http = RestClient.builder().requestFactory(requests).baseUrl(props.gateway().url())
                .observationRegistry(observations)   // the call shows up in the trace and the metrics
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + props.gateway().apiKey()).build();
    }

    @Override
    public Order createOrder(UUID paymentId, UUID bookingId, BigDecimal amount, String currency, Instant payBy) {
        OrderResponse order = calls.call(() -> http.post().uri("/orders").contentType(MediaType.APPLICATION_JSON)
                .body(new OrderRequest(paymentId, amount.movePointRight(2).longValueExact(), currency, payBy,
                        props.returnUrl().replace("{bookingId}", bookingId.toString()), props.gateway().webhookUrl()))
                .retrieve().body(OrderResponse.class));
        return new Order(order.id(), order.checkoutUrl());
    }

    @Override
    public Optional<OrderState> find(String orderId) {
        try {
            OrderResponse o = calls.call(() -> http.get().uri("/orders/{id}", orderId).retrieve().body(OrderResponse.class));
            return Optional.of(new OrderState(OrderStatus.valueOf(o.status().toUpperCase()), o.paymentId(), rupees(o.amount()), o.refunded()));
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    @Override
    public String refund(String orderId) {
        return calls.call(() -> http.post().uri("/orders/{id}/refund", orderId).retrieve().body(RefundResponse.class)).refundId();
    }

    @Override
    public WebhookEvent readWebhook(HttpHeaders headers, byte[] body) {
        String signature = headers.getFirst(SIGNATURE_HEADER);
        // isEqual takes the same time wherever the first difference is; equals() would let an attacker guess byte by byte.
        if (signature == null || !MessageDigest.isEqual(sign(body, props.gateway().webhookSecret()).getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8))) {
            throw new InvalidSignatureException();
        }
        Webhook w = json.readValue(body, Webhook.class);
        EventType type = switch (w.type()) {
            case "payment.captured" -> EventType.PAID;
            case "payment.failed" -> EventType.FAILED;
            case "refund.processed" -> EventType.REFUNDED;
            default -> throw new IllegalArgumentException("Unknown webhook type " + w.type());
        };
        return new WebhookEvent(type, w.reference(), w.paymentId(), rupees(w.amount()));
    }

    static String sign(byte[] body, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static BigDecimal rupees(long paise) { return BigDecimal.valueOf(paise, 2); }
}
