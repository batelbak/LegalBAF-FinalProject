package ac.qbaf.legalsim;

import ac.qbaf.legalsim.agents.DefenseAgent;
import ac.qbaf.legalsim.agents.JudgeAgent;
import ac.qbaf.legalsim.agents.JudgeAgent.ScoredArgument;
import ac.qbaf.legalsim.agents.LegalPoints;
import ac.qbaf.legalsim.agents.PartyAgent;
import ac.qbaf.legalsim.agents.PartyAgent.Submission;
import ac.qbaf.legalsim.agents.ProsecutorAgent;
import ac.qbaf.legalsim.data.CaseLoader;
import ac.qbaf.legalsim.data.JudgmentSource;
import ac.qbaf.legalsim.data.LegalCase;
import ac.qbaf.legalsim.llm.Llm;
import ac.qbaf.legalsim.qbaf.QbafGraph;
import ac.qbaf.legalsim.qbaf.QbafSemantics.Ruling;
import ac.qbaf.legalsim.report.GraphReport;
import ac.qbaf.legalsim.simulation.RecordedHearing;
import ac.qbaf.legalsim.simulation.SimulationStore;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * מצב א': הטענות האמיתיות מפסק הדין, בלי סימולציה, כגרף QBAF.
 * <ol>
 *   <li>נקודות: המשפטים של כל צד מקובצים לנקודות משפטיות, קודקוד אחד לנקודה (נשמר ב-points).</li>
 *   <li>מבנה: כל סוכן קובע לכל טענה של הצד שלו על מה היא עונה — השורש V ו/או טענות אחרות (נשמר ב-structures).</li>
 *   <li>הסוכנים מכניסים את הטענות לגרף לסירוגין, עם קשתות התקפה ותמיכה לפי המבנה.</li>
 *   <li>השופט קובע ציון בסיס לכל טענה ומסמן כפילויות (נשמר ב-assessments). כפילויות ממוזגות,
 *   וההכרעה מחושבת בסמנטיקה שנבחרה (ברירת מחדל DF-QuAD).</li>
 * </ol>
 * הכול נשמר בתיקיית התוצאות של המודל (Llm.resultsDir) כדי לא להריץ שוב.
 * mvn compile exec:java -Dexec.mainClass=ac.qbaf.legalsim.RealGraphRun -Dexec.args=001-164453
 * --data=data/final-test: תיקים מתיקייה אחרת, שיש בה cases/&lt;id&gt;.json באותו מבנה. ברירת המחדל data.
 * --no-points: בלי קיבוץ, הטענות כפי שהן בתיק. לציון המודל, שבו אנשים דירגו את הטענות האלה.
 * --points-only: רק הקיבוץ לנקודות, כדי לבדוק אותו ביד (tools/check_points.py) לפני ריצה מלאה.
 */
public final class RealGraphRun {
    /** כמה ערבובים של הטענות מקשרים, לפני שלוקחים את הקישורים שהרוב מסכים עליהם. */
    private static final int LINK_VOTES = Integer.parseInt(System.getenv().getOrDefault("LEGALSIM_LINK_VOTES", "3"));

    public static void main(String[] args) throws IOException {
        boolean pointsOnly = List.of(args).contains("--points-only");
        boolean noPoints = List.of(args).contains("--no-points");
        if (pointsOnly && noPoints) {
            throw new IllegalArgumentException("--points-only and --no-points cannot be used together");
        }
        List<String> ids = java.util.Arrays.stream(args).filter(a -> !a.isBlank() && !a.startsWith("--")).toList();
        if (ids.isEmpty()) {
            ids = CaseLoader.SAMPLE_IDS;
        }
        String data = List.of(args).stream().filter(a -> a.startsWith("--data=")).findFirst()
                .map(a -> a.substring("--data=".length())).orElse("data");
        CaseLoader loader = new CaseLoader(Path.of(data), new JudgmentSource()::fetchText, null);
        ProsecutorAgent prosecutor = new ProsecutorAgent();
        DefenseAgent defense = new DefenseAgent();
        JudgeAgent judge = new JudgeAgent();
        LegalPoints points = new LegalPoints();
        Path results = Llm.resultsDir(Path.of("data"));
        SimulationStore store = new SimulationStore(results);
        System.out.println("Model: " + Llm.model() + "  results: " + results.toAbsolutePath());

        int exit = LongRun.run(pointsOnly ? "points" : "judge", ids, results, id -> {
            LegalCase original = loader.load(id);
            LegalCase legalCase = noPoints ? store.withPoints(original) : store.group(original, points);
            System.out.printf("%s  %d submissions, %d nodes%n", id, count(original), count(legalCase));
            if (!pointsOnly) {
                run(legalCase, prosecutor, defense, judge, store, results);
            }
        });
        if (exit != 0) {
            System.exit(exit);
        }
    }

