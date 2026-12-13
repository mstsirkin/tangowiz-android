package org.tangowiz.app;

import org.junit.Test;

import static org.junit.Assert.*;

public class RecognitionRunStateTest {
    @Test public void reloadKeepsActiveListeningAndStartsAFreshCaptureGeneration() {
        RecognitionRunState state = new RecognitionRunState();
        state.start();
        long originalCapture = state.nextWork();

        state.requestReload();

        assertEquals(Long.valueOf(RecognitionRunState.RELOAD_RESOURCES), state.nextWork());
        assertFalse(state.isActive(originalCapture));
        assertTrue(state.isListening());
        long newCapture = state.nextWork();
        assertTrue(state.isActive(newCapture));
    }

    @Test public void reloadWhilePausedDoesNotStartCapture() {
        RecognitionRunState state = new RecognitionRunState();
        state.start();
        state.pause();
        state.requestReload();

        assertEquals(Long.valueOf(RecognitionRunState.RELOAD_RESOURCES), state.nextWork());
        assertFalse(state.hasWork());
        assertNull(state.nextWork());
    }

    @Test public void pauseDuringReloadPreventsCaptureFromRestarting() {
        RecognitionRunState state = new RecognitionRunState();
        state.start();
        state.requestReload();
        assertEquals(Long.valueOf(RecognitionRunState.RELOAD_RESOURCES), state.nextWork());

        state.pause();
        assertNull(state.nextWork());
    }

    @Test public void exitSupersedesAQueuedReload() {
        RecognitionRunState state = new RecognitionRunState();
        state.start();
        state.requestReload();
        state.exit();

        assertFalse(state.isListening());
        assertNull(state.nextWork());
    }
}
