package com.cricket.ticketing.common.replica;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * How far is the replica behind? Every second: note the primary's position in its log (WAL), then look which of the
 * noted positions the replica has already replayed. The newest one of those tells how old its data is.
 *
 * Not now() - pg_last_xact_replay_timestamp(): that grows whenever nobody writes. Not the replica's own view of
 * received against replayed: cut off from the primary, it believes it's up to date.
 */
@Component
class ReplicaMonitor {

    private record Position(long nanos, long wal) { }

    private final Replica replica;
    private final DataSource primary;
    private final Duration maxLag;
    private final Deque<Position> pending = new ArrayDeque<>();   // not replayed yet, oldest first
    private Long upToDateAt;   // the replica has everything the primary had at this time; null = not known yet

    ReplicaMonitor(Replica replica, DataSource primary, @Value("${replica.max-lag}") Duration maxLag) {
        this.replica = replica;
        this.primary = primary;
        this.maxLag = maxLag;
    }

    @Scheduled(fixedDelayString = "${replica.check-interval-ms}")
    synchronized void check() {
        if (!replica.exists()) return;
        boolean primaryAnswers = notePrimaryPosition();
        long replayed;
        try {
            replayed = position(replica.dataSource(), "pg_last_wal_replay_lsn()");
        } catch (SQLException e) {
            replica.setUsable(false, "can't reach it: " + e.getMessage());
            return;
        }
        while (!pending.isEmpty() && pending.peek().wal() <= replayed) upToDateAt = pending.poll().nanos();
        if (!primaryAnswers) return;   // lag unknown. Keep the last verdict: with the primary down, old pages beat none

        if (upToDateAt == null) {
            replica.setUsable(false, "still catching up");
            return;
        }
        Duration lag = pending.isEmpty() ? Duration.ZERO : Duration.ofNanos(System.nanoTime() - upToDateAt);
        replica.setUsable(lag.compareTo(maxLag) <= 0, "%.1f s behind".formatted(lag.toMillis() / 1000.0));
    }

    private boolean notePrimaryPosition() {
        try {
            long now = System.nanoTime();
            pending.add(new Position(now, position(primary, "pg_current_wal_lsn()")));
            if (pending.size() > 600) pending.pollLast();   // replica gone for long: the oldest entries are the ones that matter
            return true;
        } catch (SQLException e) {
            return false;
        }
    }

    private static long position(DataSource db, String function) throws SQLException {
        try (var c = db.getConnection(); var s = c.createStatement();
             var r = s.executeQuery("SELECT (" + function + " - '0/0'::pg_lsn)::bigint")) {
            r.next();
            long position = r.getLong(1);
            if (r.wasNull()) throw new SQLException("not a replica");   // pg_last_wal_replay_lsn() on a normal server
            return position;
        }
    }
}
