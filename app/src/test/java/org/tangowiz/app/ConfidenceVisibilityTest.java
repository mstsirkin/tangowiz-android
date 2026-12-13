package org.tangowiz.app;
import org.junit.Test;
import static org.junit.Assert.*;
public class ConfidenceVisibilityTest {
    @Test public void fivePercentOrLessIsNotEligibleForPresentationOrHistory() {
        for (int percent = 0; percent <= 5; percent++) {
            assertFalse("percent=" + percent, ConfidenceVisibility.visible(percent));
        }
    }
    @Test public void sixPercentAndHigherRemainEligible() {
        assertTrue(ConfidenceVisibility.visible(6));
        assertTrue(ConfidenceVisibility.visible(100));
    }
    @Test public void cortinaGuessAfterRacingClubIsFiltered() {
        int percent = DisplayConfidence.percent(
                0.292512, DisplayConfidence.DEFAULT_A, DisplayConfidence.DEFAULT_B);
        assertEquals(5, percent);
        assertFalse(ConfidenceVisibility.visible(percent));
    }
}
