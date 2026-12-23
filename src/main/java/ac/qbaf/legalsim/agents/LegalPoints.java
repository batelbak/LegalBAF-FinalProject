package ac.qbaf.legalsim.agents;

import ac.qbaf.legalsim.data.LegalCase;
import ac.qbaf.legalsim.llm.Llm;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * נקודה משפטית אחת = קודקוד אחד.
 * <p>
 * הטענות ב-data/cases נחתכו לפי אורך (כ-450 תווים), כך שטיעון אחד ארוך נעשה כמה קודקודים, והסמנטיקה סופרת כל
 * אחד מהם. כאן המודל מקבץ מחדש את המשפטים של כל צד לפי נקודות. הוא מחזיר רק מספרי משפטים, ולכן הטקסט של כל
 * קודקוד הוא מילה במילה מה שכתוב בתיק: שום דבר לא מנוסח מחדש, לא נוסף ולא נמחק.
 * <p>
 * כל משפט נמצא בדיוק בנקודה אחת. תשובה שלא מקיימת את זה נשלחת שוב למודל עם הבעיות, ואחרי ATTEMPTS ניסיונות
 * היא מתוקנת לפי כלל קבוע (repair), והמשפטים שתוקנו נרשמים. שני הצדדים מקבלים אותה הוראה.
 */
public final class LegalPoints {
    static final int ATTEMPTS = 3;

    /** נקודה אחת בתשובת המודל. */
    public record Point(
            @JsonPropertyDescription("The point in at most 12 words, written before choosing its sentences")
            String point,
            @JsonPropertyDescription("The numbers of all the sentences that make this point")
            List<Integer> sentences) {
    }

    public record Points(List<Point> points) {
    }

    /** הקיבוץ של צד אחד. sentences: המשפט ה-1 ראשון. repaired: משפטים שהמודל לא שיבץ כראוי ושובצו לפי הכלל. */
    public record Side(List<String> sentences, List<Point> points, List<Integer> repaired) {
        /** הטקסט של כל קודקוד, לפי סדר הנקודות. */
        public List<String> texts() {
            return points.stream().map(p -> String.join(" ",
                    p.sentences().stream().map(n -> sentences.get(n - 1)).toList())).toList();
        }
    }

    /** הקיבוץ של תיק, כפי שהוא נשמר ב-points/&lt;id&gt;.json. הנקודה הראשונה של המבקש היא A1, של הממשלה G1, וכן הלאה. */
    public record Grouping(Side applicant, Side government) {
        /** אותו תיק, כשכל טענה היא נקודה משפטית אחת. */
        public LegalCase apply(LegalCase c) {
            if (!applicant.sentences().equals(sentences(c.applicantSubmissions()))
                    || !government.sentences().equals(sentences(c.governmentSubmissions()))) {
                throw new IllegalStateException("The saved points of " + c.id()
                        + " were made from another version of the case");
            }
            return new LegalCase(c.id(), c.title(), c.facts(), applicant.texts(), government.texts(),
                    c.submissionsSectionFound(), c.outcome());
        }
    }

    private static final String SYSTEM_PROMPT = """
            You prepare the written submissions of ONE party in an Article 10 (freedom of expression) case \
            before the European Court of Human Rights for an argument map. The submissions are given as \
            numbered sentences. Group the sentences into legal points. You do not judge the points, and you do \
            not rewrite, shorten or add anything: you only return sentence numbers.

            A legal point is one reason for the party's position that the other party could answer on its own, \
            together with everything that only serves that reason:
            - A sentence that explains, details, repeats, gives an example of, or cites a fact, law or judgment \
            for a reason belongs to the same point as that reason, however long the point becomes.
            - Start a new point when a sentence gives a different reason: one that could be accepted while the \
            other is rejected, or that answers a different question. Two different reasons on the same topic \
            are two points.
            - A sentence that opens or sums up ("The restriction was not necessary") belongs with the reason it \
            introduces or concludes. It is a point of its own only if no reason goes with it.
            - A sentence in which the party accepts or concedes something is a point of its own, unless it only \
            introduces the reason that follows.
            - The sentences of one point are usually next to each other, but if the party returns to the same \
            reason later, those sentences belong to that point too.
            Do not aim for any particular number of points: a point may have one sentence or many.

            Every sentence number must appear in exactly one point: none missing and none used twice.""";

    private final Function<String, Points> llm;

    public LegalPoints() {
        this(message -> Llm.structured(SYSTEM_PROMPT, message, Points.class, Llm.PRECISE));
    }

    /** llm מזויף לטסטים. */
    public LegalPoints(Function<String, Points> llm) {
        this.llm = llm;
    }

    public Grouping group(LegalCase legalCase) {
        return new Grouping(group("applicant", legalCase.applicantSubmissions()),
                group("government", legalCase.governmentSubmissions()));
    }

