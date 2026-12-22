package ac.qbaf.legalsim.llm;

/**
 * מפסיק להשתמש במודל בריצה הנוכחית כשהוא קורס שוב ושוב או לוקח הרבה יותר מדי זמן. שום דבר לא נשמר לריצה הבאה:
 * ייתכן שהשרת פשוט היה עמוס. נפילה של ה-VPN או של השרת לא נספרת כאן.
 */
final class ModelGuard {
    static final int CRASHES_IN_A_ROW = 3;
    /** קריסות בסך הכול: לפחות MIN_CRASHES, וגם יותר מעשירית הבקשות. */
    static final int MIN_CRASHES = 6;
    static final int SLOW_IN_A_ROW = 2;
    static final int MIN_SLOW = 5;
    /** זמן לטעינת המודל ולהמתנה בתור כשהשרת משותף. */
    static final double GRACE_SECONDS = 300;
    /** פי כמה מהזמן הרגיל של המודל הזה, כפי שנמדד בריצה הזאת. */
    static final double MARGIN = 4;
    /** לפני שיש מדידה: מודל של 20GB כותב לפחות 3 טוקנים בשנייה, גדול יותר לאט יותר. */
    static final double TOKENS_PER_SECOND_TIMES_GB = 60;
    static final double TYPICAL_ANSWER_TOKENS = 3000;
    static final double MAX_SECONDS = 28 * 60;
    /** קריסה אחת מפילה את כל הבקשות שרצות במקביל, וכך גם תקיעה אחת: מה שקורה בסמיכות נספר פעם אחת. */
    private final double sameEventSeconds;
    private static final int MEASURED_AFTER = 3;

    private final double sizeGb;
    private int answers;
    private double workSeconds;
    private int crashes;
    private int crashesInARow;
    private int slow;
    private int slowInARow;
    private String stopped;
    private double lastCrash = Double.NEGATIVE_INFINITY;
    private double lastSlow = Double.NEGATIVE_INFINITY;
    private final java.util.function.DoubleSupplier clock;

    ModelGuard(double sizeGb, double sameEventSeconds) {
        this(sizeGb, sameEventSeconds, () -> System.nanoTime() / 1e9);
    }

    /** clock: שניות, לטסטים. */
    ModelGuard(double sizeGb, double sameEventSeconds, java.util.function.DoubleSupplier clock) {
        this.clock = clock;
        this.sameEventSeconds = sameEventSeconds;
        this.sizeGb = sizeGb > 0 ? sizeGb : 20;
    }

    /** תשובה שלמה. workSeconds: קריאה וכתיבה, בלי טעינה והמתנה. */
    synchronized void answered(double seconds) {
        answers++;
        workSeconds += seconds;
        crashesInARow = 0;
        slowInARow = 0;
    }

    synchronized void crashed(String error) {
        double now = clock.getAsDouble();
        if (now - lastCrash < sameEventSeconds) {
            return;
        }
        lastCrash = now;
        crashes++;
        crashesInARow++;
        if (crashesInARow >= CRASHES_IN_A_ROW || crashes >= MIN_CRASHES && crashes * 10 > answers + crashes) {
            stop("it crashed " + crashes + " times, " + crashesInARow + " in a row (last error: " + error + ")");
        }
    }

    synchronized void tooSlow(double seconds) {
        double now = clock.getAsDouble();
        if (now - lastSlow < sameEventSeconds) {
            return;
        }
        lastSlow = now;
        slow++;
        slowInARow++;
        if (slowInARow >= SLOW_IN_A_ROW || slow >= MIN_SLOW) {
            stop("it took too long " + slow + " times (over %.0f seconds for one answer)".formatted(seconds));
        }
    }

    /** כמה שניות מותר לבקשה אחת לקחת, לא כולל זמן שבו השרת לא היה נגיש. */
    synchronized double limitSeconds() {
        double usual = answers >= MEASURED_AFTER ? MARGIN * workSeconds / answers
                : TYPICAL_ANSWER_TOKENS * sizeGb / TOKENS_PER_SECOND_TIMES_GB;
        return Math.min(MAX_SECONDS, GRACE_SECONDS + usual);
    }

    /** הסיבה שבגללה הפסקנו להשתמש במודל בריצה הזאת, או null. */
    synchronized String stopped() {
        return stopped;
    }

    private void stop(String reason) {
        if (stopped == null) {
            stopped = reason;
        }
    }
}
