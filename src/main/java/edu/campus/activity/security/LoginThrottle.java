package edu.campus.activity.security;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;

/** Single-server limits. Count pending checks before beginning expensive password verification. */
public final class LoginThrottle {
    private static final int MAX_KEYS = 4096;
    private static final long WINDOW_MS = 60_000;
    private final Map<String, Counter> counters = new HashMap<>();
    private final Clock clock;

    public LoginThrottle(Clock clock) {
        this.clock = clock;
    }

    public synchronized Attempt acquire(String username, String address) {
        long now = clock.millis();
        if (counters.size() >= MAX_KEYS - 1) {
            counters.values().removeIf(counter -> now >= counter.until);
        }
        Counter client = counter("ip:" + address, now);
        if (client == null || client.attempts >= 30) return null;
        Counter account = counter("user:" + username, now);
        if (account == null || account.attempts >= 5) return null;
        account.attempts++;
        client.attempts++;
        return new Attempt(account, client);
    }

    public final class Attempt {
        private final Counter account;
        private final Counter client;
        private boolean refunded;

        private Attempt(Counter account, Counter client) {
            this.account = account;
            this.client = client;
        }

        public void succeeded() {
            synchronized (LoginThrottle.this) {
                if (!refunded) {
                    account.attempts--;
                    client.attempts--;
                    refunded = true;
                }
            }
        }
    }

    private Counter counter(String key, long now) {
        Counter counter = counters.get(key);
        if (counter == null && counters.size() >= MAX_KEYS) return null;
        if (counter == null || now >= counter.until) {
            counter = new Counter(now + WINDOW_MS);
            counters.put(key, counter);
        }
        return counter;
    }

    private static final class Counter {
        private final long until;
        private int attempts;

        private Counter(long until) {
            this.until = until;
        }
    }
}
