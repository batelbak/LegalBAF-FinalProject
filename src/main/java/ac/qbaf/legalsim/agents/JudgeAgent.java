package ac.qbaf.legalsim.agents;

import ac.qbaf.legalsim.llm.AllowedValues;
import ac.qbaf.legalsim.llm.Llm;
import ac.qbaf.legalsim.data.LegalCase;
import ac.qbaf.legalsim.qbaf.ArgumentCategory;
import ac.qbaf.legalsim.qbaf.LegalFactor;
import ac.qbaf.legalsim.qbaf.QbafGraph;
import ac.qbaf.legalsim.qbaf.QbafSemantics;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * סוכן השופט: לא מגיב במהלך הדיון ולא מכניס טיעונים לגרף. את זה עושים סוכני התביעה וההגנה.
 * השופט קורא את הטיעונים שבגרף, מסווג כל טיעון לקטגוריה וקובע את ציון הבסיס שלו τ ∈ [0,1] —
 * ההערכה של הטיעון כשלעצמו, לפני היחסים שלו עם טיעונים אחרים (IJAR 2019, הערה להגדרה 1).
 * ההכרעה מחושבת מהגרף בסמנטיקה הדרגתית (DF-QuAD): הציון של התיק הוא 2·σ(V) − 1, והסימן שלו הוא ההכרעה.
 */
public class JudgeAgent extends Agent {
    /** טיעון של צד, כפי שהוא מוצג לשופט. */
    public record PartyArgument(String id, String side, String text) {
    }

    public static final class FactorIds implements java.util.function.Supplier<List<String>> {
        @Override
        public List<String> get() {
            return LegalFactor.all().stream().map(LegalFactor::id).toList();
        }
    }

    public static final class OptionalFactorIds implements java.util.function.Supplier<List<String>> {
        @Override
        public List<String> get() {
            return java.util.stream.Stream.concat(java.util.stream.Stream.of(""), new FactorIds().get().stream()).toList();
        }
    }

    public record ArgumentScore(
            @JsonPropertyDescription("The argument id exactly as given, e.g. A1 or G3")
            String argumentId,
            // לפני הציון: המודל מנמק ואז מדרג, ולא מצדיק ציון שכבר נתן
            @JsonPropertyDescription("Written before rating: the main reason the argument is strong or weak on "
                    + "these facts, in at most 20 words")
            String rationale,
            @JsonPropertyDescription("The one legal factor the argument mainly turns on: an id from the list")
            @AllowedValues(FactorIds.class)
            String factor,
            @JsonPropertyDescription("A second factor id if the argument also makes a separate point on it, "
                    + "otherwise an empty string")
            @AllowedValues(OptionalFactorIds.class)
            String secondFactor,
            @JsonPropertyDescription("true only if the argument mainly admits a point that helps the OTHER side, "
                    + "otherwise false")
            boolean concession,
            @JsonPropertyDescription("Legal weight of the argument on the facts of this case, from 0.0 to 1.0")
            double strength,
            @JsonPropertyDescription("Normally an empty string. Only if this argument makes exactly the same "
                    + "point as an EARLIER argument of the same side, the id of that earlier argument")
            String duplicateOf) {

        public ArgumentScore(String argumentId, String factor, double strength, String duplicateOf,
                             String rationale) {
            this(argumentId, rationale, factor, "", false, strength, duplicateOf);
        }

        public ArgumentScore(String argumentId, String factor, double strength, String rationale) {
            this(argumentId, factor, strength, "", rationale);
        }
    }

    public record Assessment(List<ArgumentScore> scores) {
    }

