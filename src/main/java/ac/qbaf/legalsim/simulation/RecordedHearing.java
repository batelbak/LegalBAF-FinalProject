package ac.qbaf.legalsim.simulation;

import ac.qbaf.legalsim.agents.DefenseAgent;
import ac.qbaf.legalsim.agents.JudgeAgent;
import ac.qbaf.legalsim.agents.JudgeAgent.ScoredArgument;
import ac.qbaf.legalsim.agents.Language;
import ac.qbaf.legalsim.agents.PartyAgent;
import ac.qbaf.legalsim.agents.PartyAgent.Submission;
import ac.qbaf.legalsim.agents.ProsecutorAgent;
import ac.qbaf.legalsim.data.LegalCase;
import ac.qbaf.legalsim.qbaf.QbafGraph;
import ac.qbaf.legalsim.qbaf.QbafGraph.Edge;
import ac.qbaf.legalsim.qbaf.QbafSemantics;
import ac.qbaf.legalsim.qbaf.QbafSemantics.Alternative;
import ac.qbaf.legalsim.qbaf.QbafSemantics.Ruling;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiPredicate;

/**
 * מצב א' כדיון שאפשר להציג: הטענות האמיתיות מפסק הדין, לסירוגין (A1, G1, A2, G2...), סבב אחרי סבב.
 * <p>
 * כל טענה נכנסת לגרף על ידי הסוכן של הצד שלה, עם קשת אל כל קודקוד שהיא עונה לו. המבנה
 * (structure: מזהה → יעדים) נקבע מראש על ידי הסוכנים (PartyAgent.linkSubmissions) ונשמר; בלי מבנה כל טענה
 * מצביעה ישירות על ההחלטה שהצד שלה מבקש (V למבקש, NV לממשלה). אחרי כל טענה השופט מחיל את ההערכה השמורה שלו: טענה שהוא סימן ככפילות של טענה קודמת
 * ממוזגת אליה, ולכל טענה אחרת נקבע ציון הבסיס. ההכרעה מחושבת מחדש על הגרף אחרי כל צעד.
 * <p>
 * האירועים כאן משותפים גם לסימולציה (TrialSimulation), כך שהפרונטאנד מנגן את שניהם באותה דרך.
 */
public final class RecordedHearing {
    /** היעד "הטענה המרכזית" במבנים שנשמרו בגרסה הקודמת, לפני שני קודקודי ההחלטה. */
    static final String LEGACY_CLAIM = "C";

    /** סוכן של צד הכניס טיעון חדש לגרף, עם הקשתות שלו ובלי ציון. */
    public record Presented(String type, int round, String agent, String side, String argumentId, String text,
                            List<Edge> edges) {
    }

    /**
     * סוכן כיוון טיעון קיים שלו אל יעדים נוספים (שימוש חוזר). הטיעון כבר נשקל, ולכן ההכרעה מתעדכנת מיד.
     */
    public record Linked(String type, int round, String agent, String side, String argumentId, List<Edge> edges,
                         Map<String, Double> strengths, double violationStrength, double noViolationStrength,
                         String leading) {
    }

    /**
     * השופט קבע שהטיעון חוזר בדיוק על duplicateOf, והוא מוזג אליו. edges: הקשתות שעברו אל המקור.
     */
    public record Pruned(String type, int round, String argumentId, String duplicateOf, String rationale,
                         List<Edge> edges, Map<String, Double> strengths, double violationStrength,
                         double noViolationStrength, String leading) {
    }

    /**
     * השופט קבע את ציון הבסיס של הטיעון. strength: הציון שהשופט נתן; baseScore: τ אחרי θ.
     * strengths, violationStrength (σ(V)), noViolationStrength (σ(NV)) ו-leading הם ההכרעה על הטיעונים שנשקלו
     * עד עכשיו.
     */
    public record Weighed(String type, int round, String argumentId, String category, double strength,
                          double baseScore, String rationale, Map<String, Double> strengths,
                          double violationStrength, double noViolationStrength, String leading) {
    }

