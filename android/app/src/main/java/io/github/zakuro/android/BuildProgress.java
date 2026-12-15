package io.github.zakuro.android;

/** How far the running step of a job is, and how long it should still take. Used on the main thread. */
final class BuildProgress {
    /** A step that can't say how far it is. */
    static final double UNKNOWN = -1;
    /** No time is named before a step ran this long: its first files say too little. */
    private static final long MEASURE_MS = 10_000;
    private static final long MINUTE_MS = 60_000;

    /** The step's name: what its text says ahead of the numbers. */
    private String step = "";
    private double fraction = UNKNOWN;
    /** When the step began, and when its fraction last grew. */
    private long startedMs, grewMs;

    /** A clock for update and timeLeft. */
    static long now() { return System.nanoTime() / 1_000_000; }

    /** text is what the job says, "Step… numbers". */
    void update(String text, double fraction, long nowMs) {
        int end = text.indexOf('…');
        String said = end < 0 ? text : text.substring(0, end);
        if (!said.equals(step)) { step = said; startedMs = grewMs = nowMs; }
        else if (fraction != this.fraction) grewMs = nowMs;
        this.fraction = fraction;
    }

    String step() { return step; }

    /** 0 to 1, or UNKNOWN. */
    double fraction() { return fraction; }

    /** The step's time left at the rate it had so far, counted down since its last progress; -1 when it can't be told. */
    long leftMs(long nowMs) {
        if (fraction <= 0 || grewMs - startedMs < MEASURE_MS) return -1;
        double total = (grewMs - startedMs) / fraction;
        return Math.max(0, Math.round(startedMs + total - nowMs));
    }

    /** leftMs in words, or "" for a step that can't say how far it is. */
    String timeLeft(long nowMs) {
        if (fraction == UNKNOWN) return "";
        long left = leftMs(nowMs);
        if (left < 0) return "Estimating the time left";
        if (left < MINUTE_MS) return "Less than a minute left";
        long minutes = (left + MINUTE_MS / 2) / MINUTE_MS;
        return "About " + (minutes < 60 ? minutes + " min" : minutes / 60 + " h " + minutes % 60 + " min") + " left";
    }
}
