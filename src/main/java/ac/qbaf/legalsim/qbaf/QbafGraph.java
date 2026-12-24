package ac.qbaf.legalsim.qbaf;

import com.fasterxml.jackson.annotation.JsonValue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Quantitative Bipolar Argumentation Framework (QBAF) לפי Baroni, Rago &amp; Toni (IJAR 2019), הגדרה 1:
 * רביעייה ⟨X, R⁻, R⁺, τ⟩ — קבוצת טיעונים X, יחס התקפה R⁻, יחס תמיכה R⁺ ופונקציית ציון בסיס τ: X → [0,1].
 * (docs/Baroni-Rago-Toni-2019-QBAF-Gradual-Argumentation-IJAR.pdf)
 * <p>
 * כמו ב-QuAD (Baroni et al. 2015, הגדרה 2.1) היחס הוא לא רק עץ:
 * טיעון אחד יכול לתקוף או לתמוך בכמה קודקודים (באיור 3 שם P1 תומך גם ב-A1 וגם ב-A2, ו-C1 תוקף גם את A2
 * וגם את P1), וקודקוד יכול לקבל כמה תוקפים ותומכים.
 * <p>
 * בשורש יש <b>טענה אחת</b>, V — "יש הפרה של סעיף 10". היא מתחילה בציון בסיס ניטרלי 0.5, ורק הטיעונים מזיזים
 * אותה: טיעון של המבקש תומך בה וטיעון של הממשלה תוקף אותה. מעל 0.5 ההכרעה היא הפרה, ומתחת אין הפרה (QbafSemantics).
 * ריצות שנשמרו לפני כן בנויות עם שני שורשים, V ו-NV ("אין הפרה"), ונקראות כמו שנשמרו.
 * <p>
 * אינווריאנטים שהמחלקה אוכפת:
 * <ul>
 *   <li>אין מעגל של תמיכות: טיעון לא יכול לחזק את עצמו. מעגל שיש בו התקפה מותר, כי שני טיעונים שסותרים זה את
 *   זה תוקפים זה את זה (rebuttal הדדי). את העוצמות שם מחשבת GradualSemantics.</li>
 *   <li>נימוק פועל דרך הטיעון שהוא תומך בו: טיעון שתומך בטיעון של הצד שלו לא עונה גם לשורש, אחרת היה נספר פעמיים.</li>
 *   <li>מכל טיעון יש מסלול אל השורש.</li>
 *   <li>בין שני קודקודים יש לכל היותר קשת אחת (טיעון לא יכול גם לתקוף וגם לתמוך באותו יעד).</li>
 *   <li>לשורש אין קשתות יוצאות, וציון הבסיס שלו קבוע וניטרלי.</li>
 * </ul>
 * חלוקת התפקידים: הסוכנים מוסיפים טיעונים וקשתות בלי ציון. רק השופט קובע את ציון הבסיס τ של כל טיעון
 * ואת הקטגוריה שלו (score). לקשתות אין משקל: ההשפעה של טיעון על היעדים שלו נקבעת על ידי העוצמה הסופית
 * שלו σ, שהסמנטיקה מחשבת.
 */
public class QbafGraph {
    /** השורש: הטענה "יש הפרה". המבקש (applicant) תומך בה והממשלה (government) תוקפת אותה. */
    public static final String VIOLATION = "V";
    /** השורש השני, "אין הפרה", בריצות שנשמרו לפני המעבר לשורש אחד. לא נוצר בגרף חדש. */
    public static final String NO_VIOLATION = "NV";
    /** המזהים שיכולים להיות שורש, לפי הסדר. בגרף חדש יש רק V. */
    public static final List<String> DECISIONS = List.of(VIOLATION, NO_VIOLATION);
    /**
     * τ של קודקוד החלטה. 0.5 הוא "הערך הנכון כשאין עמדה מוקדמת בעד או נגד" (QuAD, סעיף 4.3),
     * כך שרק הטיעונים מזיזים את ההחלטות.
     */
    public static final double NEUTRAL = 0.5;

    public static boolean isDecision(String id) {
        return VIOLATION.equals(id) || NO_VIOLATION.equals(id);
    }

    /** הצד שמבקש את ההחלטה: applicant ל-V, government ל-NV. */
    public static String sideOf(String decisionId) {
        if (VIOLATION.equals(decisionId)) {
            return "applicant";
        }
        if (NO_VIOLATION.equals(decisionId)) {
            return "government";
        }
        throw new IllegalArgumentException("Not a decision: " + decisionId);
    }

    /** בגרף ישן עם שני שורשים: ההחלטה שהצד מבקש, V למבקש ו-NV לממשלה. */
    public static String decisionOf(String side) {
        return "applicant".equals(side) ? VIOLATION : NO_VIOLATION;
    }