    /**
     * סוף הדיון: ההכרעה מול פסק הדין האמיתי. semantics: הסמנטיקה שלפיה הוכרע.
     * alternatives: σ(V), σ(NV) וההכרעה תחת כל אחת מהסמנטיקות שבמאמר. closeCall: הפער קטן מ-CLOSE_CALL.
     */
    public record Verdict(String type, double violationStrength, double noViolationStrength,
                          Map<String, Double> strengths, String predicted, String actual, String semantics,
                          Map<String, Alternative> alternatives, boolean closeCall) {
    }

    /** תוצאת הבנייה: הגרף הסופי (עם ציונים), האירועים, והטענות שמוזגו (כפיל → מקור). */
    public record Built(QbafGraph graph, List<Object> events, Map<String, String> pruned) {
    }

    /** הטענות האמיתיות בסדר שבו הן נכנסות לגרף: לסירוגין, המבקש קודם. */
    public static List<Submission> order(LegalCase legalCase) {
        ProsecutorAgent prosecutor = new ProsecutorAgent(m -> null);
        DefenseAgent defense = new DefenseAgent(m -> null);
        List<String> applicant = legalCase.applicantSubmissions();
        List<String> government = legalCase.governmentSubmissions();
        List<Submission> order = new ArrayList<>();
        for (int i = 0; i < Math.max(applicant.size(), government.size()); i++) {
            if (i < applicant.size()) {
                order.add(new Submission(prosecutor.argumentId(i), prosecutor.side(), applicant.get(i)));
            }
            if (i < government.size()) {
                order.add(new Submission(defense.argumentId(i), defense.side(), government.get(i)));
            }
        }
        return order;
    }

    /**
     * המבנה בלי מעגלים. בפסק הדין כל צד הגיש את הטענות שלו כמכלול, ולכן שתי טענות יכולות לענות זו לזו. אין
     * דרך לדעת מי מהן התגובה, והסדר ברשימה מקרי: כשהוא הכריע, הממשלה איבדה 30 קישורים והמבקש 8 ב-12 תיקים.
     * לכן <b>שני</b> הקישורים מושמטים, ואחריהם כל קישור שנשאר על מעגל ארוך יותר. התוצאה לא תלויה בסדר או בצד,
     * ומבנה שאין בו מעגל לא משתנה. טענה שלא נשארה לה אף קשת עוברת להחלטה שהצד שלה מבקש.
     * מבנה ישן (מהגרסה עם טענה מרכזית אחת) שבו היעד הוא "C" מומר להחלטה שהצד של הטענה מבקש.
     * structure == null: null.
     */
    public static Map<String, List<String>> acyclic(List<Submission> base, Map<String, List<String>> structure) {
        if (structure == null) {
            return null;
        }
        Set<String> ids = new LinkedHashSet<>();
        base.forEach(s -> ids.add(s.id()));
        Map<String, List<String>> links = new LinkedHashMap<>();
        for (Submission s : base) {
            links.put(s.id(), structure.getOrDefault(s.id(), List.of()).stream()
                    .map(raw -> LEGACY_CLAIM.equals(raw) ? QbafGraph.decisionOf(s.side()) : raw)
                    .filter(target -> QbafGraph.isDecision(target) || (ids.contains(target) && !target.equals(s.id())))
                    .distinct().toList());
        }
        Map<String, List<String>> oneWay = without(links, (from, to) -> links.getOrDefault(to, List.of()).contains(from));
        Map<String, List<String>> accepted = without(oneWay, (from, to) -> reaches(oneWay, to, from));
        for (Submission s : base) {
            accepted.computeIfPresent(s.id(), (id, kept) -> kept.isEmpty() ? List.of(QbafGraph.decisionOf(s.side())) : kept);
        }
        return accepted;
    }

    private static Map<String, List<String>> without(Map<String, List<String>> links, BiPredicate<String, String> dropped) {
        Map<String, List<String>> kept = new LinkedHashMap<>();
        links.forEach((from, targets) -> kept.put(from, targets.stream().filter(to -> !dropped.test(from, to)).toList()));
        return kept;
    }

