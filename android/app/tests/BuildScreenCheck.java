package io.github.zakuro.android;

/** Host-side checks of the black screen's time left (BuildProgress), and of its fading and places (BuildScreen). */
public final class BuildScreenCheck {
    static int checks;

    static void require(boolean ok, String what) { checks++; if (!ok) throw new AssertionError(what); }

    static void says(BuildProgress p, long now, String expected) { require(p.timeLeft(now).equals(expected), "at " + now + ": " + p.timeLeft(now) + ", not " + expected); }

    public static void main(String[] args) {
        BuildProgress p = new BuildProgress();
        p.update("Linking the game's code…", BuildProgress.UNKNOWN, 0);
        says(p, 0, "");
        p.update("Compiling… 0 of 100 files", 0, 1_000);
        says(p, 1_000, "Estimating the time left");
        p.update("Compiling… 1 of 100 files", 0.5, 2_000);
        says(p, 2_000, "Estimating the time left");
        p.update("Compiling… 10 of 100 files\n1 min so far", 0.1, 61_000);
        require(p.step().equals("Compiling"), "the step without its numbers: " + p.step());
        says(p, 61_000, "About 9 min left");
        p.update("Compiling… 10 of 100 files\n2 min so far", 0.1, 121_000);
        says(p, 121_000, "About 8 min left");
        says(p, 560_000, "Less than a minute left");
        says(p, 5_000_000, "Less than a minute left");
        p.update("Compiling… 11 of 100 files", 0.01, 61_000);
        says(p, 61_000, "About 1 h 39 min left");
        p.update("Compiling shaders… 1 of 9", 0.1, 600_000);
        says(p, 600_000, "Estimating the time left");

        require(BuildScreen.shown(0) == 0, "starts dark");
        float before = 0, brightest = 0;
        long cycle = 0;
        for (long ms = 0; ms < 60_000; ms += 50) {
            float shown = BuildScreen.shown(ms);
            require(shown >= 0 && shown <= 1 && Math.abs(shown - before) < 0.05f, "fades slowly at " + ms);
            if (BuildScreen.cycle(ms) != cycle) require(before == 0 && shown < 0.01f, "moves only while dark at " + ms);
            cycle = BuildScreen.cycle(ms); before = shown; brightest = Math.max(brightest, shown);
        }
        require(cycle > 2 && brightest == 1, "fades in and out again");

        require(BuildScreen.place(0, 1000, 300) == 0 && BuildScreen.place(1, 1000, 300) == 700, "stays within the screen");
        require(BuildScreen.place(0.7f, 200, 300) == 0, "starts at the edge when it doesn't fit");
        System.out.println("BuildScreen: " + checks + " checks passed");
    }
}
