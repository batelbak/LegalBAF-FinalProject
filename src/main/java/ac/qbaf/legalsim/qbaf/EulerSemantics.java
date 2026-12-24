package ac.qbaf.legalsim.qbaf;

import java.util.List;

/**
 * Restricted Euler-based semantics (Amgoud &amp; Ben-Naim 2017) לגרפים חסרי מעגלים, IJAR 2019 סעיף 5.9,
 * משוואות 35–36:
 * <pre>
 * σ(α) = 1 − (1 − τ(α)²) / (1 + τ(α)·e^E),   E = Σ σ(תומכים) − Σ σ(תוקפים)
 * </pre>
 * מאוזנת ומונוטונית באופן חמור (Proposition 38): כל תוקף או תומך נוסף משנה את העוצמה, בלי רוויה.
 * משמשת להשוואה מול DF-QuAD — אם ההכרעה תלויה בבחירת הסמנטיקה, התיק שביר.
 * שימו לב: עם τ = 0.5 ובלי טיעונים, σ(V) = 0.5, ולכן אותו כלל הכרעה (מעל או מתחת ל-0.5) תקף לשתיהן.
 */
public class EulerSemantics implements GradualSemantics {

    @Override
    public String id() {
        return "euler";
    }

    @Override
    public String name() {
        return "Euler-based";
    }

    @Override
    public double strength(double tau, List<Double> attackers, List<Double> supporters) {
        double energy = 0.0;
        for (double s : supporters) {
            energy += s;
        }
        for (double a : attackers) {
            energy -= a;
        }
        return 1 - (1 - tau * tau) / (1 + tau * Math.exp(energy));
    }
}