    /**
     * הסדר שבו הטענות נכנסות לגרף לפי המבנה: טענה נכנסת רק אחרי כל הקודקודים שהיא עונה להם. מבין הטענות
     * המוכנות נבחרת הראשונה בסדר הבסיסי, עם העדפה לצד שלא דיבר אחרון — כך הנקודות העיקריות של שני הצדדים
     * באות קודם, לסירוגין, והתגובות אחריהן. structure הוא מבנה חסר מעגלים (acyclic). כשכל קישור הוא לטענה
     * קודמת, הסדר זהה לסדר הבסיסי.
     */
    public static List<Submission> order(LegalCase legalCase, Map<String, List<String>> structure) {
        List<Submission> base = order(legalCase);
        if (structure == null) {
            return base;
        }
        List<Submission> remaining = new ArrayList<>(base);
        List<Submission> ordered = new ArrayList<>();
        Set<String> placed = new HashSet<>(QbafGraph.DECISIONS);
        String lastSide = null;
        while (!remaining.isEmpty()) {
            Submission next = null;
            for (Submission s : remaining) {
                if (placed.containsAll(structure.getOrDefault(s.id(), List.of(QbafGraph.decisionOf(s.side()))))) {
                    if (next == null) {
                        next = s;
                    }
                    if (!s.side().equals(lastSide)) {
                        next = s;
                        break;
                    }
                }
            }
            if (next == null) {
                throw new IllegalStateException("The structure has a cycle; pass it through acyclic() first");
            }
            remaining.remove(next);
            ordered.add(next);
            placed.add(next.id());
            lastSide = next.side();
        }
        return ordered;
    }

    private static boolean reaches(Map<String, List<String>> edges, String from, String to) {
        Deque<String> stack = new ArrayDeque<>(List.of(from));
        Set<String> seen = new HashSet<>();
        while (!stack.isEmpty()) {
            String current = stack.pop();
            if (current.equals(to)) {
                return true;
            }
            if (seen.add(current)) {
                stack.addAll(edges.getOrDefault(current, List.of()));
            }
        }
        return false;
    }

    /**
     * הגרף של כל הטענות האמיתיות לפי המבנה, בלי ציונים ובלי מיזוגים — כפי שהשופט מקבל אותו להערכה.
     * structure == null: כל טענה אל ההחלטה שהצד שלה מבקש.
     */
    public static QbafGraph graph(LegalCase legalCase, Map<String, List<String>> raw) {
        Map<String, List<String>> structure = acyclic(order(legalCase), raw);
        QbafGraph graph = LegalCase.emptyGraph();
        ProsecutorAgent prosecutor = new ProsecutorAgent(m -> null);
        DefenseAgent defense = new DefenseAgent(m -> null);
        for (Submission s : order(legalCase, structure)) {
            PartyAgent agent = s.side().equals(prosecutor.side()) ? prosecutor : defense;
            agent.present(graph, s.id(), s.text(), targets(graph, structure, s, Map.of()));
        }
        return graph;
    }

    /** בונה את הדיון: גרף, אירועים ומיזוגים, לפי ההערכה השמורה (θ = 1). */
    public static Built build(LegalCase legalCase, List<ScoredArgument> assessment,
                              Map<String, List<String>> raw) {
        Map<String, List<String>> structure = acyclic(order(legalCase), raw);
        ProsecutorAgent prosecutor = new ProsecutorAgent(m -> null);
        DefenseAgent defense = new DefenseAgent(m -> null);
        JudgeAgent judge = offlineJudge();
        Map<String, ScoredArgument> byId = new HashMap<>();
        assessment.forEach(s -> byId.put(s.argument().id(), s));

        QbafGraph graph = LegalCase.emptyGraph();
        List<Object> events = new ArrayList<>();
        Map<String, String> pruned = new LinkedHashMap<>();
        int round = 0;
        for (Submission s : order(legalCase, structure)) {
            PartyAgent agent = s.side().equals(prosecutor.side()) ? prosecutor : defense;
            if (agent == prosecutor || round == 0) {
                round++;
            }
            List<Edge> edges = agent.present(graph, s.id(), s.text(), targets(graph, structure, s, pruned));
            events.add(new Presented("present", round, agent.role(), agent.side(), s.id(), s.text(), edges));

            ScoredArgument scored = byId.get(s.id());
            if (scored == null) {
                throw new IllegalStateException("No assessment for " + s.id());
            }
            String original = resolve(scored.duplicateOf(), pruned);
            Optional<List<Edge>> moved = original == null ? Optional.empty() : graph.merge(s.id(), original);
            if (moved.isPresent()) {
                pruned.put(s.id(), original);
                Ruling ruling = judge.decide(graph.scoredSubgraph());
                events.add(new Pruned("prune", round, s.id(), original, scored.rationale(), moved.get(),
                        ruling.strengths(), ruling.violationStrength(), ruling.noViolationStrength(),
                        ruling.leading()));
            } else {
                judge.score(graph, scored, Map.of());
                Ruling ruling = judge.decide(graph.scoredSubgraph());
                events.add(new Weighed("weigh", round, s.id(), scored.category().id(), scored.strength(),
                        graph.argument(s.id()).baseScore(), scored.rationale(), ruling.strengths(),
                        ruling.violationStrength(), ruling.noViolationStrength(), ruling.leading()));
            }
        }
        if (!graph.partyArguments().isEmpty()) {
            events.add(verdict(judge, graph, legalCase));
        }
        return new Built(graph, events, pruned);
    }

