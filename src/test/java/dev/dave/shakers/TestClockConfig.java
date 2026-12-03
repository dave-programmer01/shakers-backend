package dev.dave.shakers;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.time.Instant;

// Replaces Clock.systemUTC() (ClockConfig) for the tests that @Import this
@TestConfiguration
public class TestClockConfig {

    public static final Instant START = Instant.parse("2026-12-02T23:00:00Z");

    @Bean
    @Primary
    TestClock testClock() {
        return new TestClock(START);
    }
}
