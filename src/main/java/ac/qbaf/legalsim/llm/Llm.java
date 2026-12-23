package ac.qbaf.legalsim.llm;

import java.nio.file.Path;

/**
 * הנקודה היחידה שבה הקוד פונה למודל שפה. ברירת המחדל: שרת ה-Ollama של הפקולטה (דרך ה-VPN), בלי מפתח API ובלי עלות.
 * <p>
 * משתני סביבה (כולם אופציונליים):
 * <ul>
 *   <li>LEGALSIM_LLM — ollama (ברירת מחדל) או claude</li>
 *   <li>LEGALSIM_MODEL — המודל ב-Ollama, ברירת מחדל gemma4:31b</li>
 *   <li>OLLAMA_HOST — כתובת שרת Ollama, ברירת מחדל שרת הפקולטה. למודל מקומי: http://localhost:11434</li>
 *   <li>OLLAMA_CERT_SHA256 — טביעת התעודה של שרת הפקולטה, אם הוחלפה</li>
 *   <li>LEGALSIM_THINK — true כדי להפעיל מצב חשיבה במודלים שתומכים בו (איטי יותר)</li>
 *   <li>LEGALSIM_RUN — שם לניסוי. התוצאות נשמרות בתיקייה נפרדת, data/local/&lt;profile&gt;-&lt;שם&gt;</li>
 *   <li>LEGALSIM_PARALLEL — כמה תיקים במקביל בריצה ארוכה, ברירת מחדל 1</li>
 *   <li>LEGALSIM_LINK_VOTES — כמה סדרים אקראיים של הטענות מקושרים לכל תיק, ברירת מחדל 3. קשר נשמר כשרובם מסכימים</li>
 *   <li>LEGALSIM_API_KEY — רק עם LEGALSIM_LLM=claude</li>
 * </ul>
 * <p>
 * כל מודל מקבל תיקיית תוצאות משלו (profile), כך שהערכות של שופט אחד לא מתערבבות עם של שופט אחר.
 * ההשוואה בין הסימולציה לטענות האמיתיות הוגנת רק כששני הגרפים נשקלו על ידי אותו שופט.
 */
public final class Llm {
    public static final String PROVIDER_ENV = "LEGALSIM_LLM";
    public static final String MODEL_ENV = "LEGALSIM_MODEL";
    public static final String THINK_ENV = "LEGALSIM_THINK";
    public static final String DEFAULT_MODEL = "gemma4:31b";
    public static final String RUN_ENV = "LEGALSIM_RUN";
    public static final String CERT_ENV = "OLLAMA_CERT_SHA256";
    /** שרת ה-Ollama של הפקולטה. נגיש רק מרשת האוניברסיטה או דרך ה-VPN. */
    public static final String FACULTY_HOST = "https://132.73.84.84";
    /** התעודה של שרת הפקולטה (red-ollama.bgu.ac.il), בתוקף עד 12.1.2027. */
    private static final String FACULTY_CERT_SHA256 =
            "ad981b862fd2466fc5abde4e5addebca95ace6cf8f0cb1b405709b34314a23f4";
    public static final String DEFAULT_HOST = FACULTY_HOST;

    /** טמפרטורה לשופט ולחילוץ: עקביות. */
    public static final double PRECISE = 0.0;
    /** טמפרטורה לעורכי הדין: מגוון טיעונים. */
    public static final double CREATIVE = 0.7;

    private static Ollama ollama;

    public static <T> T structured(String systemPrompt, String userMessage, Class<T> type, double temperature) {
        if (usesClaude()) {
            return Claude.structured(systemPrompt, userMessage, type);
        }
        return ollama().structured(systemPrompt, userMessage, type, temperature);
    }

    /** האם אפשר להריץ את המודל עכשיו: ל-Claude — יש מפתח; למודל מקומי — Ollama רץ והמודל מותקן. */
    public static boolean available() {
        if (usesClaude()) {
            String key = System.getenv(Claude.API_KEY_ENV);
            return key != null && !key.isBlank();
        }
        return ollama().installed();
    }

    public static boolean usesClaude() {
        return "claude".equalsIgnoreCase(env(PROVIDER_ENV, "ollama"));
    }

    /** המודל שבשימוש, לתצוגה ולשמות תיקיות. */
    public static String model() {
        return usesClaude() ? Claude.MODEL : env(MODEL_ENV, DEFAULT_MODEL);
    }

    /** שם קצר לתיקייה: ollama-gemma4-12b או claude-opus-5-5. */
    public static String profile() {
        String name = model().replaceAll("[^A-Za-z0-9.]+", "-").toLowerCase();
        return usesClaude() ? name : "ollama-" + name;
    }

    /**
     * איפה נשמרים ההערכות, הגרפים והסימולציות של המודל הנוכחי: data/local/&lt;profile&gt;, לכל מודל בנפרד —
     * גם ל-Claude, כדי לא לדרוס את הקבצים של שלב א' שב-data/assessments ו-data/graphs.
     * התיקים עצמם (data/cases, data/raw) משותפים לכל המודלים.
     */
    public static Path resultsDir(Path dataDir) {
        String run = env(RUN_ENV, "").replaceAll("[^A-Za-z0-9.]+", "-");
        return dataDir.resolve("local").resolve(run.isEmpty() ? profile() : profile() + "-" + run);
    }

    /** ריצה ארוכה (RealGraphRun, SimulationRun): כשה-VPN נופל מחכה לו וממשיכה לבד. */
    public static void longRun() {
        if (!usesClaude()) {
            ollama().waitForServer(java.time.Duration.ofSeconds(30), java.time.Duration.ofSeconds(30));
        }
    }

    /** מה המודל כתב לעצמו לפני התשובות, בקריאות של ה-thread הזה (רק עם LEGALSIM_THINK). */
    public static java.util.List<String> takeThoughts() {
        return usesClaude() ? java.util.List.of() : ollama().takeThoughts();
    }

    /** סוף ריצה ארוכה: השרת משותף, ולכן המודל לא נשאר טעון בו לחינם. */
    public static void release() {
        if (!usesClaude()) {
            ollama().release();
        }
    }

    /** מה עלו הקריאות למודל מאז הפעם הקודמת, לסיכום של תיק. */
    public static String usage() {
        return usesClaude() ? "" : ollama().usage();
    }

    private static synchronized Ollama ollama() {
        if (ollama == null) {
            String host = env("OLLAMA_HOST", DEFAULT_HOST);
            ollama = new Ollama(host, model(), Boolean.parseBoolean(env(THINK_ENV, "false")),
                    host.startsWith(FACULTY_HOST) ? env(CERT_ENV, FACULTY_CERT_SHA256) : null);
        }
        return ollama;
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            return fallback;
        }
        // OLLAMA_HOST לפעמים מוגדר בלי http:// (למשל 0.0.0.0:11434 כשמשתפים ברשת)
        if (name.equals("OLLAMA_HOST") && !value.startsWith("http")) {
            value = "http://" + value.replace("0.0.0.0", "localhost");
        }
        return value;
    }

    private Llm() {
    }
}
