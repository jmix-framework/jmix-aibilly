package io.jmix.aibilly.proxy;

/**
 * Detects a streamed answer that has fallen into a loop: the last {@code N} characters of the
 * visible answer text already occurred at least {@code K} times earlier in it (non-overlapping
 * among themselves). Only the answer text is fed in — never reasoning deltas, which the model
 * server guards itself.
 * <p>
 * Cheap and bounded: it keeps a sliding window of the most recent answer text (at least 32K
 * characters, enough for a looping passage several thousand characters long to recur K times),
 * and checks only every {@code N/4} new characters. Once it has fired it stays fired.
 */
public final class LoopGuard {

    private static final int MIN_WINDOW = 32 * 1024;

    private final int tailChars;
    private final int minRepeats;
    private final int window;
    private final int checkEvery;

    private final StringBuilder text = new StringBuilder();
    private int sinceCheck;
    private boolean triggered;

    /**
     * @param tailChars  N — the tail length compared against the earlier answer
     * @param minRepeats K — earlier occurrences that make it a loop
     */
    public LoopGuard(int tailChars, int minRepeats) {
        this.tailChars = Math.max(1, tailChars);
        this.minRepeats = Math.max(1, minRepeats);
        this.window = Math.max(MIN_WINDOW, this.tailChars * (this.minRepeats + 1) * 8);
        this.checkEvery = Math.max(1, this.tailChars / 4);
    }

    /**
     * Appends more answer text and checks for a loop.
     *
     * @param delta the new visible text
     * @return whether the answer is (now) looping
     */
    public boolean append(String delta) {
        if (triggered || delta.isEmpty()) {
            return triggered;
        }
        text.append(delta);
        if (text.length() > 2 * window) {
            text.delete(0, text.length() - window);
        }
        sinceCheck += delta.length();
        if (sinceCheck >= checkEvery) {
            sinceCheck = 0;
            triggered = looping();
        }
        return triggered;
    }

    /**
     * @return whether the guard has fired
     */
    public boolean triggered() {
        return triggered;
    }

    private boolean looping() {
        int length = text.length();
        if (length < tailChars * (minRepeats + 1)) {
            return false;
        }
        int tailStart = length - tailChars;
        String tail = text.substring(tailStart);
        int found = 0;
        int from = 0;
        while (from < tailStart) {
            int at = text.indexOf(tail, from);
            if (at < 0 || at >= tailStart) {
                break;
            }
            if (++found >= minRepeats) {
                return true;
            }
            from = at + tailChars;
        }
        return false;
    }
}
