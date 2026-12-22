package ac.qbaf.legalsim.llm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelGuardTest {
    @Test
    void stopsAfterThreeCrashesInARowButNotAfterScatteredOnes() {
        ModelGuard bad = new ModelGuard(20);
        bad.crashed("CUDA error");
        bad.crashed("CUDA error");
        assertNull(bad.stopped());
        bad.crashed("CUDA error");
        assertTrue(bad.stopped().contains("CUDA error"));

        ModelGuard fine = new ModelGuard(20);
        for (int i = 0; i < 10; i++) {
            fine.crashed("x");
            for (int j = 0; j < 20; j++) {
                fine.answered(10);
            }
        }
        assertNull(fine.stopped(), "one crash in 20 answers is not unusual");
    }

    @Test
    void stopsWhenCrashesAreFrequentEvenIfNeverInARow() {
        ModelGuard guard = new ModelGuard(20);
        for (int i = 0; i < ModelGuard.MIN_CRASHES; i++) {
            guard.answered(10);
            guard.crashed("x");
        }
        assertNotNull(guard.stopped());
    }

    @Test
    void theTimeLimitFollowsTheModelsOwnSpeed() {
        assertEquals(300 + 1000, new ModelGuard(20).limitSeconds(), 1e-9, "20 GB: 3 tokens a second");
        ModelGuard measured = new ModelGuard(20);
        for (int i = 0; i < 3; i++) {
            measured.answered(200);   // כמו gemma4:31b, איטי אבל תקין
        }
        assertEquals(300 + 800, measured.limitSeconds(), 1e-9);

        measured.tooSlow(1100);
        assertNull(measured.stopped());
        measured.tooSlow(1100);
        assertNotNull(measured.stopped());
    }
}
