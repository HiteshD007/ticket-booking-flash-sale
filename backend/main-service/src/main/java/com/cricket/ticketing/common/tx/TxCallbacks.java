package com.cricket.ticketing.common.tx;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Runs Redis side effects once the DB transaction's outcome is known. Redis isn't part of the DB
 * transaction, so doing them earlier could announce or undo something that never happened.
 *
 * Best effort: the DB outcome is already final, so a failure is logged, not thrown. Every caller
 * must be safe if its callback never runs (app crash, Redis down).
 */
public final class TxCallbacks {

    private static final Logger log = LoggerFactory.getLogger(TxCallbacks.class);

    private TxCallbacks() { }

    public static void afterCommit(String what, Runnable action) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() { runQuietly(what, action); }
        });
    }

    /**
     * Only on a definite rollback. If the commit outcome is unknown (connection lost mid-commit) the
     * action is skipped, because the transaction may have committed.
     */
    public static void afterRollback(String what, Runnable action) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) runQuietly(what, action);
            }
        });
    }

    private static void runQuietly(String what, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            log.warn("{} failed: {}", what, e.toString());
        }
    }
}
