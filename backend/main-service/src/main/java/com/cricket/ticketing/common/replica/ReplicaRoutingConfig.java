package com.cricket.ticketing.common.replica;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DelegatingDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * Wraps Spring Boot's DataSource, so JPA and JDBC don't know there are two databases. Wrapped rather than replaced:
 * Boot still configures the primary (pool settings, Testcontainers, health check).
 */
@Configuration(proxyBeanMethods = false)
class ReplicaRoutingConfig {

    /** static: a post-processor is created before normal beans, and must not pull this class in early. */
    @Bean
    static BeanPostProcessor replicaRouting(ObjectProvider<Replica> replica) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String name) {
                return bean instanceof DataSource primary && name.equals("dataSource") ? new Routing(primary, replica.getObject()) : bean;
            }
        };
    }

    private static class Routing extends DelegatingDataSource {

        private final Replica replica;

        Routing(DataSource primary, Replica replica) {
            super(primary);
            this.replica = replica;
        }

        @Override
        public Connection getConnection() throws SQLException {
            Connection fromReplica = replica.connectionOrNull();   // throws if the replica is gone: FromReplicaAspect repeats the read
            return fromReplica != null ? fromReplica : super.getConnection();
        }
    }
}
