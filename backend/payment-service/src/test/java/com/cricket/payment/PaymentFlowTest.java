package com.cricket.payment;

import com.cricket.payment.PaymentEntity.Status;
import com.cricket.payment.gateway.PaymentGateway;
import com.cricket.payment.gateway.PaymentGateway.OrderState;
import com.cricket.payment.gateway.PaymentGateway.OrderStatus;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Real database, broker, tokens and signatures. Only the calls TO the gateway are replaced; the real ones are
 * covered by scripts/pay-demo.mjs. Jobs are off, so each test decides when they run.
 */
@SpringBootTest(properties = {"messaging.relay.enabled=false", "payment.check-job.enabled=false"})
@AutoConfigureMockMvc
@org.springframework.context.annotation.Import(PaymentFlowTest.Containers.class)
class PaymentFlowTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class Containers {
        @Bean @ServiceConnection PostgreSQLContainer postgres() { return new PostgreSQLContainer("postgres:18"); }
        @Bean @ServiceConnection RabbitMQContainer rabbitmq() { return new RabbitMQContainer("rabbitmq:4.3-management"); }
    }

    static final RSAKey KEY = newKey();
    static final String WEBHOOK = "/api/v1/webhooks/payment";

    @DynamicPropertySource
    static void jwks(DynamicPropertyRegistry registry) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        byte[] body = new JWKSet(KEY.toPublicJWK()).toString().getBytes();
        server.createContext("/", ex -> {
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri", () -> "http://localhost:" + server.getAddress().getPort());
    }

    @Autowired MockMvcTester mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PaymentStore store;
    @Autowired PaymentService service;
    @Autowired RabbitTemplate rabbit;
    @MockitoSpyBean PaymentGateway gateway;

    final UUID user = UUID.randomUUID();
    final UUID booking = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM payments");
        jdbc.update("DELETE FROM outbox");
        doAnswer(call -> new PaymentGateway.Order("order_" + call.getArgument(0), "http://pay.test/" + booking))
                .when(gateway).createOrder(any(), any(), any(), any(), any());
    }

    @Test
    void startingTwiceGivesTheSamePayment() {
        assertThat(start(user, "1500.00")).hasStatusOk().bodyJson().extractingPath("$.checkoutUrl").isEqualTo("http://pay.test/" + booking);
        start(user, "1500.00");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payments", Integer.class)).isEqualTo(1);
    }

    @Test
    void somebodyElsesOpenPaymentIsNeverReused() {
        UUID mine = open();
        UUID theirs = store.open(UUID.randomUUID(), request("1.00")).getId();
        assertThat(theirs).isNotEqualTo(mine);
    }

    @Test
    void gatewayDownIs503AndTheNextTryUsesTheSameRow() {
        doThrow(new org.springframework.web.client.ResourceAccessException("down")).when(gateway).createOrder(any(), any(), any(), any(), any());
        assertThat(start(user, "1500.00")).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        doReturn(new PaymentGateway.Order("order_x", "http://pay.test/x")).when(gateway).createOrder(any(), any(), any(), any(), any());
        assertThat(start(user, "1500.00")).hasStatusOk();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payments", Integer.class)).isEqualTo(1);
    }

    @Test
    void startNeedsAToken() {
        assertThat(mvc.post().uri("/internal/payments").contentType(MediaType.APPLICATION_JSON).content("{}")).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void repeatedWebhookGivesOneEvent() throws Exception {
        UUID id = open();
        assertThat(webhook("payment.captured", id, true)).isEqualTo(200);
        assertThat(webhook("payment.captured", id, true)).isEqualTo(200);
        assertThat(status(id)).isEqualTo(Status.CAPTURED);
        assertThat(events()).containsExactly("payment.captured");
    }

    @Test
    void forgedWebhookIsRefused() throws Exception {
        UUID id = open();
        assertThat(webhook("payment.captured", id, false)).isEqualTo(401);
        assertThat(mvc.post().uri(WEBHOOK).content("{}")).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(status(id)).isEqualTo(Status.CREATED);
        assertThat(events()).isEmpty();
    }

    @Test
    void webhookForAnUnknownPaymentIsAccepted() throws Exception {
        assertThat(webhook("payment.captured", UUID.randomUUID(), true)).isEqualTo(200);   // or it would come again for hours
        assertThat(events()).isEmpty();
    }

    @Test
    void afterADeclineANewPaymentIsPossibleAndAnOldFailureCantUndoASuccess() throws Exception {
        UUID first = open();
        webhook("payment.failed", first, true);
        assertThat(status(first)).isEqualTo(Status.FAILED);
        UUID second = open();
        assertThat(second).isNotEqualTo(first);
        webhook("payment.captured", second, true);
        webhook("payment.failed", second, true);   // arrives in the wrong order
        assertThat(status(second)).isEqualTo(Status.CAPTURED);
    }

    @Test
    void lostWebhookIsFoundByAsking() {
        UUID id = open();
        gatewaySays(OrderStatus.PAID, false);
        service.check(id);
        assertThat(status(id)).isEqualTo(Status.CAPTURED);
        assertThat(events()).containsExactly("payment.captured");
    }

    @Test
    void unpaidOrderFailsOnlyAfterTheDeadline() {
        UUID id = open();
        gatewaySays(OrderStatus.OPEN, false);
        service.check(id);
        assertThat(status(id)).isEqualTo(Status.CREATED);
        jdbc.update("UPDATE payments SET pay_by = now() - interval '1 second'");
        service.check(id);
        assertThat(status(id)).isEqualTo(Status.FAILED);
    }

    @Test
    void checksAreClaimedOnce() {
        UUID id = open();
        assertThat(store.claimDue(10)).isEmpty();   // the webhook gets its minute first
        jdbc.update("UPDATE payments SET next_check_at = now() - interval '1 second'");
        assertThat(store.claimDue(10)).containsExactly(id);
        assertThat(store.claimDue(10)).isEmpty();
    }

    @Test
    void rejectedBookingIsRefunded() throws Exception {
        UUID id = open();
        webhook("payment.captured", id, true);
        rejected(id);
        await().untilAsserted(() -> assertThat(status(id)).isEqualTo(Status.REFUND_PENDING));

        doThrow(new org.springframework.web.client.ResourceAccessException("down")).when(gateway).refund(any());
        assertThat(store.claimDue(10)).containsExactly(id);
        try { service.check(id); } catch (RuntimeException expected) { /* the job logs it and tries again */ }
        assertThat(status(id)).isEqualTo(Status.REFUND_PENDING);

        doReturn("rfnd_1").when(gateway).refund(any());
        service.check(id);
        webhook("refund.processed", id, true);
        webhook("refund.processed", id, true);
        assertThat(status(id)).isEqualTo(Status.REFUNDED);
        assertThat(events()).containsExactlyInAnyOrder("payment.captured", "payment.refunded");   // one message to the user
        assertThat(jdbc.queryForObject("SELECT refund_reason FROM payments", String.class)).isEqualTo("EXPIRED");
    }

    @Test
    void usersSeeOnlyTheirOwnPayments() {
        open();
        assertThat(list(user)).hasStatusOk().bodyJson().extractingPath("$[0].status").isEqualTo("CREATED");
        assertThat(list(UUID.randomUUID())).hasStatusOk().bodyJson().extractingPath("$").asArray().isEmpty();
        assertThat(mvc.get().uri("/api/v1/payments?bookingId=" + booking)).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    private org.springframework.test.web.servlet.assertj.MvcTestResult list(UUID userId) {
        return mvc.get().uri("/api/v1/payments?bookingId=" + booking).header("Authorization", "Bearer " + token(userId)).exchange();
    }

    @Test
    void unpaidPaymentIsNeverRefunded() throws Exception {
        UUID id = open();
        gatewaySays(OrderStatus.OPEN, false);
        store.requestRefund(id, "EXPIRED");
        service.check(id);
        assertThat(status(id)).isEqualTo(Status.CREATED);
        verify(gateway, never()).refund(any());
    }

    private UUID open() { return service.start(user, request("1500.00")).getId(); }

    private StartPaymentRequest request(String amount) {
        return new StartPaymentRequest(booking, new BigDecimal(amount), "INR", Instant.now().plusSeconds(480));
    }

    private void gatewaySays(OrderStatus status, boolean refunded) {
        doReturn(Optional.of(new OrderState(status, "pay_1", new BigDecimal("1500.00"), refunded))).when(gateway).find(any());
    }

    private org.springframework.test.web.servlet.assertj.MvcTestResult start(UUID userId, String amount) {
        return mvc.post().uri("/internal/payments").header("Authorization", "Bearer " + token(userId)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"bookingId\":\"%s\",\"amount\":%s,\"currency\":\"INR\",\"payBy\":\"%s\"}".formatted(booking, amount, Instant.now().plusSeconds(480)))
                .exchange();
    }

    private int webhook(String type, UUID payment, boolean signed) throws Exception {
        byte[] body = "{\"type\":\"%s\",\"reference\":\"%s\",\"paymentId\":\"pay_1\",\"amount\":150000}".formatted(type, payment).getBytes();
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec((signed ? "dev-webhook-secret" : "guess").getBytes(), "HmacSHA256"));
        return mvc.post().uri(WEBHOOK).contentType(MediaType.APPLICATION_JSON).header("X-Signature", HexFormat.of().formatHex(mac.doFinal(body)))
                .content(body).exchange().getResponse().getStatus();
    }

    private void rejected(UUID payment) {
        rabbit.send("ticketing.events", "booking.rejected", MessageBuilder
                .withBody("{\"bookingId\":\"%s\",\"paymentId\":\"%s\",\"reason\":\"EXPIRED\"}".formatted(booking, payment).getBytes())
                .setMessageId(UUID.randomUUID().toString()).build());
    }

    private Status status(UUID id) { return store.get(id).getStatus(); }
    private List<String> events() { return jdbc.queryForList("SELECT type FROM outbox", String.class); }

    private static RSAKey newKey() {
        try { return new RSAKeyGenerator(2048).keyID("test").generate(); } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private static String token(UUID userId) {
        try {
            var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(), new JWTClaimsSet.Builder()
                    .issuer("cricket-auth").subject(userId.toString()).expirationTime(Date.from(Instant.now().plusSeconds(600))).build());
            jwt.sign(new RSASSASigner(KEY));
            return jwt.serialize();
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
}
