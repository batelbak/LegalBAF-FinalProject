package ac.qbaf.legalsim.qbaf;

import ac.qbaf.legalsim.data.LegalCase;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ההכרעה על גרף QBAF: מריצים סמנטיקה הדרגתית וקוראים את העוצמה הסופית של השורש V ("יש הפרה"), שמתחיל
 * בציון בסיס ניטרלי 0.5.
 * <p>
 * הציון של התיק הוא 2·σ(V) − 1, מ-‎−1 (אין הפרה) עד 1 (הפרה), ו-0 הוא איזון.
 * חיובי — violation. שלילי — no_violation. 0 — undecided.
 * <p>
 * העוצמה של "אין הפרה" היא 1 − σ(V), ולכן הציון הוא גם ההפרש בין שתי העוצמות. בריצות ישנות עם שני שורשים
 * היא σ(NV), והכלל אותו כלל: ההפרש σ(V) − σ(NV).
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
     * הציון של התיק: העוצמה של "הפרה" פחות העוצמה של "אין הפרה", מ-−1 עד 1. עם שורש אחד זה 2·σ(V) − 1, וב-DF-QuAD
     * זה גם העוצמה המשותפת של טיעוני המבקש שעונים לשורש פחות זו של טיעוני הממשלה, כל אחת מ-0 עד 1.
     * זאת רק הצגה: הנוסחה וההכרעה לא תלויות בה.
     */
    public static double score(double violationStrength, double noViolationStrength) {
        return violationStrength - noViolationStrength;
    }

    public static boolean isCloseCall(double violationStrength, double noViolationStrength) {
        return Math.abs(score(violationStrength, noViolationStrength)) < CLOSE_CALL;
    }

    /**
     * strengths: σ לכל קודקוד. violationStrength: σ(V). noViolationStrength: 1 − σ(V), או σ(NV) בגרף ישן. leading: ההכרעה.
     */
    public record Ruling(Map<String, Double> strengths, double violationStrength, double noViolationStrength,
                         String leading) {
        public double score() {
            return QbafSemantics.score(violationStrength, noViolationStrength);
        }

        public boolean closeCall() {
            return isCloseCall(violationStrength, noViolationStrength);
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
        return new Ruling(strengths, v, nv, decisionFor(v, nv));
    }

    /** העוצמה של "אין הפרה": המשלים של השורש, או σ(NV) בגרף ישן עם שני שורשים. */
    private static double noViolation(Map<String, Double> strengths) {
        Double saved = strengths.get(QbafGraph.NO_VIOLATION);
        return saved != null ? saved : 1 - strengths.get(QbafGraph.VIOLATION);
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
