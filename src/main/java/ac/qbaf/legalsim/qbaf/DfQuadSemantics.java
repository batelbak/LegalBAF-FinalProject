package ac.qbaf.legalsim.qbaf;

import java.util.List;

/**
 * DF-QuAD (Rago, Toni, Aurisicchio &amp; Baroni, KR 2016), כפי שמוגדר ב-IJAR 2019, סעיף 5.8, משוואות 27–34:
 * <pre>
 * σ(α) = c(τ(α), F'(σ(R⁻(α))), F'(σ(R⁺(α))))
 *
 * F'()          = 0
 * F'(v)         = v
 * F'(v1,…,vn)   = f'(F'(v1,…,vn-1), vn),   f'(a, b) = a + b − a·b     (צבירה "רוויה" של עוצמות)
 *
 * c(v0, va, vs) = v0 − v0·|vs − va|        אם va ≥ vs    (התוקפים חזקים יותר: יורד לכיוון 0)
 * c(v0, va, vs) = v0 + (1 − v0)·|vs − va|  אם va &lt; vs    (התומכים חזקים יותר: עולה לכיוון 1)
 * </pre>
 * לפי Proposition 37 הסמנטיקה מאוזנת (balanced) ומונוטונית: כשהתוקפים והתומכים שקולים σ = τ,
 * ותוקף חזק יותר / תומך חלש יותר לעולם לא מעלים את העוצמה. f' לא תלוי בסדר, כך שהתוצאה לא תלויה
 * בסדר שבו נטענו הטיעונים.
 */
public class DfQuadSemantics implements GradualSemantics {

    @Override
    public String id() {
        return "df-quad";
    }

    @Override
    public String name() {
        return "DF-QuAD";
    }

    @Override
    public double strength(double tau, List<Double> attackers, List<Double> supporters) {
        return combine(tau, aggregate(attackers), aggregate(supporters));
    }

    private static double aggregate(List<Double> strengths) {
        double total = 0.0;
        for (double v : strengths) {
            total = total + v - total * v;
        }
        return total;
    }

    /** פונקציית הקוטביות c (משוואות 28–29). */
    static double combine(double v0, double va, double vs) {
        double diff = Math.abs(vs - va);
        return va >= vs ? v0 - v0 * diff : v0 + (1 - v0) * diff;
    }
}
