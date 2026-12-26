package com.cricket.ticketing.common.replica;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

import javax.sql.DataSource;
import java.time.Duration;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/** A real primary and replica, set up by the scripts Compose uses. Only the routing classes, not the whole app. */
class ReplicaTest {

    static final Network network = Network.newNetwork();
    static final MountableFile scripts = MountableFile.forHostPath("../../infra/postgres");

    static final GenericContainer<?> primary = new GenericContainer<>("postgres:18").withNetwork(network).withNetworkAliases("postgres")
            .withEnv("POSTGRES_DB", "ticketing").withEnv("POSTGRES_USER", "ticketing").withEnv("POSTGRES_PASSWORD", "secret")
            .withCopyFileToContainer(scripts, "/scripts").withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*ready to accept connections.*", 2));   // the image starts it twice
    static final GenericContainer<?> replica = new GenericContainer<>("postgres:18").withNetwork(network)
            .withCopyFileToContainer(scripts, "/scripts").withExposedPorts(5432)
            .withCreateContainerCmdModifier(c -> c.withEntrypoint("sh", "/scripts/replica.sh"))
            .waitingFor(Wait.forLogMessage(".*started streaming WAL.*", 1));

    static AnnotationConfigApplicationContext app;
    static Reads reads;
    static ReplicaMonitor monitor;
    static JdbcTemplate db;

    @BeforeAll
    static void start() throws Exception {
        primary.start();
        assertThat(primary.execInContainer("sh", "/scripts/init-databases.sh").getExitCode()).isZero();
        replica.start();

        app = new AnnotationConfigApplicationContext();
        TestPropertyValues.of("replica.enabled=true", "replica.url=" + url(replica) + "?connectTimeout=2&socketTimeout=5", "replica.max-lag=2s",
                "primary.url=" + url(primary), "spring.datasource.username=ticketing", "spring.datasource.password=secret").applyTo(app);
        app.register(App.class);
        app.refresh();
        reads = app.getBean(Reads.class);
        monitor = app.getBean(ReplicaMonitor.class);
        db = app.getBean(JdbcTemplate.class);
        db.execute("CREATE TABLE note (id int PRIMARY KEY, text text)");
    }

    @AfterAll
    static void stop() {
        app.close();
        replica.stop();
        primary.stop();
        network.close();
    }

    @BeforeEach
    void replicaUpToDate() throws Exception {
        replay("resume");
        until(() -> { monitor.check(); return app.getBean(Replica.class).usable(); });
    }

    @Test
    void onlyMarkedReadsGoToTheReplica() {
        assertThat(reads.marked()).isTrue();
        assertThat(reads.markedInTransaction()).isTrue();
        assertThat(reads.unmarked()).isFalse();
    }

    @Test
    void aRunningTransactionStaysOnThePrimary() {
        assertThat(app.getBean(Outer.class).callsMarked()).isFalse();
    }

    @Test
    void aReplicaTooFarBehindIsNotUsed() throws Exception {
        replay("pause");
        db.update("INSERT INTO note VALUES (1, 'new')");
        monitor.check();
        assertThat(reads.marked()).as("a little behind is fine").isTrue();
        until(() -> { monitor.check(); return !reads.marked(); });

        replay("resume");
        until(() -> { monitor.check(); return reads.marked(); });
    }

    @Test
    void nobodyWritingIsNotLag() throws Exception {
        Thread.sleep(3000);   // longer than max-lag
        monitor.check();
        assertThat(reads.marked()).isTrue();
    }

    @Test
    void aRowTheReplicaDoesNotHaveYetIsFoundOnThePrimary() throws Exception {
        replay("pause");
        db.update("INSERT INTO note VALUES (2, 'just added')");
        assertThat(reads.note(2)).isEqualTo("just added");
    }

    @Test
    void aReplicaThatHangsCostsOneSlowReadThenThePrimaryAnswers() {
        replica.getDockerClient().pauseContainerCmd(replica.getContainerId()).exec();
        try {
            assertThat(reads.marked()).as("the first read notices by itself").isFalse();
            monitor.check();
            long start = System.nanoTime();
            assertThat(reads.marked()).isFalse();
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(300));
        } finally {
            replica.getDockerClient().unpauseContainerCmd(replica.getContainerId()).exec();
        }
    }

    private static void replay(String what) throws Exception {
        assertThat(replica.execInContainer("psql", "-U", "ticketing", "-d", "ticketing", "-c", "SELECT pg_wal_replay_" + what + "()").getExitCode()).isZero();
    }

    private static void until(BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("waited too long").isLessThan(end);
            Thread.sleep(200);
        }
    }

    private static String url(GenericContainer<?> c) { return "jdbc:postgresql://" + c.getHost() + ":" + c.getMappedPort(5432) + "/ticketing"; }

    /** Each answers "did this run on the replica?" */
    static class Reads {

        private final JdbcTemplate jdbc;

        Reads(JdbcTemplate jdbc) { this.jdbc = jdbc; }

        private boolean onReplica() { return jdbc.queryForObject("SELECT pg_is_in_recovery()", Boolean.class); }

        @FromReplica public boolean marked() { return onReplica(); }
        @FromReplica @Transactional(readOnly = true) public boolean markedInTransaction() { return onReplica(); }
        @Transactional(readOnly = true) public boolean unmarked() { return onReplica(); }
        @FromReplica public String note(int id) { return jdbc.queryForObject("SELECT text FROM note WHERE id = ?", String.class, id); }
    }

    static class Outer {

        private final Reads reads;

        Outer(Reads reads) { this.reads = reads; }

        @Transactional public boolean callsMarked() { return reads.marked(); }
    }

    @Configuration
    @EnableAspectJAutoProxy(proxyTargetClass = true)
    @EnableTransactionManagement(proxyTargetClass = true)
    @Import({Replica.class, ReplicaMonitor.class, ReplicaRoutingConfig.class, FromReplicaAspect.class})
    static class App {

        @Bean
        static org.springframework.context.support.PropertySourcesPlaceholderConfigurer placeholders() {
            return new org.springframework.context.support.PropertySourcesPlaceholderConfigurer();
        }

        /** For "2s" → Duration, which Spring Boot normally adds. */
        @Bean
        org.springframework.core.convert.ConversionService conversionService() {
            return org.springframework.boot.convert.ApplicationConversionService.getSharedInstance();
        }

        @Bean
        DataSource dataSource(org.springframework.core.env.Environment env) {
            var ds = new HikariDataSource();
            ds.setJdbcUrl(env.getProperty("primary.url"));
            ds.setUsername("ticketing");
            ds.setPassword("secret");
            return ds;
        }

        @Bean JdbcTemplate jdbcTemplate(DataSource ds) { return new JdbcTemplate(ds); }
        @Bean DataSourceTransactionManager transactionManager(DataSource ds) { return new DataSourceTransactionManager(ds); }
        @Bean Reads reads(JdbcTemplate jdbc) { return new Reads(jdbc); }
        @Bean Outer outer(Reads reads) { return new Outer(reads); }
    }
}
