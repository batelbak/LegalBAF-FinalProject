package ac.qbaf.legalsim.agents;

import ac.qbaf.legalsim.agents.LegalPoints.Label;
import ac.qbaf.legalsim.agents.LegalPoints.Labels;
import ac.qbaf.legalsim.agents.LegalPoints.Point;
import ac.qbaf.legalsim.agents.LegalPoints.Side;
import ac.qbaf.legalsim.data.LegalCase;
import ac.qbaf.legalsim.simulation.SimulationStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LegalPointsTest {
    /** טיעון אחד של שלושה משפטים שנחתך באמצע, ואחריו טיעון אחר. */
    private static final List<String> CUT = List.of(
            "The fine was excessive. It was three times her salary.", "It also deterred others. The law was unclear.");

    /** תוויות למשפטים 1, 2, 3... לפי מספרי הנקודות. */
    private static List<Label> labels(int... points) {
        List<Label> labels = new ArrayList<>();
        for (int point : points) {
            labels.add(new Label(labels.size() + 1, "reason " + point, point));
        }
        return labels;
    }

    private static LegalPoints answering(List<String> requests, List<List<Label>> answers) {
        return new LegalPoints(message -> {
            requests.add(message);
            return new Labels(answers.get(Math.min(requests.size(), answers.size()) - 1));
        });
    }

    @Test
    void aCutArgumentBecomesOneNodeWordForWord() {
        List<String> requests = new ArrayList<>();
        Side side = answering(requests, List.of(labels(7, 7, 7, 2))).group("applicant", CUT);

        assertEquals(List.of("The fine was excessive. It was three times her salary. It also deterred others.",
                "The law was unclear."), side.texts());
        assertEquals(List.of(new Point("reason 7", List.of(1, 2, 3)), new Point("reason 2", List.of(4))), side.points());
        assertEquals(List.of(), side.repaired());
        assertEquals(1, requests.size());
        assertTrue(requests.get(0).contains("3. It also deterred others.\n"));
    }

    @Test
    void sentencesEndWhereTheImportCutsThem() {
        assertEquals(List.of("See Lingens v. Austria, no. 9815/82, and Mr. X said \"stop.\"", "Then he left (in 2001).", "He won."),
                LegalPoints.sentences(List.of("See Lingens v. Austria, no. 9815/82, and Mr. X said \"stop.\" Then he left (in 2001). He won.")));
    }

    /** פסקאות שלמות (data/final-test/paragraphs) ואותן פסקאות אחרי החיתוך נותנות אותם משפטים, ולכן אותו קיבוץ. */
    @Test
    void wholeParagraphsGiveTheSameSentencesAsTheirPieces() {
        assertEquals(LegalPoints.sentences(CUT), LegalPoints.sentences(List.of(String.join(" ", CUT))));
    }

    @Test
    void anInvalidGroupingIsAskedAgainWithTheReason() {
        List<String> requests = new ArrayList<>();
        Side side = answering(requests, List.of(
                List.of(new Label(1, "a", 1), new Label(2, "a", 1), new Label(2, "b", 2), new Label(9, "b", 2)),
                labels(1, 1, 1, 2))).group("applicant", CUT);

        assertEquals(2, requests.size());
        assertTrue(requests.get(1).contains("missing sentences [3, 4]. sentences used more than once [2]. "
                + "numbers that do not exist [9]."));
        assertEquals(2, side.points().size());
        assertEquals(List.of(), side.repaired());
    }

    /** בריצה הראשונה עם מודל אמיתי המספרים היו חוקיים, אבל ה-JSON דלף לתוך הטקסט והם זזו בנקודה אחת. */
    @Test
    void anAnswerWithLeakedJsonIsNeverUsed() {
        List<Label> leaked = List.of(new Label(1, ": [13]}]}</think>{", 1), new Label(2, ":[1]", 2),
                new Label(3, "the fine", 2), new Label(4, "the law", 3));
        List<String> requests = new ArrayList<>();
        Side side = answering(requests, List.of(leaked, labels(1, 1, 1, 2))).group("applicant", CUT);
        assertTrue(requests.get(1).contains("no plain reason or no point number for [1, 2]."));
        assertEquals(2, side.points().size());

        assertThrows(IllegalStateException.class,
                () -> answering(new ArrayList<>(), List.of(leaked)).group("applicant", CUT));
    }

    @Test
    void aSingleForgottenSentenceJoinsTheOneBeforeItButMoreThanThatFails() {
        List<String> requests = new ArrayList<>();
        List<Label> oneMissing = List.of(new Label(1, "a", 1), new Label(2, "a", 1), new Label(4, "b", 2));
        Side side = answering(requests, List.of(oneMissing)).group("government", CUT);

        assertEquals(LegalPoints.ATTEMPTS, requests.size());
        assertEquals(List.of(new Point("a", List.of(1, 2, 3)), new Point("b", List.of(4))), side.points());
        assertEquals(List.of(3), side.repaired());
        assertThrows(IllegalStateException.class,
                () -> answering(new ArrayList<>(), List.of(oneMissing.subList(0, 2))).group("government", CUT));
    }

    @Test
    void theGroupingIsSavedOnceAndOldRunsStayAsTheyWere(@TempDir Path dir) throws Exception {
        LegalCase c = new LegalCase("001-1", "X v. Y", "facts", CUT, List.of("One reason only."), true, null);
        SimulationStore store = new SimulationStore(dir);
        List<String> requests = new ArrayList<>();
        LegalPoints grouper = answering(requests, List.of(labels(1, 1, 1, 2)));

        LegalCase grouped = store.group(c, grouper);
        assertEquals(2, grouped.applicantSubmissions().size());
        assertEquals(c.governmentSubmissions(), grouped.governmentSubmissions());
        assertEquals(grouped, store.group(c, grouper));
        assertEquals(1, requests.size(), "a single sentence needs no model, and a saved grouping is reused");

        // הקיבוץ שייך לנוסח אחר של התיק: לא משתמשים בו בטעות
        LegalCase changed = new LegalCase("001-1", "X v. Y", "facts", List.of("Other."), List.of("One reason only."), true, null);
        assertThrows(IllegalStateException.class, () -> store.withPoints(changed));

        LegalCase old = new LegalCase("001-2", "X v. Y", "facts", CUT, List.of("g"), true, null);
        store.saveStructure("001-2", Map.of("A1", List.of("V")));
        assertSame(old, store.group(old, grouper));
    }
}