    /**
     * ההערכה של השופט לטיעון אחד. duplicateOf: מזהה של טיעון קודם של אותו צד שהטיעון הזה חוזר עליו בדיוק,
     * או null. טיעון כפול ממוזג אל המקור (QbafGraph.merge) ולא נספר פעמיים.
     * factor, secondFactor: מזהי LegalFactor (secondFactor הוא null כשאין). concession: הטיעון מודה בנקודה
     * שעוזרת לצד השני. בהערכות שנשמרו לפני שהשיקולים נוספו factor הוא null.
     */
    public record ScoredArgument(PartyArgument argument, ArgumentCategory category, double strength,
                                 String rationale, String duplicateOf, String factor, String secondFactor,
                                 boolean concession) {

        public ScoredArgument(PartyArgument argument, ArgumentCategory category, double strength,
                              String rationale, String duplicateOf) {
            this(argument, category, strength, rationale, duplicateOf, null, null, false);
        }

        public ScoredArgument(PartyArgument argument, ArgumentCategory category, double strength, String rationale) {
            this(argument, category, strength, rationale, null);
        }

        public ScoredArgument withoutDuplicate() {
            return withDuplicate(null);
        }

        public ScoredArgument withDuplicate(String original) {
            return new ScoredArgument(argument, category, strength, rationale, original, factor, secondFactor,
                    concession);
        }
    }

    private static final String SYSTEM_PROMPT = """
            You are a judge of the European Court of Human Rights examining an Article 10 \
            (freedom of expression) complaint. You receive the \
            facts and the arguments of the applicant (who claims a violation) and of the Government \
            (who claims no violation). %s \
            Two arguments that contradict each other attack each other. You do not decide the case here: the decision is \
            computed from the graph, so a strong rebuttal weakens the argument it attacks automatically. \
            For every argument:

            1. factor: the ONE legal factor that the argument mainly turns on, from this list. Choose by \
            what the argument is about, not by who makes it or whether it is right:
            %s
               secondFactor: normally an empty string. If the argument also makes a separate point on another \
            factor, that factor's id.
               concession: true only if the argument mainly admits a point that helps the other side, such as \
            the Government accepting that there was an interference. Otherwise false.
            2. strength: rate from 0.0 to 1.0 the intrinsic legal weight of the argument on the facts of \
            this case under the Court's Article 10 case-law, as a reply to its targets. Do not lower it merely \
            because another argument attacks it: that effect is computed separately. 0.5 = relevant but \
            contestable. The two extremes are deliberate choices with a special effect: exactly 0.0 means the \
            argument is irrelevant or unfounded and has no effect at all; exactly 1.0 means it is decisive and \
            overrides everything else on its targets. Judge each argument on its own merits; do not lower or \
            raise a rating because of which side is likely to win.
               Rate the arguments against each other, not one by one. First decide which would matter most to \
            the Court in this case and which least, and let the numbers show that order: use the whole range \
            and two decimals, and give two arguments the same number only when you truly cannot separate them. \
            High (0.75-0.95): a specific point, supported by the facts, on a factor that usually decides such \
            cases. Middle (0.4-0.7): relevant, but contestable or only partly supported. Low (0.05-0.35): \
            general, unsupported by the facts, beside the point, or contradicted by them.
            3. duplicateOf: normally an empty string. If the argument makes exactly the same point as an \
            EARLIER argument of the same side (a restatement, not merely a related point), give that earlier \
            argument's id. A duplicate is merged into the earlier argument so the same point is not counted twice.
            4. rationale: at most 20 words, naming the fact or principle that decides the rating.

            Return exactly one score for every argument id."""
            .formatted(LegalCase.twoRoots() ? "The arguments form a graph with two decisions at the top, V (there has "
                    + "been a violation) and NV (there has been no violation): each argument supports the decision its "
                    + "side asks for and/or supports or attacks other arguments, as shown."
                    : "The arguments form a graph whose root is one claim, V (there has been a violation): each argument "
                    + "supports or attacks the claim and/or other arguments, as shown.",
                    LegalFactor.all().stream()
                    .map(f -> "- " + f.id() + ": " + f.about())
                    .collect(Collectors.joining("\n")));

    /** כמה פעמים לבקש הערכה מחדש כשהתשובה לא תקינה (טיעון חסר, קטגוריה לא מוכרת, חוזק מחוץ לטווח). */
    static final int ATTEMPTS = 3;

    private final Function<String, Assessment> llm;
    private final QbafSemantics semantics = new QbafSemantics();

