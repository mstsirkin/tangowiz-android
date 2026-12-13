package org.tangowiz.app;

/** Capture intent and work generations. The service serializes transitions under its state lock. */
final class RecognitionRunState {
    static final long RELOAD_RESOURCES = -1L;

    private volatile boolean listening;
    private volatile boolean exiting;
    private volatile long generation;
    private boolean reloadPending;

    boolean isListening() { return listening; }
    boolean isExiting() { return exiting; }
    long getGeneration() { return generation; }

    void start() {
        if (!listening) restart();
    }

    void restart() {
        listening = true;
        invalidateCapture();
    }

    void invalidateCapture() {
        generation++;
    }

    void pause() {
        listening = false;
        invalidateCapture();
    }

    void exit() {
        exiting = true;
        pause();
    }

    void requestReload() {
        invalidateCapture();
        reloadPending = true;
    }

    boolean isActive(long token) {
        return listening && !exiting && generation == token;
    }

    boolean hasWork() {
        return listening || exiting || reloadPending;
    }

    Long nextWork() {
        if (exiting) return null;
        if (reloadPending) {
            reloadPending = false;
            return RELOAD_RESOURCES;
        }
        return listening ? generation : null;
    }
}