    private static int count(LegalCase c) {
        return c.applicantSubmissions().size() + c.governmentSubmissions().size();
    }

    private static void run(LegalCase legalCase, ProsecutorAgent prosecutor, DefenseAgent defense,
                            JudgeAgent judge, SimulationStore store, Path results) throws IOException {
        String id = legalCase.id();

        Map<String, List<String>> structure = store.structure(id);
        if (structure == null) {
            List<Submission> order = RecordedHearing.order(legalCase);
            List<Map<String, List<String>>> votes = store.linkVotes(id);
            if (votes == null) {
                System.out.println(id + "  linking the submissions into a graph...");
                votes = new java.util.ArrayList<>();
                for (int shuffle = 0; shuffle < LINK_VOTES; shuffle++) {
                    Map<String, List<String>> vote = new LinkedHashMap<>();
                    vote.putAll(prosecutor.linkSubmissions(legalCase.facts(), order, shuffle));
                    vote.putAll(defense.linkSubmissions(legalCase.facts(), order, shuffle));
                    votes.add(vote);
                }
                store.saveLinkVotes(id, votes);
            }
            structure = RecordedHearing.newStructure(order, PartyAgent.majority(order, votes));
            store.saveStructure(id, structure);
        }
        QbafGraph graph = RecordedHearing.graph(legalCase, structure);

        List<ScoredArgument> scored = store.recordedAssessment(id);
        if (scored == null) {
            if (RecordedHearing.twoRoots(structure)) {
                // השופט קורא עכשיו גרף עם שורש אחד. ניקוד של מבנה ישן היה מערבב שתי שיטות באותה ריצה
                throw new IllegalStateException(id + ": structures/ was saved with two roots (V and NV). To score "
                        + "these links with one root, copy link-votes/ into the new run instead of structures/");
            }
            System.out.println(id + "  the judge is scoring " + graph.partyArguments().size() + " arguments...");
            Llm.takeThoughts();
            scored = judge.assess(legalCase.facts(), JudgeAgent.argumentsIn(graph), graph);
            store.saveThoughts(id, Llm.takeThoughts());
            store.saveAssessment(id, scored);
        }
        // מחילים את ההערכה: כפילויות ממוזגות, ולכל שאר הטענות נקבע ציון בסיס
        RecordedHearing.Built built = RecordedHearing.build(legalCase, scored, structure);
        QbafGraph weighed = built.graph();
        Ruling ruling = judge.decide(weighed);

        Path html = GraphReport.write(results.resolve("graphs"),
                GraphReport.build(legalCase, scored, weighed, ruling));
        long between = weighed.edges().stream().filter(e -> !QbafGraph.isDecision(e.to())).count();
        System.out.printf("%s  predicted=%s%s  actual=%s  score=%+.3f  (%d arguments, %d edges between arguments, %d merged as duplicates)%n  %s%n",
                id, ruling.leading(), ruling.closeCall() ? " (too close to call)" : "", legalCase.outcome(), ruling.score(),
                weighed.partyArguments().size(), between, built.pruned().size(), html.toAbsolutePath());
        Map<String, Map<Integer, Integer>> layers = new java.util.TreeMap<>();
        weighed.partyArguments().forEach(a -> layers.computeIfAbsent(a.side(), s -> new java.util.TreeMap<>())
                .merge(weighed.depth(a.id()), 1, Integer::sum));
        System.out.println("  arguments per layer (1 = answers the claim directly): " + layers);
    }

    private RealGraphRun() {
    }
}
