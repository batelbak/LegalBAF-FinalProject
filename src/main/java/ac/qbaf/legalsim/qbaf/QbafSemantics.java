package ac.qbaf.legalsim.qbaf;

import ac.qbaf.legalsim.data.LegalCase;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ההכרעה על גרף QBAF: מריצים סמנטיקה הדרגתית ומשווים את העוצמות הסופיות של שני קודקודי ההחלטה,
 * V ("יש הפרה") ו-NV ("אין הפרה"). שניהם מתחילים בציון בסיס ניטרלי 0.5.
 * <p>
 * σ(V) &gt; σ(NV) — violation.
 * σ(V) &lt; σ(NV) — no_violation.
 * σ(V) = σ(NV) — undecided.
 * <p>
 * הסמנטיקה נבחרת במשתנה הסביבה LEGALSIM_SEMANTICS: df-quad (ברירת מחדל), quad או euler.
 */
public class QbafSemantics {
    public static final String UNDECIDED = "undecided";
    public static final String ENV = "LEGALSIM_SEMANTICS";

    private static final double EPSILON = 1e-9;
    /** פער קטן מזה בין σ(V) ל-σ(NV) מדווח כ"צמוד מדי להכרעה". ההכרעה עצמה והדיוק לא משתנים. */
    public static final double CLOSE_CALL = 0.01;

    public static boolean isCloseCall(double violationStrength, double noViolationStrength) {
        return Math.abs(violationStrength - noViolationStrength) < CLOSE_CALL;
    }

    /**
     * strengths: σ לכל קודקוד. violationStrength: σ(V). noViolationStrength: σ(NV). leading: ההכרעה.
     */
    public record Ruling(Map<String, Double> strengths, double violationStrength, double noViolationStrength,
                         String leading) {
        /** σ(V) − σ(NV): חיובי לטובת הפרה, שלילי לטובת אי-הפרה. */
        public double margin() {
            return violationStrength - noViolationStrength;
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
        double nv = strengths.get(QbafGraph.NO_VIOLATION);
        return new Ruling(strengths, v, nv, decisionFor(v, nv));
    }

    /** σ(V), σ(NV) וההכרעה תחת כל אחת מהסמנטיקות, לפי id. */
    public static Map<String, Alternative> alternatives(QbafGraph graph) {
        Map<String, Alternative> result = new LinkedHashMap<>();
        for (GradualSemantics s : all()) {
            Map<String, Double> strengths = s.strengths(graph);
            double v = strengths.get(QbafGraph.VIOLATION);
            double nv = strengths.get(QbafGraph.NO_VIOLATION);
            result.put(s.id(), new Alternative(s.name(), v, nv, decisionFor(v, nv)));
        }
        return result;
    }

    /** ההחלטה שהעוצמה הסופית שלה גבוהה יותר, או undecided בתיקו. */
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