    /**
     * יעדים בגרף עם שורש אחד: V או NV נחשבים שניהם לשורש V, פעם אחת ובהתחלה. "אין הפרה" היא השלילה של "יש הפרה",
     * ולכן מי שעונה לאחת מהן עונה לאותה שאלה. היחס נקבע לפי הצד. יעדים שהם טיעונים לא משתנים.
     */
    public static List<String> oneRoot(Collection<String> targets) {
        List<String> all = new ArrayList<>();
        if (targets.stream().anyMatch(QbafGraph::isDecision)) {
            all.add(VIOLATION);
        }
        targets.stream().filter(target -> !isDecision(target)).forEach(all::add);
        return List.copyOf(all);
    }

    public enum Relation {
        ATTACK("attack"), SUPPORT("support");

        private final String id;

        Relation(String id) {
            this.id = id;
        }

        @JsonValue
        public String id() {
            return id;
        }
    }

    /**
     * קודקוד בגרף. side: applicant / government, או null לקודקוד החלטה.
     * baseScore (τ) ו-category הם null עד שהשופט מעריך את הטיעון.
     */
    public record Argument(String id, String text, String side, ArgumentCategory category, Double baseScore) {
        public boolean isDecision() {
            return QbafGraph.isDecision(id);
        }
    }

    /** קשת מכוונת מטיעון אל יעד: (from, to) ∈ R⁻ או R⁺. */
    public record Edge(String from, String to, Relation relation) {
    }

    private Map<String, Argument> arguments = new LinkedHashMap<>();
    private List<Edge> edges = new ArrayList<>();

    /** גרף שיש בו רק את השורש: הטענה שיש הפרה. */
    public QbafGraph(String claimText) {
        arguments.put(VIOLATION, new Argument(VIOLATION, claimText, null, null, NEUTRAL));
    }

    /** גרף ישן עם שני שורשים, לקריאת ריצות שמורות. */
    public QbafGraph(String violationText, String noViolationText) {
        arguments.put(VIOLATION, new Argument(VIOLATION, violationText, null, null, NEUTRAL));
        arguments.put(NO_VIOLATION, new Argument(NO_VIOLATION, noViolationText, null, null, NEUTRAL));
    }