    public JudgeAgent() {
        this(message -> Llm.structured(SYSTEM_PROMPT, message, Assessment.class, Llm.PRECISE));
    }

    /** llm: מקבל את ההודעה לשופט ומחזיר את ההערכה. בטסטים זו פונקציה מזויפת. */
    public JudgeAgent(Function<String, Assessment> llm) {
        this.llm = llm;
    }

    @Override
    public String role() {
        return "judge";
    }

    @Override
    public String systemPrompt() {
        return SYSTEM_PROMPT;
    }

    @Override
    public Map<String, Object> respond(Map<String, Object> legalCase, List<Map<String, Object>> history) {
        throw new UnsupportedOperationException("The judge does not respond during the hearing");
    }

    /** הטיעונים שהסוכנים הכניסו לגרף, בלי קודקודי ההחלטה. */
    public static List<PartyArgument> argumentsIn(QbafGraph graph) {
        List<PartyArgument> arguments = new ArrayList<>();
        for (QbafGraph.Argument argument : graph.partyArguments()) {
            arguments.add(new PartyArgument(argument.id(), argument.side(), argument.text()));
        }
        return arguments;
    }

    /** הערכה של טיעונים בלי הקשר של גרף (כל טיעון מוצג לבדו). */
    public List<ScoredArgument> assess(String facts, List<PartyArgument> arguments) {
        return assess(facts, arguments, null);
    }

    /**
     * הערכה של הטיעונים arguments. graph (אופציונלי) מספק את ההקשר: על מה כל טיעון עונה ומה כבר נטען.
     * בשורה של כל טיעון מופיעים הצד והיחס, למשל "D1 (government) attacks P1: ...".
     */
    public List<ScoredArgument> assess(String facts, List<PartyArgument> arguments, QbafGraph graph) {
        return assess(facts, arguments, graph, "");
    }