    /**
     * כל התהליך על טענות של תיק, בלי שמירה: הסוכנים מקשרים את הטענות (מי עונה למי), השופט קובע ציון בסיס
     * לכל טענה, והדיון נבנה. משמש לטיעונים שהמשתמש מכניס באתר — אותו תהליך כמו לטענות מפסק הדין.
     */
    public static Built fromSubmissions(LegalCase legalCase, ProsecutorAgent prosecutor, DefenseAgent defense,
                                        JudgeAgent judge, Language language) {
        List<Submission> base = order(legalCase);
        Map<String, List<String>> structure = new LinkedHashMap<>();
        structure.putAll(prosecutor.linkSubmissions(legalCase.facts(), base));
        structure.putAll(defense.linkSubmissions(legalCase.facts(), base));
        structure = acyclic(base, structure);
        QbafGraph graph = graph(legalCase, structure);
        List<ScoredArgument> assessment = judge.assess(legalCase.facts(), JudgeAgent.argumentsIn(graph), graph,
                language.forJudge());
        return build(legalCase, assessment, structure);
    }

    public static List<Object> replay(LegalCase legalCase, List<ScoredArgument> assessment,
                                      Map<String, List<String>> structure) {
        return build(legalCase, assessment, structure).events();
    }

    public static List<Object> replay(LegalCase legalCase, List<ScoredArgument> assessment) {
        return replay(legalCase, assessment, null);
    }

    /** הגרף של הטענות האמיתיות עם ציוני הבסיס ואחרי המיזוגים. */
    public static QbafGraph weighedGraph(LegalCase legalCase, List<ScoredArgument> assessment,
                                         Map<String, List<String>> structure) {
        return build(legalCase, assessment, structure).graph();
    }

    static Verdict verdict(JudgeAgent judge, QbafGraph graph, LegalCase legalCase) {
        Ruling ruling = judge.decide(graph);
        return new Verdict("verdict", ruling.violationStrength(), ruling.noViolationStrength(), ruling.strengths(),
                ruling.leading(), legalCase.outcome(), judge.semanticsName(), QbafSemantics.alternatives(graph),
                ruling.closeCall());
    }

    /**
     * היעדים מהמבנה שכבר נמצאים בגרף (יעד שמוזג מוחלף במקור שלו); בלי אף יעד תקין: ההחלטה שהצד של הטענה
     * מבקש.
     */
    private static List<String> targets(QbafGraph graph, Map<String, List<String>> structure, Submission s,
                                        Map<String, String> pruned) {
        Set<String> targets = new LinkedHashSet<>();
        List<String> wanted = structure == null ? null : structure.get(s.id());
        if (wanted != null) {
            for (String target : wanted) {
                String resolved = resolve(target, pruned);
                if (graph.contains(resolved)) {
                    targets.add(resolved);
                }
            }
        }
        if (targets.isEmpty()) {
            targets.add(QbafGraph.decisionOf(s.side()));
        }
        return List.copyOf(targets);
    }

    /** עוקב אחרי שרשרת המיזוגים: אם id מוזג אל X ו-X אל Y, מחזיר Y. */
    static String resolve(String id, Map<String, String> pruned) {
        String current = id;
        while (current != null && pruned.containsKey(current)) {
            current = pruned.get(current);
        }
        return current;
    }

    private static JudgeAgent offlineJudge() {
        return new JudgeAgent(message -> {
            throw new IllegalStateException("The replay uses the judge's saved assessment");
        });
    }

    private RecordedHearing() {
    }
}
