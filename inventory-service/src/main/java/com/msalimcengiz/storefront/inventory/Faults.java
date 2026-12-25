package com.msalimcengiz.storefront.inventory;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/**
 * Fault injection for the demo, the benchmark and the chaos test: this service can be told to
 * fail, to answer slowly, or to refuse everything. It also counts what it was asked, so a test
 * can check how many calls really arrived (retries, an open circuit).
 */
@Component
public class Faults {

    /** Boxed on purpose: a request names only the faults it wants, the rest default to "none". */
    public record Settings(Boolean down, Double errorRate, Long latencyMs) {
        static final Settings NONE = new Settings(false, 0.0, 0L);

        public Settings {
            down = down != null && down;
            errorRate = errorRate == null ? 0.0 : errorRate;
            latencyMs = latencyMs == null ? 0L : latencyMs;
        }
    }

    public record Stats(long requests, long failed) {}

    private volatile Settings settings = Settings.NONE;
    private final AtomicLong requests = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();

    public Settings settings() {
        return settings;
    }

    public void set(Settings next) {
        settings = next == null ? Settings.NONE : next;
    }

    public void reset() {
        settings = Settings.NONE;
        requests.set(0);
        failed.set(0);
    }

    public Stats stats() {
        return new Stats(requests.get(), failed.get());
    }

    /** Counts the request, waits if told to, and says whether this request must fail. */
    public boolean shouldFail() {
        requests.incrementAndGet();
        var now = settings;
        if (now.latencyMs() > 0) {
            try {
                Thread.sleep(now.latencyMs());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        boolean fail = now.down() || (now.errorRate() > 0 && ThreadLocalRandom.current().nextDouble() < now.errorRate());
        if (fail) {
            failed.incrementAndGet();
        }
        return fail;
    }
}
