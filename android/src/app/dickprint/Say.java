// PURPLE EDIT
package app.dickprint;

/** What the printing code tells the screen, and how it hears CANCEL. */
interface Say {
    void step(String step, int value);
    boolean cancelled();

    /** Printing stopped, with a reason and what to do about it. */
    final class Stop extends Exception {
        final String what;
        final boolean retry;   // nothing had been sent yet, so another way in is worth trying
        Stop(String why, String what, boolean retry) { super(why); this.what = what; this.retry = retry; }
        Stop(String why, String what) { this(why, what, false); }
    }
}
