package com.cricket.ticketing.common.replica;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * This read may be a few seconds old, so it goes to the read replica (D-051).
 *
 * Don't use it for anything that decides (seats, money), that a user has just changed, or that gets cached for long.
 * Has no effect inside a transaction that's already running: that one keeps its connection. Like @Transactional, it
 * works only on calls from another bean.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface FromReplica { }
