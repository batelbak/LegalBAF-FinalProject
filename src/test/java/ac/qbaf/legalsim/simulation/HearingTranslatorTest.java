package ac.qbaf.legalsim.simulation;

import ac.qbaf.legalsim.agents.Language;
import ac.qbaf.legalsim.simulation.HearingTranslator.Item;
import ac.qbaf.legalsim.simulation.HearingTranslator.Translation;
import ac.qbaf.legalsim.simulation.RecordedHearing.Presented;
import ac.qbaf.legalsim.simulation.RecordedHearing.Weighed;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HearingTranslatorTest {
    private static final List<Object> EVENTS = List.of(
            new Presented("present", 1, "prosecutor", "applicant", "A1", "claim", List.of()),
            new Weighed("weigh", 1, "A1", "other", 0.6, 0.6, "reason", Map.of("A1", 0.6), 0.8, 0.5, "violation"));

    @TempDir
    Path dir;

    @Test
    void translatesOnlyTheTextAndOnlyOnce() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HearingTranslator translator = new HearingTranslator(dir, message -> {
            calls.incrementAndGet();
            return new Translation(List.of(new Item("T1", "טענה"), new Item("T2", "נימוק")));
        });
        assertSame(EVENTS, translator.translate("001-1", EVENTS, Language.ENGLISH, false));
        assertEquals(EVENTS, translator.translate("001-1", EVENTS, Language.HEBREW, true), "demo: no model call");
        assertEquals(0, calls.get());

        List<Object> hebrew = translator.translate("001-1", EVENTS, Language.HEBREW, false);
        assertEquals("טענה", ((Presented) hebrew.get(0)).text());
        Weighed weighed = (Weighed) hebrew.get(1);
        assertEquals("נימוק", weighed.rationale());
        assertEquals(0.6, weighed.baseScore());
        assertEquals(hebrew, translator.translate("001-1", EVENTS, Language.HEBREW, false));
        assertEquals(1, calls.get());
    }

    @Test
    void anIncompleteTranslationIsRejected() {
        HearingTranslator translator = new HearingTranslator(dir,
                message -> new Translation(List.of(new Item("T1", "טענה"))));
        assertThrows(IllegalStateException.class,
                () -> translator.translate("001-1", EVENTS, Language.HEBREW, false));
    }
}
