package dev.dave.shakers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * A clock that only moves when a test moves it.
 * <p>
 * It can also pause the next thread that reads it, which stops a transaction at an exact point: a test
 * arms a pause, starts the call on another thread, waits until it's paused at its clock read, does
 * something else in between, then lets it continue.
 */
public class TestClock extends Clock {

    private Instant now;
    private Pause pause;

    public TestClock(Instant start) {
        this.now = start;
    }

    public synchronized void set(Instant instant) {
        now = instant;
    }

    public synchronized void advance(Duration duration) {
        now = now.plus(duration);
    }

    // The next instant() call, from any thread, blocks until the returned Pause is resumed
    public synchronized Pause pauseNextRead() {
        pause = new Pause();
        return pause;
    }

    @Override
    public Instant instant() {
        Pause toWaitOn;
        synchronized (this) {
            toWaitOn = pause;
            pause = null;
        }
        if (toWaitOn != null) {
            toWaitOn.reached.countDown();
            try {
                toWaitOn.resumed.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        synchronized (this) {
            return now;
        }
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        throw new UnsupportedOperationException("TestClock is always UTC");
    }

    public static final class Pause {
        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch resumed = new CountDownLatch(1);

        public void awaitReached() throws InterruptedException {
            if (!reached.await(30, TimeUnit.SECONDS)) {
                throw new AssertionError("Nothing read the clock");
            }
        }

        public void resume() {
            resumed.countDown();
        }
    }
}
