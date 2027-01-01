package edu.campus.activity;

import edu.campus.activity.security.LoginThrottle;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

public final class LoginThrottleCheck {
    private static final class TestClock extends Clock {
        long millis;
        public Instant instant() { return Instant.ofEpochMilli(millis); }
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
    }

    public static void main(String[] args) {
        TestClock clock = new TestClock();
        LoginThrottle limit = new LoginThrottle(clock);
        for (int i = 0; i < 100; i++) limit.acquire("student", "client").succeeded();
        for (int i = 0; i < 5; i++) {
            if (limit.acquire("student", "client" + i) == null) throw new AssertionError("Early denial");
        }
        if (limit.acquire("student", "other") != null) throw new AssertionError("Account limit");
        for (int i = 0; i < 30; i++) {
            if (limit.acquire("user" + i, "client") == null) throw new AssertionError("Early IP denial");
        }
        clock.millis = 59_999;
        if (limit.acquire("another", "client") != null) throw new AssertionError("IP limit");
        clock.millis = 60_000;
        if (limit.acquire("student", "client") == null) throw new AssertionError("Window reset");
        System.out.println("PASS: login limits by account and address, successful checks and expiry.");
    }
}
