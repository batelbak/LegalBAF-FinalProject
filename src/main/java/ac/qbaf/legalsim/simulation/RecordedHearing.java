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
import com.fasterxml.jackson.annotation.JsonProperty;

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
import java.util.function.Predicate;

/**
 * מצב א' כדיון שאפשר להציג: הטענות האמיתיות מפסק הדין, לסירוגין (A1, G1, A2, G2...), סבב אחרי סבב.
 * <p>
 * כל טענה נכנסת לגרף על ידי הסוכן של הצד שלה, עם קשת אל כל קודקוד שהיא עונה לו. המבנה
 * (structure: מזהה → יעדים) נקבע מראש על ידי הסוכנים (PartyAgent.linkSubmissions) ונשמר; בלי מבנה כל טענה
 * מצביעה ישירות על השורש. מבנה שנשמר עם שני שורשים (V ו-NV) נבנה כמו שנשמר (twoRoots). אחרי כל טענה השופט מחיל את ההערכה השמורה שלו: טענה שהוא סימן ככפילות של טענה קודמת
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
     * alternatives: σ(V), σ(NV) וההכרעה תחת כל אחת מהסמנטיקות שבמאמר. closeCall: הציון קרוב ל-0 יותר מ-CLOSE_CALL.
     */
    public record Verdict(String type, double violationStrength, double noViolationStrength,
                          Map<String, Double> strengths, String predicted, String actual, String semantics,
                          Map<String, Alternative> alternatives, boolean closeCall) {
        /** הציון מ-−1 עד 1 (QbafSemantics.score). נשמר בקובץ, ומחושב מחדש בקריאה. */
        @JsonProperty(access = JsonProperty.Access.READ_ONLY)
        public double score() {
            return QbafSemantics.score(violationStrength, noViolationStrength);
        }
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
     * המבנה כמו שהגרף משתמש בו. מבנה של שורש אחד עובר את כללי הגרף (graphRules), ומבנה שנשמר עם שני שורשים
     * נקרא לפי הכלל של אז (oldRules), כדי שריצה שמורה תיראה בדיוק כמו שהייתה. structure == null: null.
     */
    public static Map<String, List<String>> read(List<Submission> base, Map<String, List<String>> structure) {
        return structure == null ? null : twoRoots(structure) ? oldRules(base, structure) : graphRules(base, structure);
    }

    /** המבנה של ריצה חדשה, מתוך הקישורים שהסוכנים נתנו: שורש אחד (QbafGraph.oneRoot) לפי כללי הגרף. */
    public static Map<String, List<String>> newStructure(List<Submission> base, Map<String, List<String>> links) {
        Map<String, List<String>> oneRoot = new LinkedHashMap<>(links);
        oneRoot.replaceAll((id, targets) -> QbafGraph.oneRoot(targets));
        return graphRules(base, oneRoot);
    }

    /**
     * כללי הגרף. אף אחד מהם לא תלוי בסדר ברשימה או בצד:
     * <ol>
     *   <li>שני טיעונים של צדדים שונים שסותרים זה את זה תוקפים זה את זה, ושני הקישורים נשארים. בפסק הדין כל צד
     *   הגיש את הטענות שלו כמכלול, ולכן אין דרך לדעת מי מהן התגובה.</li>
     *   <li>אין מעגל של תמיכות: טיעון לא מחזק את עצמו. כל התמיכות שעל מעגל כזה מושמטות.</li>
     *   <li>נימוק פועל דרך הטיעון שהוא תומך בו, ולכן לא עונה גם לשורש.</li>
     *   <li>מכל טיעון יש מסלול אל השורש. קבוצה שעונה רק לעצמה מתחברת אליו, דרך כל מי שבה שאינו נימוק.</li>
     * </ol>
     */
    private static Map<String, List<String>> graphRules(List<Submission> base, Map<String, List<String>> structure) {
        Map<String, String> side = new HashMap<>();
        base.forEach(s -> side.put(s.id(), s.side()));
        BiPredicate<String, String> supports = (from, to) -> side.get(from).equals(side.get(to));
        Map<String, List<String>> all = new LinkedHashMap<>();
        for (Submission s : base) {
            all.put(s.id(), structure.getOrDefault(s.id(), List.of()).stream()
                    .filter(to -> QbafGraph.isDecision(to) || (side.containsKey(to) && !to.equals(s.id()))).distinct().toList());
        }
        Map<String, List<String>> reasons = without(all, (from, to) -> !supports.test(from, to));
        Map<String, List<String>> links = without(all, (from, to) -> supports.test(from, to) && reaches(reasons, to, from));
        Map<String, List<String>> oneRoute = without(links, (from, to) -> QbafGraph.isDecision(to)
                && links.get(from).stream().anyMatch(other -> supports.test(from, other)));
        Map<String, List<String>> result = new LinkedHashMap<>();
        oneRoute.forEach((id, targets) -> {
            boolean reason = targets.stream().anyMatch(to -> supports.test(id, to));
            boolean closed = !reaches(oneRoute, id, QbafGraph.VIOLATION)
                    && side.keySet().stream().allMatch(other -> !reaches(oneRoute, id, other) || reaches(oneRoute, other, id));
            result.put(id, closed && !reason ? QbafGraph.oneRoot(plusRoot(targets)) : targets);
        });
        return result;
    }

    private static List<String> plusRoot(List<String> targets) {
        List<String> all = new ArrayList<>(targets);
        all.add(QbafGraph.VIOLATION);
        return all;
    }

    /**
     * הכלל של הריצות עם שני שורשים: הקישורים נבדקים לפי הסדר, וקישור שסוגר מעגל מושמט. כך הטענה הראשונה ברשימה
     * ניצחה, ולכן הכלל לא משמש ריצות חדשות. היעד "C" מהגרסה הראשונה מומר לשורש של הצד.
     */
    private static Map<String, List<String>> oldRules(List<Submission> base, Map<String, List<String>> structure) {
        Set<String> ids = new LinkedHashSet<>();
        base.forEach(s -> ids.add(s.id()));
        Map<String, List<String>> accepted = new LinkedHashMap<>();
        for (Submission s : base) {
            List<String> kept = new ArrayList<>();
            for (String raw : structure.getOrDefault(s.id(), List.of())) {
                String target = LEGACY_CLAIM.equals(raw) ? QbafGraph.decisionOf(s.side()) : raw;
                boolean valid = QbafGraph.isDecision(target)
                        || (ids.contains(target) && !target.equals(s.id()) && !reaches(accepted, target, s.id()));
                if (valid && !kept.contains(target)) {
                    kept.add(target);
                }
            }
            accepted.put(s.id(), kept.isEmpty() ? List.of(QbafGraph.decisionOf(s.side())) : List.copyOf(kept));
        }
        return accepted;
    }

    /**
     * האם המבנה נשמר לפני המעבר לשורש אחד: יש בו יעד NV, או היעד "C" מהגרסה הראשונה, או שאין מבנה בכלל
     * (הריצות הראשונות). בריצה חדשה תמיד יש מבנה, ובו רק V. מבנה ישן שבמקרה לא היה בו NV נקרא עם שורש אחד,
     * וההכרעה זהה: NV בלי קשתות נשאר 0.5.
     */
    public static boolean twoRoots(Map<String, List<String>> structure) {
        return structure == null || structure.values().stream().flatMap(List::stream)
                .anyMatch(target -> QbafGraph.NO_VIOLATION.equals(target) || LEGACY_CLAIM.equals(target));
    }

    private static String root(String side, boolean twoRoots) {
        return twoRoots ? QbafGraph.decisionOf(side) : QbafGraph.VIOLATION;
    }

    private static Map<String, List<String>> without(Map<String, List<String>> links, BiPredicate<String, String> dropped) {
        Map<String, List<String>> kept = new LinkedHashMap<>();
        links.forEach((from, targets) -> kept.put(from, targets.stream().filter(to -> !dropped.test(from, to)).toList()));
        return kept;
    }

    /**
     * הסדר שבו הטענות נכנסות לגרף לפי המבנה: טענה נכנסת אחרי כל הקודקודים שהיא עונה להם. כששתי טענות עונות זו
     * לזו אין סדר כזה, ואז נכנסת טענה שלפחות אחד היעדים שלה כבר בגרף, והקישור החסר נוסף אחר כך. מבין הטענות
     * המוכנות נבחרת הראשונה בסדר הבסיסי, עם העדפה לצד שלא דיבר אחרון — כך הנקודות העיקריות של שני הצדדים
     * באות קודם, לסירוגין, והתגובות אחריהן. structure עבר דרך read. כשכל קישור הוא לטענה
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
            Submission next = next(remaining, lastSide, s -> placed.containsAll(structure.get(s.id())));
            if (next == null) {
                next = next(remaining, lastSide, s -> structure.get(s.id()).stream().anyMatch(placed::contains));
            }
            if (next == null) {
                throw new IllegalStateException("Some arguments never reach the root; pass the structure through read() first");
            }
            remaining.remove(next);
            ordered.add(next);
            placed.add(next.id());
            lastSide = next.side();
        }
        return ordered;
    }

    /** הראשונה המוכנה, עם העדפה לצד שלא דיבר אחרון. */
    private static Submission next(List<Submission> remaining, String lastSide, Predicate<Submission> ready) {
        List<Submission> candidates = remaining.stream().filter(ready).toList();
        return candidates.stream().filter(s -> !s.side().equals(lastSide)).findFirst()
                .orElse(candidates.isEmpty() ? null : candidates.get(0));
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
     * structure == null: ריצה ישנה, כל טענה אל השורש של הצד שלה.
     */
    public static QbafGraph graph(LegalCase legalCase, Map<String, List<String>> raw) {
        List<Submission> base = order(legalCase);
        Map<String, List<String>> structure = read(base, raw);
        QbafGraph graph = (twoRoots(raw) ? LegalCase.emptyTwoRootGraph() : LegalCase.emptyGraph());
        ProsecutorAgent prosecutor = new ProsecutorAgent(m -> null);
        DefenseAgent defense = new DefenseAgent(m -> null);
        for (Submission s : order(legalCase, structure)) {
            PartyAgent agent = s.side().equals(prosecutor.side()) ? prosecutor : defense;
            agent.present(graph, s.id(), s.text(), targets(graph, structure, s, Map.of()));
            for (Submission earlier : waitingFor(s, structure, base, graph, Map.of())) {
                (earlier.side().equals(prosecutor.side()) ? prosecutor : defense).reuse(graph, earlier.id(), List.of(s.id()));
            }
        }
        return graph;
    }

    /** בונה את הדיון: גרף, אירועים ומיזוגים, לפי ההערכה השמורה (θ = 1). */
    public static Built build(LegalCase legalCase, List<ScoredArgument> assessment,
                              Map<String, List<String>> raw) {
        List<Submission> base = order(legalCase);
        Map<String, List<String>> structure = read(base, raw);
        ProsecutorAgent prosecutor = new ProsecutorAgent(m -> null);
        DefenseAgent defense = new DefenseAgent(m -> null);
        JudgeAgent judge = offlineJudge();
        Map<String, ScoredArgument> byId = new HashMap<>();
        assessment.forEach(s -> byId.put(s.argument().id(), s));

        QbafGraph graph = (twoRoots(raw) ? LegalCase.emptyTwoRootGraph() : LegalCase.emptyGraph());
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
            // טענות שנכנסו קודם ועונות לטענה הזאת: עכשיו אפשר להוסיף את הקישור שלהן
            for (Submission earlier : waitingFor(s, structure, base, graph, pruned)) {
                PartyAgent speaker = earlier.side().equals(prosecutor.side()) ? prosecutor : defense;
                String from = resolve(earlier.id(), pruned);
                List<Edge> added = speaker.reuse(graph, from, List.of(resolve(s.id(), pruned)));
                if (!added.isEmpty()) {
                    Ruling ruling = judge.decide(graph.scoredSubgraph());
                    events.add(new Linked("link", round, speaker.role(), speaker.side(), from, added,
                            ruling.strengths(), ruling.violationStrength(), ruling.noViolationStrength(),
                            ruling.leading()));
                }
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
        structure = newStructure(base, structure);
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
     * היעדים מהמבנה שכבר נמצאים בגרף (יעד שמוזג מוחלף במקור שלו); בלי אף יעד תקין: השורש (בגרף ישן, זה
     * של הצד שלה).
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
            targets.add(root(s.side(), graph.contains(QbafGraph.NO_VIOLATION)));
        }
        return List.copyOf(targets);
    }

    /** הטענות שכבר בגרף ועונות ל-s, שנכנסה רק עכשיו. */
    private static List<Submission> waitingFor(Submission s, Map<String, List<String>> structure, List<Submission> base,
                                               QbafGraph graph, Map<String, String> pruned) {
        return structure == null ? List.of() : base.stream()
                .filter(earlier -> graph.contains(resolve(earlier.id(), pruned)))
                .filter(earlier -> structure.get(earlier.id()).contains(s.id())).toList();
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
