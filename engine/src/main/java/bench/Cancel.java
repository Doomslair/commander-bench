package bench;

/** Stop request shared by a run and its games: queued games are skipped, running games are ended. */
public final class Cancel {
    private volatile boolean requested;

    public void request() {
        requested = true;
    }

    public boolean requested() {
        return requested;
    }

    public static boolean requested(Cancel c) {
        return c != null && c.requested;
    }
}
