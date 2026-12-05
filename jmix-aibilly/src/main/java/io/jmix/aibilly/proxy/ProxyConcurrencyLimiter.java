package io.jmix.aibilly.proxy;

import org.jspecify.annotations.Nullable;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * In-memory counters of in-flight proxy requests, per user and in total. The upstream model
 * server works on one request at a time, so extra requests would only queue there (holding a
 * client connection and a slot each); the proxy refuses them up front instead (429, never
 * queues). Single-instance by design — the counters are not shared across a cluster.
 * <p>
 * A {@link Permit} is released exactly once, whatever ends the request (completion, upstream
 * error, client disconnect, timeout); releasing twice is harmless.
 */
public class ProxyConcurrencyLimiter {

    /**
     * Which limit refused a request.
     */
    public enum Rejection {
        USER,
        GLOBAL
    }

    /**
     * An acquired slot.
     */
    public final class Permit {

        private final String username;
        private final AtomicBoolean released = new AtomicBoolean();
        private final @Nullable Permit first;
        private final @Nullable Permit second;

        private Permit(String username) {
            this.username = username;
            this.first = null;
            this.second = null;
        }

        private Permit(Permit first, Permit second) {
            this.username = "";
            this.first = first;
            this.second = second;
        }

        /**
         * Frees the slot; idempotent.
         */
        public void release() {
            if (first != null && second != null) {
                first.release();
                second.release();
                return;
            }
            if (released.compareAndSet(false, true)) {
                synchronized (ProxyConcurrencyLimiter.this) {
                    perUser.computeIfPresent(username, (u, n) -> n <= 1 ? null : n - 1);
                    global--;
                }
            }
        }
    }

    /**
     * Outcome of {@link #tryAcquire}: a permit, or the limit that refused it.
     *
     * @param permit    the slot, when granted
     * @param rejection the limit hit, when refused
     */
    public record Attempt(@Nullable Permit permit, @Nullable Rejection rejection) {
    }

    private final ConcurrentHashMap<String, Integer> perUser = new ConcurrentHashMap<>();
    private int global;

    /**
     * Takes a slot if both limits allow it.
     *
     * @param username       the caller
     * @param perUserLimit   in-flight requests per user; {@code 0} = unlimited
     * @param globalLimit    in-flight requests overall; {@code 0} = unlimited
     * @return the permit or the rejection
     */
    public synchronized Attempt tryAcquire(String username, int perUserLimit, int globalLimit) {
        int mine = perUser.getOrDefault(username, 0);
        if (perUserLimit > 0 && mine >= perUserLimit) {
            return new Attempt(null, Rejection.USER);
        }
        if (globalLimit > 0 && global >= globalLimit) {
            return new Attempt(null, Rejection.GLOBAL);
        }
        perUser.merge(username, 1, Integer::sum);
        global++;
        return new Attempt(new Permit(username), null);
    }

    /**
     * Joins two slots into one that releases both; idempotent like any permit.
     *
     * @param first  a slot
     * @param second another slot, or {@code null}
     * @return a permit releasing both
     */
    public Permit combine(Permit first, @Nullable Permit second) {
        if (second == null) {
            return first;
        }
        return new Permit(first, second);
    }

    /**
     * @param username a user
     * @return the user's in-flight requests
     */
    public int inFlight(String username) {
        return perUser.getOrDefault(username, 0);
    }

    /**
     * @return in-flight requests overall
     */
    public synchronized int inFlight() {
        return global;
    }
}
