package ac.qbaf.legalsim.qbaf;

import ac.qbaf.legalsim.data.LegalCase;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ההכרעה על גרף QBAF: מריצים סמנטיקה הדרגתית וקוראים את העוצמות הסופיות של השורשים V ("יש הפרה") ו-NV ("אין
 * הפרה"). שניהם מתחילים בציון בסיס ניטרלי 0.5, ומנצח החזק יותר.
 * <p>
 * הציון של התיק מסכם את שניהם במספר אחד, מ-‎−1 (אין הפרה) עד 1 (הפרה), ו-0 הוא איזון.
 * חיובי — violation. שלילי — no_violation. 0 — undecided.
 * <p>
 * כל שורש מקבל רק תמיכות, ולכן העוצמה שלו היא בין 0.5 ל-1. הציון הוא 2·(σ(V) − σ(NV)): כמה כל צד הרים את השורש שלו,
 * בסולם מ-0 עד 1, והפרש ביניהם. בגרף עם שורש אחד העוצמה של "אין הפרה" היא 1 − σ(V), והציון 2·σ(V) − 1 יוצא אותו מספר.
 * בריצות שנשמרו לפי הכללים הישנים הציון נשאר σ(V) − σ(NV).
 * <p>
 * הסמנטיקה נבחרת במשתנה הסביבה LEGALSIM_SEMANTICS: df-quad (ברירת מחדל), quad או euler.
 */
public class QbafSemantics {
    public static final String UNDECIDED = "undecided";
    public static final String ENV = "LEGALSIM_SEMANTICS";

    private static final double EPSILON = 1e-9;
    /** ציון שקרוב ל-0 יותר מזה מדווח כ"צמוד מדי להכרעה". ההכרעה עצמה והדיוק לא משתנים. */
    public static final double CLOSE_CALL = 0.01;

    /**
     * הציון של התיק, מ-−1 עד 1. ב-DF-QuAD זה העוצמה המשותפת של הנקודות העיקריות של המבקש פחות זו של הממשלה, כל
     * אחת מ-0 עד 1. זאת רק הצגה: הנוסחה וההכרעה לא תלויות בה.
     */
    private static double score(QbafGraph graph, double violationStrength, double noViolationStrength) {
        return (graph.ownRootOnly() ? 2 : 1) * (violationStrength - noViolationStrength);
    }

    /**
     * strengths: σ לכל קודקוד. violationStrength: σ(V). noViolationStrength: σ(NV), או 1 − σ(V) כשיש שורש אחד.
     * score: הציון מ-−1 עד 1. leading: ההכרעה.
     */
    public record Ruling(Map<String, Double> strengths, double violationStrength, double noViolationStrength,
                         double score, String leading) {
        public boolean closeCall() {
            return Math.abs(score) < CLOSE_CALL;
        }
    }

    /** ההכרעה תחת סמנטיקה אחרת, להשוואה: אם ההכרעה תלויה בבחירת הסמנטיקה, התיק שביר. */
    public record Alternative(String name, double violationStrength, double noViolationStrength, String leading) {
    }

    private final GradualSemantics semantics;

    public QbafSemantics() {
        this(configured());
    }

    public QbafSemantics(GradualSemantics semantics) {
        this.semantics = semantics;
    }

    /** שלוש הסמנטיקות שהמאמר מגדיר ל-QBAF כללי על [0,1]. */
    public static List<GradualSemantics> all() {
        return List.of(new DfQuadSemantics(), new QuadSemantics(), new EulerSemantics());
    }

    public static GradualSemantics configured() {
        return byId(System.getenv(ENV));
    }

    /** id לא מוכר או ריק: DF-QuAD. */
    public static GradualSemantics byId(String id) {
        if (id != null) {
            String wanted = id.strip().toLowerCase().replace("_", "-");
            for (GradualSemantics s : all()) {
                if (s.id().equals(wanted) || s.id().replace("-", "").equals(wanted)) {
                    return s;
                }
            }
        }
        return new DfQuadSemantics();
    }

    public String semanticsName() {
        return semantics.name();
    }

    public Ruling rule(QbafGraph graph) {
        Map<String, Double> strengths = semantics.strengths(graph);
        double v = strengths.get(QbafGraph.VIOLATION);
        double nv = noViolation(strengths);
        return new Ruling(strengths, v, nv, score(graph, v, nv), decisionFor(v, nv));
    }

    /** העוצמה של "אין הפרה": σ(NV), או המשלים של V כשיש שורש אחד. */
    private static double noViolation(Map<String, Double> strengths) {
        Double own = strengths.get(QbafGraph.NO_VIOLATION);
        return own != null ? own : 1 - strengths.get(QbafGraph.VIOLATION);
    }

    /** העוצמות וההכרעה תחת כל אחת מהסמנטיקות, לפי id. */
    public static Map<String, Alternative> alternatives(QbafGraph graph) {
        Map<String, Alternative> result = new LinkedHashMap<>();
        for (GradualSemantics s : all()) {
            Map<String, Double> strengths = s.strengths(graph);
            double v = strengths.get(QbafGraph.VIOLATION);
            double nv = noViolation(strengths);
            result.put(s.id(), new Alternative(s.name(), v, nv, decisionFor(v, nv)));
        }
        return result;
    }

    /** ההכרעה שהעוצמה שלה גבוהה יותר, או undecided בתיקו. עם שורש אחד: מעל או מתחת ל-0.5. */
    public static String decisionFor(double violationStrength, double noViolationStrength) {
        if (violationStrength > noViolationStrength + EPSILON) {
            return LegalCase.VIOLATION;
        }
        if (noViolationStrength > violationStrength + EPSILON) {
            return LegalCase.NO_VIOLATION;
        }
        return UNDECIDED;
    }
}
