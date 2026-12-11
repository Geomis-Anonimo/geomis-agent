package com.geomis.auth;

import org.junit.jupiter.api.Test;

import java.time.*;

import static org.junit.jupiter.api.Assertions.*;

class LoginRateLimiterTest {

    static class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-11T12:00:00Z");
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return now; }
    }

    @Test
    void bloqueiaAposLimiteELiberaDepoisDaJanela() {
        MutableClock clock = new MutableClock();
        LoginRateLimiter l = new LoginRateLimiter(3, Duration.ofMinutes(15), clock);
        for (int i = 0; i < 3; i++) l.recordFailure("A@x.com");
        assertTrue(l.isBlocked("a@x.com"));
        clock.now = clock.now.plus(Duration.ofMinutes(16));
        assertFalse(l.isBlocked("a@x.com"));
    }

    @Test
    void sucessoZeraContagem() {
        LoginRateLimiter l = new LoginRateLimiter(2, Duration.ofMinutes(15), new MutableClock());
        l.recordFailure("a@x.com");
        l.reset("a@x.com");
        l.recordFailure("a@x.com");
        assertFalse(l.isBlocked("a@x.com"));
    }
}
