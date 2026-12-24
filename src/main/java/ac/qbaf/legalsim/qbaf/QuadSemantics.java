package ac.qbaf.legalsim.qbaf;

import java.util.List;

/**
 * אלגוריתם QuAD המקורי (Baroni et al. 2015, סעיף 3; IJAR 2019 סעיף 5.8, משוואות 17–26):
 * <pre>
 * σ(α) = g(τ(α), Fa(τ(α), σ(R⁻(α))), Fs(τ(α), σ(R⁺(α))))
 *
 * fa(v0, v) = v0·(1 − v)              fs(v0, v) = v0 + (1 − v0)·v
 * F×(v0, S) = nil אם אין ב-S ערך שונה מאפס; אחרת מפעילים את f× ברצף על הערכים שאינם אפס, החל מ-v0
 *
 * g(v0, va, vs) = va            אם vs = nil
 * g(v0, va, vs) = vs            אם va = nil
 * g(v0, va, vs) = v0            אם שניהם nil
 * g(v0, va, vs) = (va + vs) / 2 אחרת
 * </pre>
 * מונוטונית אבל <b>לא מאוזנת</b> (Proposition 36 והדוגמה שאחריה), ויש בה אי-רציפות: טיעון עם תוקפים חזקים
 * ובלי אף תומך יכול לרדת ל-0, ותומך חלש אחד מקפיץ אותו לפחות ל-τ/2 (QuAD סעיף 4.2). DF-QuAD תוכננה כדי
 * לתקן את זה, ולכן היא ברירת המחדל; QuAD כאן להשוואה ולשחזור התוצאות של המאמר.
 */
public class QuadSemantics implements GradualSemantics {

    @Override
    public String id() {
        return "quad";
    }

    @Override
    public String name() {
        return "QuAD";
    }

    /** תוקף או תומך בעוצמה 0 "לא משפיע ואפשר להתעלם ממנו" (QuAD סעיף 4.1). */
    @Override
    public double strength(double tau, List<Double> attackers, List<Double> supporters) {
        boolean attacked = attackers.stream().anyMatch(v -> v != 0.0);
        boolean supported = supporters.stream().anyMatch(v -> v != 0.0);
        double va = tau;
        for (double v : attackers) {
            va = va * (1 - v);
        }
        double vs = tau;
        for (double v : supporters) {
            vs = vs + (1 - vs) * v;
        }
        return attacked && supported ? (va + vs) / 2 : attacked ? va : vs;
    }
}
