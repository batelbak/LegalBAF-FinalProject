package ac.qbaf.legalsim.simulation;

import ac.qbaf.legalsim.agents.DefenseAgent;
import ac.qbaf.legalsim.agents.JudgeAgent;
import ac.qbaf.legalsim.agents.JudgeAgent.ArgumentScore;
import ac.qbaf.legalsim.agents.JudgeAgent.Assessment;
import ac.qbaf.legalsim.agents.Language;
import ac.qbaf.legalsim.agents.PartyAgent.Draft;
import ac.qbaf.legalsim.agents.PartyAgent.Link;
import ac.qbaf.legalsim.agents.PartyAgent.Links;
import ac.qbaf.legalsim.agents.PartyAgent.Move;
import ac.qbaf.legalsim.agents.ProsecutorAgent;
import ac.qbaf.legalsim.data.LegalCase;
import ac.qbaf.legalsim.qbaf.ArgumentCategory;
import ac.qbaf.legalsim.qbaf.QbafGraph.Edge;
import ac.qbaf.legalsim.qbaf.QbafGraph.Relation;
import ac.qbaf.legalsim.simulation.RecordedHearing.Presented;
import ac.qbaf.legalsim.simulation.RecordedHearing.Pruned;
import ac.qbaf.legalsim.simulation.RecordedHearing.Verdict;
import ac.qbaf.legalsim.simulation.RecordedHearing.Weighed;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InteractiveHearingTest {
    private static final LegalCase CASE = new LegalCase("001-1", "X v. Y", "THE FACTS",
            List.of("REAL APPLICANT SUBMISSION"), List.of("REAL GOVERNMENT SUBMISSION"), true, LegalCase.VIOLATION);
    private static final Pattern LINE = Pattern.compile("^([AG]\\d+) \\(", Pattern.MULTILINE);

    private final Map<String, Double> scores = new HashMap<>();
    private final Map<String, String> duplicates = new HashMap<>();
    private final Map<String, List<String>> links = new HashMap<>();
    private final List<String> judgeMessages = Collections.synchronizedList(new ArrayList<>());
    private final List<String> opponentMessages = Collections.synchronizedList(new ArrayList<>());
    private volatile List<Draft> reply = List.of();
    private volatile boolean opponentFails;

    private InteractiveHearing hearing(String side) {
        return hearing(side, Language.ENGLISH);
    }

    private InteractiveHearing hearing(String side, Language language) {
        Function<String, Move> llm = message -> {
            opponentMessages.add(message);
            if (opponentFails) {
                throw new IllegalStateException("model down");
            }
            return new Move(reply);
        };
        Function<String, Links> linker = message -> new Links(
                links.entrySet().stream().map(e -> new Link(e.getKey(), e.getValue())).toList());
        JudgeAgent judge = new JudgeAgent(message -> {
            judgeMessages.add(message);
            List<ArgumentScore> result = new ArrayList<>();
            Matcher m = LINE.matcher(message.substring(message.indexOf("<arguments to assess>")));
            while (m.find()) {
                result.add(new ArgumentScore(m.group(1), ArgumentCategory.values()[0].id(),
                        scores.getOrDefault(m.group(1), 0.5), duplicates.getOrDefault(m.group(1), ""), "why"));
            }
            return new Assessment(result);
        });
        return new InteractiveHearing(CASE, side, new ProsecutorAgent(llm, linker), new DefenseAgent(llm, linker),
                judge, language);
    }

    @Test
    void agentsAndJudgeReceiveTheTextOfArticleTen() {
        String article = "Everyone has the right to freedom of expression";
        assertTrue(new ProsecutorAgent(m -> null, m -> null).systemPrompt().contains(article));
        assertTrue(new DefenseAgent(m -> null, m -> null).systemPrompt().contains(article));
        assertTrue(new JudgeAgent(m -> null).systemPrompt().contains(article));
    }

    private static List<String> types(List<Object> events) {
        return events.stream().map(e -> e instanceof Presented p ? "present " + p.argumentId()
                : e instanceof Weighed w ? "weigh " + w.argumentId()
                : e instanceof Pruned d ? "prune " + d.argumentId() : "other").toList();
    }

    @Test
    void theOpposingAgentAnswersEveryUserArgumentAndBothAreWeighed() {
        InteractiveHearing hearing = hearing("applicant");
        reply = List.of(new Draft("reply", "A1"));
        List<Object> events = hearing.argue("my point");

        assertEquals(List.of("present A1", "weigh A1", "present G1", "weigh G1"), types(events));
        // הכלל לבחירת היעדים (מתי לחבר גם להכרעה) מגיע ליריב בכל מהלך
        assertTrue(opponentMessages.get(0).contains(InteractiveHearing.LINK_RULE));
        Presented mine = (Presented) events.get(0);
        assertEquals(InteractiveHearing.USER, mine.agent());
        assertEquals(List.of(new Edge("A1", "V", Relation.SUPPORT)), mine.edges());
        assertEquals(List.of(new Edge("G1", "A1", Relation.ATTACK)), ((Presented) events.get(2)).edges());
        assertTrue(((Weighed) events.get(3)).violationStrength() < ((Weighed) events.get(1)).violationStrength());
        assertTrue(opponentMessages.get(0).contains("my point"));
        assertTrue(opponentMessages.stream().noneMatch(m -> m.contains("REAL")), "real submissions stay hidden");
    }

    @Test
    void theUserAlsoSpeaksFirstForTheGovernment() {
        InteractiveHearing hearing = hearing("government");
        reply = List.of(new Draft("reply", "G1"));
        List<Object> events = hearing.argue("my point");
        assertEquals(List.of("present G1", "weigh G1", "present A1", "weigh A1"), types(events));
        assertEquals(List.of(new Edge("G1", "NV", Relation.SUPPORT)), ((Presented) events.get(0)).edges());
        assertEquals(List.of(new Edge("A1", "G1", Relation.ATTACK)), ((Presented) events.get(2)).edges());
        links.put("G2", List.of("A1"));
        Presented second = (Presented) hearing.argue("rebuttal").get(0);
        assertEquals(List.of(new Edge("G2", "A1", Relation.ATTACK)), second.edges());
        assertEquals(2, second.round());
    }

    @Test
    void aReplyToAMergedArgumentMovesToTheOriginal() {
        InteractiveHearing hearing = hearing("applicant");
        hearing.argue("point");
        duplicates.put("A2", "A1");
        reply = List.of(new Draft("reply", "A2"));
        List<Object> events = hearing.argue("same point");
        assertEquals(List.of("present A2", "prune A2", "present G1", "weigh G1"), types(events));
        assertEquals("A1", ((Presented) events.get(2)).edges().get(0).to());
    }

    @Test
    void theAgentAndTheJudgeAnswerInTheChosenLanguage() {
        InteractiveHearing hearing = hearing("government", Language.HEBREW);
        reply = List.of(new Draft("תשובה", "G1"));
        hearing.argue("An argument in English does not change the choice");
        assertEquals(1, opponentMessages.size());
        assertEquals(2, judgeMessages.size());
        assertTrue(opponentMessages.get(0).contains("language of this hearing is Hebrew"));
        assertTrue(judgeMessages.stream().allMatch(m -> m.contains("language of this hearing is Hebrew")));
        assertThrows(IllegalArgumentException.class, () -> Language.fromCode("fr"));
    }

    @Test
    void aFailedMoveLeavesTheHearingUnchanged() {
        InteractiveHearing hearing = hearing("applicant");
        opponentFails = true;
        assertThrows(IllegalStateException.class, () -> hearing.argue("point"));
        opponentFails = false;
        assertEquals("A1", ((Presented) hearing.argue("point").get(0)).argumentId());
    }

    @Test
    void closingDecidesAndReportsWhatTurnedTheHearing() {
        InteractiveHearing hearing = hearing("applicant");
        assertThrows(IllegalArgumentException.class, hearing::close, "nothing was argued");
        scores.put("A1", 0.4);
        scores.put("G1", 0.9);
        reply = List.of(new Draft("strong", "NV"));
        hearing.argue("weak");
        Verdict verdict = (Verdict) hearing.close().get(0);

        assertEquals(LegalCase.NO_VIOLATION, verdict.predicted());
        assertEquals(LegalCase.VIOLATION, verdict.actual());
        assertEquals(List.of("G1"), hearing.tippingPoints().stream()
                .map(InteractiveHearing.TippingPoint::argumentId).toList());
        assertThrows(IllegalArgumentException.class, () -> hearing.argue("late"));
    }

    @Test
    void rejectsAnUnknownSideAndBlankText() {
        assertThrows(IllegalArgumentException.class, () -> hearing("judge"));
        InteractiveHearing hearing = hearing("applicant");
        assertThrows(IllegalArgumentException.class, () -> hearing.argue("  "));
    }
}