    Side group(String side, List<String> submissions) {
        List<String> sentences = sentences(submissions);
        if (sentences.size() < 2) {
            return new Side(sentences, sentences.isEmpty() ? List.of() : List.of(new Point("", List.of(1))), List.of());
        }
        StringBuilder message = new StringBuilder("<submissions of the ").append(side).append(">\n");
        for (int i = 0; i < sentences.size(); i++) {
            message.append(i + 1).append(". ").append(sentences.get(i)).append('\n');
        }
        message.append("</submissions>\n\nGroup sentences 1 to ").append(sentences.size()).append(" into legal points.");

        String request = message.toString();
        List<Point> answer = List.of();
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            Points points = llm.apply(request);
            answer = points == null || points.points() == null ? List.of() : points.points();
            String problem = problem(answer, sentences.size());
            if (problem == null) {
                return new Side(sentences, ordered(answer), List.of());
            }
            request = message + "\n\nYour previous answer was not valid: " + problem
                    + " Return the whole grouping again, with every number in exactly one point.";
        }
        return repair(sentences, answer);
    }

    /** מה לא תקין בקיבוץ, או null כשכל משפט נמצא בדיוק בנקודה אחת. */
    static String problem(List<Point> points, int count) {
        TreeSet<Integer> seen = new TreeSet<>();
        TreeSet<Integer> twice = new TreeSet<>();
        TreeSet<Integer> unknown = new TreeSet<>();
        for (int n : numbers(points)) {
            if (n < 1 || n > count) {
                unknown.add(n);
            } else if (!seen.add(n)) {
                twice.add(n);
            }
        }
        TreeSet<Integer> missing = new TreeSet<>();
        for (int n = 1; n <= count; n++) {
            if (!seen.contains(n)) {
                missing.add(n);
            }
        }
        String text = (missing.isEmpty() ? "" : "missing sentences " + missing + ". ")
                + (twice.isEmpty() ? "" : "sentences used more than once " + twice + ". ")
                + (unknown.isEmpty() ? "" : "numbers that do not exist " + unknown + ". ");
        return text.isEmpty() ? null : text.strip();
    }

    /** משפט שמופיע פעמיים נשאר בנקודה הראשונה; משפט חסר מצטרף לנקודה של המשפט שלפניו (או שאחריו, בהתחלה). */
    private static Side repair(List<String> sentences, List<Point> answer) {
        TreeMap<Integer, Integer> pointOf = new TreeMap<>();
        TreeSet<Integer> repaired = new TreeSet<>();
        for (int p = 0; p < answer.size(); p++) {
            for (int n : numbers(answer.subList(p, p + 1))) {
                if (n >= 1 && n <= sentences.size()) {
                    Integer first = pointOf.putIfAbsent(n, p);
                    if (first != null) {
                        repaired.add(n);
                    }
                }
            }
        }
        if (pointOf.isEmpty()) {
            throw new IllegalStateException("The model returned no usable grouping of the submissions");
        }
        for (int n = 1; n <= sentences.size(); n++) {
            if (!pointOf.containsKey(n)) {
                pointOf.put(n, n == 1 ? pointOf.firstEntry().getValue() : pointOf.get(n - 1));
                repaired.add(n);
            }
        }
        List<Point> points = new ArrayList<>();
        for (int p = 0; p < answer.size(); p++) {
            int index = p;
            points.add(new Point(answer.get(p) == null ? "" : answer.get(p).point(), pointOf.entrySet().stream()
                    .filter(e -> e.getValue() == index).map(java.util.Map.Entry::getKey).toList()));
        }
        return new Side(sentences, ordered(points), List.copyOf(repaired));
    }

    /** המשפטים בכל נקודה לפי הסדר המקורי, והנקודות לפי המשפט הראשון שלהן. נקודה ריקה נזרקת. */
    private static List<Point> ordered(List<Point> points) {
        return points.stream().filter(p -> p != null && !numbers(List.of(p)).isEmpty())
                .map(p -> new Point(p.point(), p.sentences().stream().sorted().toList()))
                .sorted(java.util.Comparator.comparingInt(p -> p.sentences().get(0))).toList();
    }

    private static List<Integer> numbers(List<Point> points) {
        return points.stream().filter(p -> p != null && p.sentences() != null).map(Point::sentences)
                .flatMap(Collection::stream).filter(java.util.Objects::nonNull).toList();
    }

    /** אותו כלל לסוף משפט כמו SENT ב-tools/hudoc_extract.py, שלפיו הטענות נחתכו. */
    private static final Pattern SENTENCE_END = Pattern.compile(
            "(?<=[a-z0-9)\\]\"”'%])(?<!\\bno)(?<!\\bv)(?<!\\bMr)(?<!\\bMrs)(?<!\\bMs)(?<!\\bDr)(?<!\\bnos)(?<!\\bcf)"
                    + "(?<!\\bSt)(?<!\\bpp)(?<!\\bp)(?<!\\bpara)(?<!\\bparas)(?<!\\bArt)\\.[\"”']?\\s+(?=[A-Z\"“])");

    static List<String> sentences(List<String> submissions) {
        List<String> out = new ArrayList<>();
        for (String submission : submissions) {
            Matcher m = SENTENCE_END.matcher(submission);
            int last = 0;
            while (m.find()) {
                out.add(submission.substring(last, m.end()).strip());
                last = m.end();
            }
            out.add(submission.substring(last).strip());
        }
        out.removeIf(String::isEmpty);
        return out;
    }
}
