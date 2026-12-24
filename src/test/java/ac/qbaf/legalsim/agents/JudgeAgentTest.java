package ac.qbaf.legalsim.agents;

import ac.qbaf.legalsim.agents.JudgeAgent.ArgumentScore;
import ac.qbaf.legalsim.agents.JudgeAgent.Assessment;
import ac.qbaf.legalsim.agents.JudgeAgent.PartyArgument;
import ac.qbaf.legalsim.agents.JudgeAgent.ScoredArgument;
import ac.qbaf.legalsim.agents.PartyAgent.Draft;
import ac.qbaf.legalsim.agents.PartyAgent.Link;
import ac.qbaf.legalsim.agents.PartyAgent.Links;
import ac.qbaf.legalsim.agents.PartyAgent.Move;
import ac.qbaf.legalsim.data.LegalCase;
import ac.qbaf.legalsim.qbaf.ArgumentCategory;
import ac.qbaf.legalsim.qbaf.QbafGraph;
import ac.qbaf.legalsim.qbaf.QbafGraph.Edge;
import ac.qbaf.legalsim.qbaf.QbafGraph.Relation;
import ac.qbaf.legalsim.qbaf.QbafSemantics.Ruling;
import ac.qbaf.legalsim.simulation.RecordedHearing;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JudgeAgentTest {
    private static final LegalCase CASE = new LegalCase("001-1", "X v. Y", "facts",
            List.of("public figures must accept criticism", "the fine was excessive"),
            List.of("the words were insulting"), true, LegalCase.VIOLATION);

    private static JudgeAgent fakeJudge(List<ArgumentScore> scores) {
        return new JudgeAgent(message -> new Assessment(scores));
    }

    /** הגרף כפי שהסוכנים בונים אותו: A1 ו-A2 תומכים ב-V, G1 תוקף את A1. */
    private static QbafGraph presentedGraph() {
        QbafGraph graph = LegalCase.emptyGraph();
        ProsecutorAgent prosecutor = new ProsecutorAgent(m -> null);
        DefenseAgent defense = new DefenseAgent(m -> null);
        prosecutor.present(graph, "A1", "public figures must accept criticism", QbafGraph.VIOLATION);
        defense.present(graph, "G1", "the words were insulting", "A1");
        prosecutor.present(graph, "A2", "the fine was excessive", QbafGraph.VIOLATION);
        return graph;
    }

    @Test
    void relationsFollowFromTheSides() {
        QbafGraph graph = presentedGraph();
        ProsecutorAgent prosecutor = new ProsecutorAgent(m -> null);
        DefenseAgent defense = new DefenseAgent(m -> null);

        assertEquals(Relation.SUPPORT, graph.edgesFrom("A1").get(0).relation());
        assertEquals(Relation.ATTACK, graph.edgesFrom("G1").get(0).relation());
        assertEquals(Relation.ATTACK, defense.relationTo(graph, QbafGraph.VIOLATION));
        assertEquals(Relation.ATTACK, prosecutor.relationTo(graph, "G1"));
        assertEquals(Relation.SUPPORT, prosecutor.relationTo(graph, "A2"));
        assertEquals(Relation.SUPPORT, defense.relationTo(graph, "G1"));
        graph.partyArguments().forEach(a -> assertNull(a.baseScore()));
    }

    @Test
    void oneArgumentAnswersSeveralNodesWithTheRightRelationToEach() {
        QbafGraph graph = presentedGraph();
        DefenseAgent defense = new DefenseAgent(m -> null);

        // טיעון ממשלתי אחד: תומך ב-NV, תוקף את A2 ומחזק את G1. גם V נקרא כנקודה עיקרית של הצד שלו. הסוכן בוחר את היעדים, היחס נגזר מהצד
        List<Edge> edges = defense.present(graph, "G2", "one point, three targets", List.of("V", "A2", "G1"));

        assertEquals(List.of(new Edge("G2", "NV", Relation.SUPPORT),
                new Edge("G2", "A2", Relation.ATTACK), new Edge("G2", "G1", Relation.SUPPORT)), edges);
        assertTrue(PartyAgent.describe(graph)
                .contains("G2 (government) supports NV, attacks A2, supports G1: "));
    }

    @Test
    void reuseAddsEdgesFromAnExistingArgumentAndSkipsInvalidOnes() {
        QbafGraph graph = presentedGraph();
        ProsecutorAgent prosecutor = new ProsecutorAgent(m -> null);
        DefenseAgent defense = new DefenseAgent(m -> null);
        defense.present(graph, "G2", "the fine was modest", "A2");

        // A1 עונה ל-G1 שתוקף אותו וגם ל-G2. אל V כבר יש קשת
        List<Edge> added = prosecutor.reuse(graph, "A1", List.of("G1", "V", "G2"));

        assertEquals(List.of(new Edge("A1", "G1", Relation.ATTACK), new Edge("A1", "G2", Relation.ATTACK)), added);
        assertEquals(3, graph.edgesFrom("A1").size());
        assertThrows(IllegalArgumentException.class, () -> prosecutor.reuse(graph, "G1", List.of("V")));
    }

    @Test
    void argueKeepsOnlyValidItems() {
        QbafGraph graph = presentedGraph();
        new DefenseAgent(m -> null).present(graph, "G2", "the fine was modest", "A2");
        ProsecutorAgent prosecutor = new ProsecutorAgent(m -> new Move(Arrays.asList(
                new Draft("new point", List.of("G2", "G2", "X9")),          // יעד כפול ויעד לא קיים מסוננים
                new Draft("no valid target", List.of("X9")),                 // בלי יעד תקין: השורש
                new Draft("", List.of("V")),                                 // בלי טקסט: נזרק
                new Draft("ignored", List.of("G2", "G1"), "A1"),             // שימוש חוזר: גם נגד G1 שתוקף את A1
                new Draft("not mine", List.of("G2", "NV", "V"), "G1"),       // של הצד השני: טיעון חדש. V ו-NV הם השורש של הצד, V
                null,
                new Draft("pointless reuse", List.of("V"), "A1"))));         // הקשת אל V כבר קיימת: נזרק

        List<Draft> drafts = prosecutor.argue("facts", graph, 2, 10);

        assertEquals(4, drafts.size());
        assertEquals(new Draft("new point", List.of("G2"), null), drafts.get(0));
        assertEquals(List.of("V"), drafts.get(1).targets());
        assertEquals(new Draft("public figures must accept criticism", List.of("G2", "G1"), "A1"), drafts.get(2));
        assertTrue(drafts.get(2).isReuse());
        assertEquals(new Draft("not mine", List.of("V", "G2"), null), drafts.get(3));
        assertEquals(2, prosecutor.argue("facts", graph, 2, 2).size());
    }

    /** כל צד שומע רק על השורש שלו, וטיעון של הממשלה שמכוון אל V או אל NV מגיע אל NV פעם אחת. */
    @Test
    void theGovernmentsMainPointsGoToItsOwnDecision() {
        QbafGraph graph = presentedGraph();
        DefenseAgent defense = new DefenseAgent(m -> new Move(List.of(new Draft("main", List.of("V", "NV")),
                new Draft("", List.of("V"), "G1"))));
        List<Draft> drafts = defense.argue("facts", graph, 2, 10);
        assertEquals(List.of("NV"), drafts.get(0).targets());
        assertEquals(List.of("NV"), drafts.get(1).targets());
        for (String prompt : List.of(defense.systemPrompt(), defense.linkingPrompt())) {
            assertTrue(prompt.contains("It targets NV when it is a main point: it supports NV itself"));
            assertTrue(prompt.contains("At its top are two decisions"));
        }
        assertTrue(new ProsecutorAgent(m -> null).systemPrompt().contains("argumentation graph. At its top are two decisions"));
        assertTrue(new ProsecutorAgent(m -> null).systemPrompt().contains("(targets V)"));
        assertTrue(new JudgeAgent(m -> null).systemPrompt().contains("two decisions at the top"));
    }

    @Test
    void judgeSeesWhatEachArgumentAnswers() {
        String[] seen = new String[1];
        JudgeAgent judge = new JudgeAgent(message -> {
            seen[0] = message;
            return new Assessment(List.of(new ArgumentScore("G1", "tone_and_form", 0.5, "r")));
        });
        QbafGraph graph = presentedGraph();

        judge.assess(CASE.facts(), List.of(new PartyArgument("G1", "government", "the words were insulting")), graph);

        assertTrue(seen[0].contains("G1 (government) attacks A1: the words were insulting"));
        assertTrue(seen[0].contains("A1 (applicant) supports V:"));
        assertTrue(seen[0].contains("V (decision): " + LegalCase.VIOLATION_TEXT));
        assertTrue(seen[0].contains("NV (decision): " + LegalCase.NO_VIOLATION_TEXT));
    }

    @Test
    void judgeSetsBaseScoresAndTheSemanticsDecides() {
        JudgeAgent judge = fakeJudge(List.of(
                new ArgumentScore("A1", "target_status", 0.8, "r"),
                new ArgumentScore("A2", "sanction", 0.6, "r"),
                new ArgumentScore("G1", "tone_and_form", 0.5, "r")));
        QbafGraph graph = presentedGraph();

        List<ScoredArgument> scored = judge.assess(CASE.facts(), JudgeAgent.argumentsIn(graph), graph);
        judge.weigh(graph, scored, Map.of(ArgumentCategory.SEVERITY_OF_SANCTION, 0.5));
        Ruling ruling = judge.decide(graph);

        assertEquals(ArgumentCategory.STATUS_OF_PERSON, graph.argument("A1").category());
        assertEquals(0.3, graph.argument("A2").baseScore(), 1e-9);
        // A1: 0.8 מותקף ע"י G1 (0.5) → 0.4. תומכי V: 0.4 ו-0.3 → 0.58. σ(V) = 0.5 + 0.5·0.58 = 0.79
        assertEquals(0.4, ruling.strengths().get("A1"), 1e-9);
        assertEquals(0.79, ruling.violationStrength(), 1e-9);
        assertEquals(LegalCase.VIOLATION, ruling.leading());
        assertEquals("DF-QuAD", judge.semanticsName());
    }

    @Test
    void judgeCanFlagADuplicate() {
        JudgeAgent judge = fakeJudge(List.of(
                new ArgumentScore("A1", "other", 0.5, "", "r"),
                new ArgumentScore("A2", "other", 0.5, " A1 ", "restates A1"),
                new ArgumentScore("G1", "other", 0.5, "none", "r")));

        List<ScoredArgument> scored = judge.assess(CASE.facts(), JudgeAgent.argumentsIn(presentedGraph()));

        assertNull(scored.get(0).duplicateOf());
        assertNull(scored.get(1).duplicateOf(), "G1 said 'none'");
        assertEquals("A1", scored.get(2).duplicateOf());
        assertNull(scored.get(2).withoutDuplicate().duplicateOf());
    }

    @Test
    void savesTheLegalFactorAndDerivesTheCategory() {
        List<ScoredArgument> scored = fakeJudge(List.of(
                new ArgumentScore("A1", "r", " legal_basis ", "sanction", false, 0.8, ""),
                new ArgumentScore("A2", "r", "sanction", "sanction", false, 0.6, ""),
                new ArgumentScore("G1", "r", "interference", "made_up", true, 0.5, "")))
                .assess(CASE.facts(), JudgeAgent.argumentsIn(presentedGraph()));

        assertEquals("legal_basis", scored.get(0).factor());
        assertEquals("sanction", scored.get(0).secondFactor());
        assertEquals(ArgumentCategory.LAWFULNESS_AND_AIM, scored.get(0).category());
        assertEquals("interference", scored.get(1).factor());
        assertNull(scored.get(1).secondFactor(), "an unknown second factor is ignored");
        assertTrue(scored.get(1).concession());
        assertNull(scored.get(2).secondFactor(), "the second factor must differ from the first");
    }

    @Test
    void anAdmissionCountsAsZeroAndKeepsTheJudgesScore() {
        QbafGraph graph = LegalCase.emptyGraph();
        new DefenseAgent(m -> null).present(graph, "G1", "we accept that there was an interference", "V");
        JudgeAgent judge = fakeJudge(List.of(new ArgumentScore("G1", "r", "interference", "", true, 0.7, "")));

        List<ScoredArgument> scored = judge.assess(CASE.facts(), JudgeAgent.argumentsIn(graph), graph);
        judge.weigh(graph, scored, Map.of());

        assertEquals(0.7, scored.get(0).strength());
        assertEquals(0.0, graph.argument("G1").baseScore());
        Ruling ruling = judge.decide(graph);
        assertEquals(0.5, ruling.violationStrength());
        assertTrue(ruling.closeCall());
    }

    @Test
    void bothKindsOfHearingGiveTheAgentsTheSameLinkRules() {
        ProsecutorAgent agent = new ProsecutorAgent(m -> null, m -> null);
        String rules = agent.systemPrompt().substring(agent.systemPrompt().indexOf("- It supports an argument"),
                agent.systemPrompt().indexOf("You receive only"));
        assertTrue(agent.linkingPrompt().contains(rules.strip()));
    }

    @Test
    void rejectsMissingScoreOrUnknownFactor() {
        List<PartyArgument> arguments = JudgeAgent.argumentsIn(presentedGraph());

        assertThrows(IllegalStateException.class, () -> fakeJudge(List.of(
                new ArgumentScore("A1", "other", 0.5, "r"))).assess(CASE.facts(), arguments));
        assertThrows(IllegalArgumentException.class, () -> fakeJudge(List.of(
                new ArgumentScore("A1", "made_up", 0.5, "r"),
                new ArgumentScore("A2", "other", 0.5, "r"),
                new ArgumentScore("G1", "other", 0.5, "r"))).assess(CASE.facts(), arguments));
    }

    @Test
    void asksAgainOnlyForTheSkippedArguments() {
        List<PartyArgument> arguments = JudgeAgent.argumentsIn(presentedGraph());
        List<String> requests = new java.util.ArrayList<>();
        JudgeAgent judge = new JudgeAgent(message -> {
            requests.add(message);
            return new JudgeAgent.Assessment(requests.size() == 1
                    ? List.of(new ArgumentScore("A1", "other", 0.5, "r"), new ArgumentScore("A2", "other", 0.6, "r"))
                    : List.of(new ArgumentScore("G1", "other", 0.7, "r"), new ArgumentScore("A1", "other", 0.1, "r")));
        });

        var scored = judge.assess(CASE.facts(), arguments);

        assertEquals(2, requests.size());
        assertTrue(requests.get(1).contains("missing or invalid for: G1. "));
        assertEquals(arguments.stream().map(PartyArgument::id).toList(),
                scored.stream().map(s -> s.argument().id()).toList());
        // הציון הראשון של A1 נשמר
        assertEquals(0.5, scored.stream().filter(s -> s.argument().id().equals("A1")).findFirst().orElseThrow().strength());
    }

    @Test
    void submissionsMayAnswerAnyOtherSubmission() {
        String[] seen = new String[1];
        List<PartyAgent.Submission> order = List.of(
                new PartyAgent.Submission("A1", "applicant", "a1"), new PartyAgent.Submission("G1", "government", "g1"),
                new PartyAgent.Submission("A2", "applicant", "a2"), new PartyAgent.Submission("G2", "government", "g2"));
        // G1 עונה ל-A2, שבא אחריו (חוקי), ומסומן גם אל V — שני היעדים נשמרים, כמו בסימולציה; A1 לא של ההגנה, ולכן מתעלמים
        DefenseAgent defense = new DefenseAgent(m -> null, message -> {
            seen[0] = message;
            return new Links(List.of(new Link("G1", List.of("A2", "V")), new Link("G2", List.of("NV", "V")),
                    new Link("A1", List.of("G1"))));
        });
        ProsecutorAgent prosecutor = new ProsecutorAgent(m -> null,
                message -> new Links(List.of(new Link("A1", List.of("V")), new Link("A2", List.of("G1", "A1", "A2")))));

        Map<String, List<String>> defenseLinks = defense.linkSubmissions(CASE.facts(), order);
        Map<String, List<String>> prosecutionLinks = prosecutor.linkSubmissions(CASE.facts(), order);

        assertEquals(Map.of("G1", List.of("V", "A2"), "G2", List.of("V")), defenseLinks);
        // A2 עונה ל-G1 ול-A1, אבל לא לעצמו
        assertEquals(Map.of("A1", List.of("V"), "A2", List.of("G1", "A1")), prosecutionLinks);
        // המודל רואה מזהים מעורבבים, S1 עד S4, ולא A1/G1 שמפתים אותו לקשר לפי מספר
        assertTrue(java.util.regex.Pattern.compile("S\\d \\(applicant\\): a2").matcher(seen[0]).find());
        assertFalse(seen[0].contains("G1"));
    }

    private static final List<PartyAgent.Submission> FOUR = List.of(
            new PartyAgent.Submission("A1", "applicant", "a1"), new PartyAgent.Submission("G1", "government", "g1"),
            new PartyAgent.Submission("A2", "applicant", "a2"), new PartyAgent.Submission("G2", "government", "g2"));

    /** כללי הגרף לא תלויים בסדר ברשימה, ולכן אף צד לא מרוויח ממנו. */
    private static void rules(Map<String, List<String>> links, Map<String, List<String>> expected) {
        assertEquals(expected, RecordedHearing.newStructure(FOUR, links));
        assertEquals(expected, RecordedHearing.newStructure(
                List.of(FOUR.get(3), FOUR.get(2), FOUR.get(1), FOUR.get(0)), links));
        assertEquals(expected, RecordedHearing.read(FOUR, expected), "the rules leave their own result as it is");
    }

    @Test
    void argumentsThatContradictEachOtherKeepBothLinks() {
        Map<String, List<String>> links = Map.of("A1", List.of("V", "G1"), "G1", List.of("V", "A1"),
                "A2", List.of("G1"), "G2", List.of("V", "A2"));
        rules(links, links);
    }

    @Test
    void aReasonReachesTheRootOnlyThroughTheArgumentItSupports() {
        rules(Map.of("A1", List.of("V"), "G1", List.of("V"), "A2", List.of("V", "A1", "G1"), "G2", List.of("NV")),
                Map.of("A1", List.of("V"), "G1", List.of("V"), "A2", List.of("A1", "G1"), "G2", List.of("V")));
    }

    @Test
    void argumentsCannotSupportThemselvesInACircle() {
        rules(Map.of("A1", List.of("A2", "V"), "A2", List.of("A1", "G1"), "G1", List.of("V"), "G2", List.of("V")),
                Map.of("A1", List.of("V"), "A2", List.of("G1"), "G1", List.of("V"), "G2", List.of("V")));
    }

    @Test
    void aGroupThatAnswersOnlyItselfIsConnectedToTheRoot() {
        // A1 ו-G1 סותרים זה את זה, A2 הוא נימוק ל-A1 ו-G2 עונה ל-A2: רק A1 ו-G1 מתחברים לשורש
        rules(Map.of("A1", List.of("G1"), "G1", List.of("A1"), "A2", List.of("A1"), "G2", List.of("A2")),
                Map.of("A1", List.of("V", "G1"), "G1", List.of("V", "A1"), "A2", List.of("A1"), "G2", List.of("A2")));
    }

    @Test
    void theOutlineOfASidePlacesReasonsUnderTheirHeading() {
        String[] seen = new String[1];
        PartyAgent agent = new PartyAgent(m -> null,
                message -> new Links(List.of(new Link(label(message, "a1"), List.of("V")),
                        new Link(label(message, "a2"), List.of("V", label(message, "g1"))))),
                message -> {
                    seen[0] = message;
                    String a1 = message.contains("S1: a1") ? "S1" : message.contains("S2: a1") ? "S2" : message.contains("S3: a1") ? "S3" : "S4";
                    String a2 = message.contains("S1: a2") ? "S1" : message.contains("S2: a2") ? "S2" : message.contains("S3: a2") ? "S3" : "S4";
                    return new PartyAgent.Outline(List.of(new PartyAgent.Place(a1, "r", ""), new PartyAgent.Place(a2, "r", a1)));
                }) {
            @Override
            public String side() {
                return "applicant";
            }

            @Override
            public String decision() {
                return LegalCase.VIOLATION;
            }

            @Override
            public String role() {
                return "prosecutor";
            }

            @Override
            protected String idPrefix() {
                return "A";
            }

            @Override
            protected String simulatedIdPrefix() {
                return "P";
            }

            @Override
            protected List<String> submissionsOf(LegalCase legalCase) {
                return legalCase.applicantSubmissions();
            }

            @Override
            protected String brief() {
                return "";
            }
        };
        Map<String, List<String>> links = agent.linkSubmissions("facts", FOUR);
        assertEquals(Map.of("A1", List.of("V"), "A2", List.of("V", "G1", "A1")), links);
        assertFalse(seen[0].contains("g1"), "the outline shows one side only");
        assertEquals(List.of("G1", "A1"), RecordedHearing.newStructure(FOUR, links).get("A2"));
    }

    /** הרוב אומר שהטענה היא נימוק, אבל לא לאותה טענה: היא הולכת אל הכותרת הרחבה יותר, ובלי כזאת אין קישור. */
    @Test
    void splitVotesOnTheHeadingGoToTheWiderOne() {
        List<PartyAgent.Submission> order = List.of(
                new PartyAgent.Submission("A1", "applicant", "a1"), new PartyAgent.Submission("A2", "applicant", "a2"),
                new PartyAgent.Submission("A3", "applicant", "a3"), new PartyAgent.Submission("A4", "applicant", "a4"));
        Map<String, List<String>> links = PartyAgent.majority(order, List.of(
                Map.of("A1", List.of("V"), "A2", List.of("V"), "A3", List.of("A1"), "A4", List.of("A1")),
                Map.of("A1", List.of("V"), "A2", List.of("V"), "A3", List.of("A2"), "A4", List.of("A1")),
                Map.of("A1", List.of("V"), "A2", List.of("A1"), "A3", List.of("V"), "A4", List.of("V"))));
        assertEquals(Map.of("A1", List.of("V"), "A2", List.of("V"), "A3", List.of("A1"), "A4", List.of("A1")), links);
    }

    /** המודל עונה עם המזהים המעורבבים, והתוצאה חוזרת למזהים הרגילים. */
    @Test
    void shuffledIdsAreTranslatedBack() {
        List<PartyAgent.Submission> order = List.of(
                new PartyAgent.Submission("A1", "applicant", "a1"), new PartyAgent.Submission("G1", "government", "g1"),
                new PartyAgent.Submission("A2", "applicant", "a2"), new PartyAgent.Submission("G2", "government", "g2"));
        DefenseAgent defense = new DefenseAgent(m -> null, message -> new Links(List.of(
                new Link(label(message, "g1"), List.of(label(message, "a2"))),
                new Link(label(message, "g2"), List.of("NV")))));

        assertEquals(Map.of("G1", List.of("A2"), "G2", List.of("V")), defense.linkSubmissions(CASE.facts(), order));
    }

    private static String label(String message, String text) {
        var line = java.util.regex.Pattern.compile("(S\\d+) \\(\\w+\\): " + text + "\\n").matcher(message);
        assertTrue(line.find());
        return line.group(1);
    }

    @Test
    void onlyLinksThatMostShufflesAgreeOnAreKept() {
        List<PartyAgent.Submission> order = List.of(
                new PartyAgent.Submission("A1", "applicant", "a1"), new PartyAgent.Submission("G1", "government", "g1"),
                new PartyAgent.Submission("A2", "applicant", "a2"), new PartyAgent.Submission("G2", "government", "g2"));

        Map<String, List<String>> links = PartyAgent.majority(order, List.of(
                Map.of("A1", List.of("V"), "G1", List.of("A1"), "A2", List.of("G1"), "G2", List.of("NV", "V")),
                Map.of("A1", List.of("V"), "G1", List.of("A1"), "A2", List.of("G2"), "G2", List.of("NV")),
                Map.of("A1", List.of("NV"), "G1", List.of("NV"), "A2", List.of("V"), "G2", List.of("NV"))));

        assertEquals(Map.of("A1", List.of("V"), "G1", List.of("A1"), "A2", List.of("V"), "G2", List.of("V")), links);
    }

    @Test
    void aLinkToEveryEarlierNodeIsAskedAgainThenFallsBackToTheClaim() {
        // המודל מעתיק את כל הרשימה המותרת ל-G2 (V, A1, G1, A2, A3): נשאל שוב, ובפעם השנייה עונה נכון
        List<String> messages = new java.util.ArrayList<>();
        DefenseAgent defense = new DefenseAgent(m -> null, message -> {
            messages.add(message);
            return messages.size() == 1
                    ? new Links(List.of(new Link("G1", List.of("V")), new Link("G2", List.of("V", "A1", "G1", "A2", "A3"))))
                    : new Links(List.of(new Link("G2", List.of("A2"))));
        });
        List<PartyAgent.Submission> order = List.of(
                new PartyAgent.Submission("A1", "applicant", "a1"), new PartyAgent.Submission("G1", "government", "g1"),
                new PartyAgent.Submission("A2", "applicant", "a2"), new PartyAgent.Submission("G2", "government", "g2"),
                new PartyAgent.Submission("A3", "applicant", "a3"));

        Map<String, List<String>> links = defense.linkSubmissions(CASE.facts(), order);

        assertEquals(List.of("V"), links.get("G1"));
        assertEquals(List.of("A2"), links.get("G2"));
        assertEquals(2, messages.size());
        assertTrue(messages.get(1).contains("Your previous answer gave " + label(messages.get(1), "g2") + " more than"));

        // אם גם התשובה השנייה מעתיקה את הרשימה, הטענה נשארת נקודה עיקרית נגד השורש
        DefenseAgent stubborn = new DefenseAgent(m -> null,
                message -> new Links(List.of(new Link("G2", List.of("A1", "G1", "A2", "A3")))));
        assertEquals(List.of("V"), stubborn.linkSubmissions(CASE.facts(), order).get("G2"));
    }

    @Test
    void aSideWithNoMainPointIsAskedAgainThenKeepsItsFirstSubmissionAtTheClaim() {
        List<PartyAgent.Submission> order = List.of(
                new PartyAgent.Submission("A1", "applicant", "a1"), new PartyAgent.Submission("G1", "government", "g1"),
                new PartyAgent.Submission("A2", "applicant", "a2"), new PartyAgent.Submission("G2", "government", "g2"));
        // בפעם הראשונה כל טענות המבקש הן תגובות; בשנייה A2 הוא נקודה עיקרית
        List<String> messages = new java.util.ArrayList<>();
        ProsecutorAgent prosecutor = new ProsecutorAgent(m -> null, message -> {
            messages.add(message);
            return messages.size() == 1
                    ? new Links(List.of(new Link("A1", List.of("G1")), new Link("A2", List.of("G2"))))
                    : new Links(List.of(new Link("A1", List.of("G1")), new Link("A2", List.of("V"))));
        });

        assertEquals(Map.of("A1", List.of("G1"), "A2", List.of("V")), prosecutor.linkSubmissions(CASE.facts(), order));
        assertTrue(messages.get(1).contains("no submission targets V"));

        // אם גם בפעם השנייה אף טענה לא עונה לשורש, הטענה הראשונה של הצד עונה גם לו
        ProsecutorAgent stubborn = new ProsecutorAgent(m -> null,
                message -> new Links(List.of(new Link("A1", List.of("G1")), new Link("A2", List.of("G2")))));
        assertEquals(Map.of("A1", List.of("V", "G1"), "A2", List.of("G2")), stubborn.linkSubmissions(CASE.facts(), order));
    }
}