    /**
     * טיעון חדש עם קשת אל כל אחד מהיעדים (לפחות אחד). כל יעד חייב להיות כבר בגרף.
     * targets: יעד → היחס אליו, לפי סדר.
     */
    public void addArgument(String id, String text, String side, Map<String, Relation> targets) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("id must not be blank");
        }
        if (arguments.containsKey(id)) {
            throw new IllegalArgumentException("Node already exists: " + id);
        }
        if (targets == null || targets.isEmpty()) {
            throw new IllegalArgumentException("Argument " + id + " must respond to at least one node");
        }
        for (Map.Entry<String, Relation> target : targets.entrySet()) {
            if (!arguments.containsKey(target.getKey())) {
                throw new IllegalArgumentException("Unknown target for " + id + ": " + target.getKey());
            }
            if (target.getValue() == null) {
                throw new IllegalArgumentException("relation must not be null");
            }
        }
        arguments.put(id, new Argument(id, text, side, null, null));
        targets.forEach((target, relation) -> edges.add(new Edge(id, target, relation)));
    }

    /** טיעון חדש עם יעד אחד. */
    public void addArgument(String id, String text, String side, String target, Relation relation) {
        if (relation == null) {
            throw new IllegalArgumentException("relation must not be null");
        }
        Map<String, Relation> targets = new LinkedHashMap<>();
        targets.put(target, relation);
        addArgument(id, text, side, targets);
    }

    /**
     * האם אפשר להוסיף קשת מטיעון קיים אל קודקוד קיים: לא מקודקוד החלטה, לא אל עצמו,
     * לא כפולה, לא כזאת שסוגרת מעגל של תמיכות, ולא כזאת שמביאה נימוק אל השורש בשתי דרכים.
     */
    public boolean canAddEdge(String from, String to) {
        if (!arguments.containsKey(from) || !arguments.containsKey(to) || isDecision(from) || from.equals(to)) {
            return false;
        }
        for (Edge edge : edges) {
            if (edge.from().equals(from) && edge.to().equals(to)) {
                return false;
            }
        }
        if (decisions().size() == 1 && (isDecision(to) ? !ownTargets(from).isEmpty()
                : sameSide(from, to) && edgesFrom(from).stream().anyMatch(edge -> isDecision(edge.to())))) {
            return false;
        }
        return !sameSide(from, to) || !reaches(to, from, true);
    }

    private boolean sameSide(String a, String b) {
        String side = arguments.get(a).side();
        return side != null && side.equals(arguments.get(b).side());
    }

    /** הטיעונים של אותו צד שהטיעון תומך בהם. */
    private List<String> ownTargets(String id) {
        return edgesFrom(id).stream().map(Edge::to).filter(to -> sameSide(id, to)).toList();
    }

    /** קשת נוספת מטיעון קיים (שימוש חוזר באותו טיעון מול קודקוד נוסף). */
    public void addEdge(String from, String to, Relation relation) {
        if (relation == null) {
            throw new IllegalArgumentException("relation must not be null");
        }
        if (!canAddEdge(from, to)) {
            throw new IllegalArgumentException("Cannot add an edge from " + from + " to " + to
                    + " (unknown node, duplicate edge, a circle of support, or a reason that would reach the root twice)");
        }
        edges.add(new Edge(from, to, relation));
    }

    /** האם יש מסלול מכוון from →* to (כולל from == to). */
    public boolean reaches(String from, String to) {
        return reaches(from, to, false);
    }

    /** supportOnly: רק דרך תמיכות בין טיעונים של אותו צד. */
    private boolean reaches(String from, String to, boolean supportOnly) {
        Deque<String> stack = new ArrayDeque<>(List.of(from));
        Set<String> seen = new HashSet<>();
        while (!stack.isEmpty()) {
            String current = stack.pop();
            if (current.equals(to)) {
                return true;
            }
            if (seen.add(current)) {
                for (Edge edge : edges) {
                    if (edge.from().equals(current) && (!supportOnly || sameSide(edge.from(), edge.to()))) {
                        stack.push(edge.to());
                    }
                }
            }
        }
        return false;
    }

    /** הערכת השופט: קטגוריה וציון בסיס τ ∈ [0, 1]. לקודקודי ההחלטה יש τ קבוע. */
    public void score(String id, ArgumentCategory category, double baseScore) {
        Argument argument = argument(id);
        if (argument.isDecision()) {
            throw new IllegalArgumentException("A decision node has a fixed neutral base score");
        }
        if (category == null) {
            throw new IllegalArgumentException("category must not be null");
        }
        if (!(baseScore >= 0.0 && baseScore <= 1.0)) {
            throw new IllegalArgumentException("base score must be in [0, 1], got " + baseScore);
        }
        arguments.put(id, new Argument(id, argument.text(), argument.side(), category, baseScore));
    }

    /**
     * מיזוג טיעון כפול אל טיעון מוקדם יותר של אותו צד שטוען בדיוק אותו דבר, כדי שאותה טענה לא תיספר פעמיים
     * (ב-QuAD אותו טיעון הוא קודקוד אחד עם כמה קשתות, לא כמה קודקודים).
     * <p>
     * הקשתות של הכפיל עוברות אל המקור: מי שתקף או תמך בכפיל תוקף או תומך עכשיו במקור, והיעדים של הכפיל
     * נעשים יעדים של המקור. קשת שהייתה יוצרת לולאה עצמית, כפילות, מעגל של תמיכות או דרך שנייה אל השורש מושמטת. הכפיל נמחק מהגרף.
     * <p>
     * המיזוג נדחה (Optional.empty, והגרף לא משתנה) אם: אחד מהם לא קיים או שהוא קודקוד החלטה; הם אותו קודקוד;
     * הצדדים שונים; המקור לא קודם לכפיל; או שטיעון כלשהו היה נשאר בלי מסלול אל השורש.
     *
     * @return הקשתות שנוספו בעקבות המיזוג
     */
    public Optional<List<Edge>> merge(String duplicate, String original) {
        if (!arguments.containsKey(duplicate) || !arguments.containsKey(original)
                || duplicate.equals(original) || isDecision(duplicate) || isDecision(original)) {
            return Optional.empty();
        }
        Argument dup = arguments.get(duplicate);
        Argument orig = arguments.get(original);
        if (dup.side() == null || !dup.side().equals(orig.side()) || position(original) > position(duplicate)) {
            return Optional.empty();
        }

        QbafGraph merged = copy();
        List<Edge> incoming = new ArrayList<>();
        List<Edge> outgoing = new ArrayList<>();
        for (Edge edge : edges) {
            if (edge.to().equals(duplicate)) {
                incoming.add(edge);
            } else if (edge.from().equals(duplicate)) {
                outgoing.add(edge);
            }
        }
        merged.arguments.remove(duplicate);
        merged.edges.removeIf(e -> e.from().equals(duplicate) || e.to().equals(duplicate));

        List<Edge> added = new ArrayList<>();
        for (Edge edge : incoming) {
            if (merged.canAddEdge(edge.from(), original)) {
                Edge moved = new Edge(edge.from(), original, edge.relation());
                merged.edges.add(moved);
                added.add(moved);
            }
        }
        for (Edge edge : outgoing) {
            if (merged.canAddEdge(original, edge.to())) {
                Edge moved = new Edge(original, edge.to(), edge.relation());
                merged.edges.add(moved);
                added.add(moved);
            }
        }
        for (Argument argument : merged.arguments.values()) {
            if (merged.decisions().stream().noneMatch(root -> merged.reaches(argument.id(), root.id()))) {
                return Optional.empty();
            }
        }
        this.arguments = merged.arguments;
        this.edges = merged.edges;
        return Optional.of(added);
    }

    public Argument argument(String id) {
        Argument argument = arguments.get(id);
        if (argument == null) {
            throw new IllegalArgumentException("Unknown argument: " + id);
        }
        return argument;
    }

    public boolean contains(String id) {
        return id != null && arguments.containsKey(id);
    }

    /** השורש V, ובגרף ישן גם NV אחריו. */
    public List<Argument> decisions() {
        return arguments.values().stream().filter(Argument::isDecision).toList();
    }

    /** כל הקודקודים: השורש ראשון, ואז הטיעונים לפי סדר ההוספה. */
    public Collection<Argument> arguments() {
        return Collections.unmodifiableCollection(arguments.values());
    }

    /** הטיעונים של הצדדים, בלי קודקודי ההחלטה. */
    public List<Argument> partyArguments() {
        return arguments.values().stream().filter(a -> !a.isDecision()).toList();
    }

    /** המקום של קודקוד בסדר ההוספה (השורש V הוא 0). */
    public int position(String id) {
        int index = 0;
        for (String key : arguments.keySet()) {
            if (key.equals(id)) {
                return index;
            }
            index++;
        }
        throw new IllegalArgumentException("Unknown argument: " + id);
    }

    public List<Edge> edges() {
        return Collections.unmodifiableList(edges);
    }

    /** הקשתות היוצאות מטיעון, לפי סדר ההוספה (לקודקודי ההחלטה אין). */
    public List<Edge> edgesFrom(String id) {
        argument(id);
        return edges.stream().filter(e -> e.from().equals(id)).toList();
    }

    /** R⁻(α): התוקפים הישירים. */
    public List<String> attackers(String id) {
        return incoming(id, Relation.ATTACK);
    }

    /** R⁺(α): התומכים הישירים. */
    public List<String> supporters(String id) {
        return incoming(id, Relation.SUPPORT);
    }

    /** אורך המסלול הקצר ביותר אל קודקוד החלטה: 0 להחלטה, 1 למי שמצביע ישירות על החלטה, וכן הלאה. */
    public int depth(String id) {
        argument(id);
        Map<String, Integer> depth = new LinkedHashMap<>();
        depth.put(id, 0);
        Deque<String> queue = new ArrayDeque<>(List.of(id));
        while (!queue.isEmpty()) {
            String current = queue.poll();
            if (isDecision(current)) {
                return depth.get(current);
            }
            for (Edge edge : edges) {
                if (edge.from().equals(current) && !depth.containsKey(edge.to())) {
                    depth.put(edge.to(), depth.get(current) + 1);
                    queue.add(edge.to());
                }
            }
        }
        throw new IllegalStateException(id + " does not reach a decision");
    }

    /**
     * הגרף כפי שהשופט רואה אותו כרגע: רק הקודקודים שכבר יש להם ציון בסיס (והשורש), והקשתות שביניהם.
     * ממנו מחושבת ההכרעה באמצע הדיון, כשחלק מהטיעונים עוד מחכים להערכה.
     */
    public QbafGraph scoredSubgraph() {
        QbafGraph sub = copy();
        sub.arguments.clear();
        sub.edges.clear();
        for (Argument argument : arguments.values()) {
            if (argument.baseScore() != null) {
                sub.arguments.put(argument.id(), argument);
            }
        }
        for (Edge edge : edges) {
            if (sub.arguments.containsKey(edge.from()) && sub.arguments.containsKey(edge.to())) {
                sub.edges.add(edge);
            }
        }
        return sub;
    }

    public QbafGraph copy() {
        QbafGraph copy = new QbafGraph(arguments.get(VIOLATION).text());
        copy.arguments = new LinkedHashMap<>(arguments);
        copy.edges = new ArrayList<>(edges);
        return copy;
    }

    private List<String> incoming(String id, Relation relation) {
        argument(id);
        List<String> result = new ArrayList<>();
        for (Edge edge : edges) {
            if (edge.to().equals(id) && edge.relation() == relation) {
                result.add(edge.from());
            }
        }
        return result;
    }
}
