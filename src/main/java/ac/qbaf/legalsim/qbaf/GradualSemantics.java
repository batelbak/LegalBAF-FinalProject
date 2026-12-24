package ac.qbaf.legalsim.qbaf;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * סמנטיקה הדרגתית (gradual semantics): פונקציית עוצמה σ: X → [0,1] (IJAR 2019, הגדרה 2).
 * העוצמה של כל טיעון נקבעת מציון הבסיס שלו ומהעוצמות של התוקפים והתומכים שלו.
 * המימושים כאן הם שלוש הסמנטיקות שהמאמר מגדיר ל-QBAF כללי על [0,1] (טבלה 1): QuAD, DF-QuAD ו-Euler.
 * <p>
 * בגרף בלי מעגלים מחשבים מהעלים אל השורש, כמו במאמרים. כששני טיעונים תוקפים זה את זה אין מאיפה להתחיל, ולכן
 * מחפשים את העוצמות שמקיימות את <b>אותה נוסחה</b> בכל הקודקודים בבת אחת: כולם מתחילים בציון הבסיס שלהם וזזים
 * יחד בצעדים קטנים לכיוון הנוסחה עד שאין שינוי (הרעיון של Potyka: סמנטיקה רציפה לגרפים עם מעגלים). סדר הטיעונים
 * לא משפיע, ובגרף בלי מעגלים מתקבלת בדיוק התוצאה הרגילה.
 */
public interface GradualSemantics {
    /** הצעד לכיוון הנוסחה בכל סיבוב, והשינוי שמתחתיו עוצרים. */
    double STEP = 0.5;
    double STABLE = 1e-13;
    int MAX_STEPS = 100_000;

    /** מזהה קצר להגדרות: df-quad / quad / euler. */
    String id();

    /** שם לתצוגה ולתיעוד. */
    String name();

    /** העוצמה של טיעון אחד מציון הבסיס τ ומהעוצמות של התוקפים והתומכים שלו. */
    double strength(double tau, List<Double> attackers, List<Double> supporters);

    /** σ לכל קודקוד בגרף, כולל השורש. לכל טיעון בגרף חייב להיות ציון בסיס. */
    default Map<String, Double> strengths(QbafGraph graph) {
        Map<String, List<String>> attackers = new HashMap<>();
        Map<String, List<String>> supporters = new HashMap<>();
        Map<String, Double> sigma = new LinkedHashMap<>();
        for (QbafGraph.Argument argument : graph.arguments()) {
            if (argument.baseScore() == null) {
                throw new IllegalStateException("The judge has not scored " + argument.id());
            }
            attackers.put(argument.id(), graph.attackers(argument.id()));
            supporters.put(argument.id(), graph.supporters(argument.id()));
            sigma.put(argument.id(), argument.baseScore());
        }

        // מהעלים: כל מי שכל התוקפים והתומכים שלו כבר חושבו. בגרף בלי מעגלים זה כל הגרף
        Set<String> waiting = new HashSet<>(sigma.keySet());
        for (boolean progress = true; progress; ) {
            progress = false;
            for (QbafGraph.Argument argument : graph.arguments()) {
                String id = argument.id();
                if (waiting.contains(id) && attackers.get(id).stream().noneMatch(waiting::contains)
                        && supporters.get(id).stream().noneMatch(waiting::contains)) {
                    sigma.put(id, next(argument, attackers, supporters, sigma));
                    waiting.remove(id);
                    progress = true;
                }
            }
        }

        // מי שנשאר נמצא על מעגל או מעליו
        List<QbafGraph.Argument> rest = graph.arguments().stream().filter(a -> waiting.contains(a.id())).toList();
        double change = rest.isEmpty() ? 0 : 1;
        for (int step = 0; change > STABLE; step++) {
            if (step == MAX_STEPS) {
                throw new IllegalStateException(name() + " did not settle on this graph");
            }
            List<Double> moved = new ArrayList<>();
            change = 0;
            for (QbafGraph.Argument argument : rest) {
                double now = sigma.get(argument.id());
                double move = STEP * (next(argument, attackers, supporters, sigma) - now);
                change = Math.max(change, Math.abs(move));
                moved.add(now + move);
            }
            for (int i = 0; i < rest.size(); i++) {
                sigma.put(rest.get(i).id(), moved.get(i));
            }
        }
        return sigma;
    }

    private double next(QbafGraph.Argument argument, Map<String, List<String>> attackers,
                        Map<String, List<String>> supporters, Map<String, Double> sigma) {
        return strength(argument.baseScore(), attackers.get(argument.id()).stream().map(sigma::get).toList(),
                supporters.get(argument.id()).stream().map(sigma::get).toList());
    }
}
