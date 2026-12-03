package dev.dave.shakers;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// Shared by the service tests
public final class TestSupport {

    private TestSupport() {
    }

    // Starts each task on its own thread, holds them all at a start line, releases them together,
    // and returns what each one threw
    public static List<Throwable> runAtOnce(List<Callable<?>> tasks) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (Callable<?> task : tasks) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    go.await();
                    return task.call();
                }));
            }
            ready.await();
            go.countDown();

            List<Throwable> failures = new ArrayList<>();
            for (Future<?> future : futures) {
                try {
                    future.get(30, TimeUnit.SECONDS);
                } catch (ExecutionException e) {
                    failures.add(e.getCause());
                }
            }
            return failures;
        } finally {
            executor.shutdownNow();
        }
    }

    // What GlobalExceptionHandler turns into a 409
    public static boolean isConflict(Throwable e) {
        return e instanceof DataIntegrityViolationException
                || e instanceof OptimisticLockingFailureException
                || hasStatus(e, 409);
    }

    public static void assertConflict(ThrowingCallable call) {
        assertThatThrownBy(call).matches(TestSupport::isConflict, "a 409 Conflict");
    }

    public static void assertForbidden(ThrowingCallable call) {
        assertStatus(call, 403);
    }

    public static void assertBadRequest(ThrowingCallable call) {
        assertStatus(call, 400);
    }

    private static void assertStatus(ThrowingCallable call, int status) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(status));
    }

    private static boolean hasStatus(Throwable e, int status) {
        return e instanceof ResponseStatusException r && r.getStatusCode().value() == status;
    }
}