    /** instruction: הוראה נוספת בסוף ההודעה, למשל שפת הנימוקים. ריק אם אין. */
    public List<ScoredArgument> assess(String facts, List<PartyArgument> arguments, QbafGraph graph,
                                       String instruction) {
        StringBuilder message = new StringBuilder("<facts>\n").append(facts).append("\n</facts>\n\n");
        if (graph != null) {
            message.append("<graph>\n").append(PartyAgent.describe(graph)).append("</graph>\n\n");
        }
        message.append("<arguments to assess>\n");
        for (PartyArgument argument : arguments) {
            message.append(argument.id()).append(" (").append(argument.side()).append(")");
            if (graph != null && graph.contains(argument.id())) {
                message.append(' ').append(PartyAgent.describeEdges(graph.edgesFrom(argument.id())));
            }
            message.append(": ").append(argument.text()).append('\n');
        }
        message.append("</arguments to assess>");
        if (!instruction.isBlank()) {
            message.append("\n\n").append(instruction);
        }

        // מודל קטן לפעמים מדלג על טיעונים (gpt-oss:20b מדלג על כל הצד של הממשלה) או ממציא קטגוריה.
        // אותה בקשה בטמפרטורה 0 תחזיר אותה תשובה, ולכן שומרים את הציונים התקינים ומבקשים במפורש את החסרים.
        Map<String, ScoredArgument> scored = new HashMap<>();
        String request = message.toString();
        RuntimeException last = null;
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            last = collect(arguments, llm.apply(request), scored);
            if (last == null) {
                return arguments.stream().map(a -> scored.get(a.id())).toList();
            }
            request = message + "\n\nScores are still missing or invalid for: " + arguments.stream()
                    .map(PartyArgument::id).filter(id -> !scored.containsKey(id)).collect(Collectors.joining(", "))
                    + ". Return exactly one valid score for each of these ids, and only for them.";
        }
        throw last;
    }

    /** מוסיף ל-scored את הציונים התקינים שעוד אין. מחזיר את הבעיה הראשונה שנשארה, או null כשיש ציון לכל טיעון. */
    private static RuntimeException collect(List<PartyArgument> arguments, Assessment assessment,
                                            Map<String, ScoredArgument> scored) {
        Map<String, ArgumentScore> byId = new HashMap<>();
        if (assessment != null && assessment.scores() != null) {
            for (ArgumentScore score : assessment.scores()) {
                byId.put(score.argumentId(), score);
            }
        }

        RuntimeException problem = null;
        for (PartyArgument argument : arguments) {
            if (scored.containsKey(argument.id())) {
                continue;
            }
            try {
                scored.put(argument.id(), validate(argument, byId.get(argument.id())));
            } catch (IllegalStateException | IllegalArgumentException e) {
                problem = problem == null ? e : problem;
            }
        }
        return problem;
    }

    private static ScoredArgument validate(PartyArgument argument, ArgumentScore score) {
        if (score == null) {
            throw new IllegalStateException("Judge returned no score for " + argument.id());
        }
        if (!(score.strength() >= 0.0 && score.strength() <= 1.0)) {
            throw new IllegalStateException("Strength out of range for " + argument.id() + ": " + score.strength());
        }
        LegalFactor factor = LegalFactor.fromId(score.factor());
        return new ScoredArgument(argument, factor.category(), score.strength(), score.rationale(),
                duplicateId(score.duplicateOf(), argument.id()), factor.id(),
                secondFactor(score.secondFactor(), factor.id()), score.concession());
    }

    /** השיקול הנוסף, או null כשאין. הוא רשות, ולכן מזהה לא מוכר לא פוסל את ההערכה. */
    private static String secondFactor(String raw, String first) {
        String id = raw == null ? "" : raw.strip();
        return id.equals(first) || LegalFactor.all().stream().noneMatch(f -> f.id().equals(id)) ? null : id;
    }

    /** מזהה הכפילות כפי שהמודל החזיר אותו, או null כשאין (ריק, "none", או הטיעון עצמו). */
    private static String duplicateId(String raw, String ownId) {
        if (raw == null) {
            return null;
        }
        String id = raw.strip();
        if (id.isEmpty() || id.equals(ownId) || id.equalsIgnoreCase("none") || id.equalsIgnoreCase("null")) {
            return null;
        }
        return id;
    }

    /**
     * קובע את ציון הבסיס של טיעון אחד: τ = ציון השופט × θ של הקטגוריה, חסום ל-[0,1].
     * קטגוריה בלי θ מקבלת 1 (כמו בשלב א').
     * טיעון שבעיקר מודה בנקודה שעוזרת לצד השני מקבל τ = 0: הודאה לא נספרת לטובת מי שהודה. הציון של השופט
     * נשאר ב-strength.
     */
    public void score(QbafGraph graph, ScoredArgument s, Map<ArgumentCategory, Double> theta) {
        double tau = s.concession() ? 0.0
                : Math.min(1.0, Math.max(0.0, s.strength() * theta.getOrDefault(s.category(), 1.0)));
        graph.score(s.argument().id(), s.category(), tau);
    }

    /** קובע את ציון הבסיס של כל הטיעונים בגרף. לכל טיעון בגרף חייבת להיות הערכה. */
    public void weigh(QbafGraph graph, List<ScoredArgument> scored, Map<ArgumentCategory, Double> theta) {
        Map<String, ScoredArgument> byId = new HashMap<>();
        for (ScoredArgument s : scored) {
            byId.put(s.argument().id(), s);
        }
        for (QbafGraph.Argument argument : graph.partyArguments()) {
            ScoredArgument s = byId.get(argument.id());
            if (s == null) {
                throw new IllegalStateException("No assessment for " + argument.id());
            }
            score(graph, s, theta);
        }
    }

    /** ההכרעה על הגרף בסמנטיקה שנבחרה (ברירת מחדל DF-QuAD): σ לכל קודקוד, העוצמות של שתי ההכרעות, ומי מוביל. */
    public QbafSemantics.Ruling decide(QbafGraph graph) {
        return semantics.rule(graph);
    }

    /** שם הסמנטיקה שלפיה השופט מכריע. */
    public String semanticsName() {
        return semantics.semanticsName();
    }
}
