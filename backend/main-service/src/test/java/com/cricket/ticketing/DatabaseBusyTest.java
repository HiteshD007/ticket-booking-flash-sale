package com.cricket.ticketing;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Transactional(propagation = Propagation.NOT_SUPPORTED)   // or the test itself would already have a connection
class DatabaseBusyTest extends IntegrationTest {

    @Autowired DataSource dataSource;

    @Test
    void allConnectionsBusyIsAQuick503() throws Exception {
        List<Connection> taken = new ArrayList<>();
        try {
            int size = dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize();
            for (int i = 0; i < size; i++) taken.add(dataSource.getConnection());
            long start = System.nanoTime();
            assertThat(mvc.get().uri("/api/v1/bookings/{id}", UUID.randomUUID()).header("Authorization", TestTokens.user(UUID.randomUUID())))
                    .hasStatus(HttpStatus.SERVICE_UNAVAILABLE)
                    .bodyJson().extractingPath("$.code").isEqualTo("DATABASE_BUSY");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
        } finally {
            for (Connection c : taken) c.close();
        }
    }
}
