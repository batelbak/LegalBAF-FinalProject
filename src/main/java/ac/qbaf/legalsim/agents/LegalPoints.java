package ac.qbaf.legalsim.agents;

import ac.qbaf.legalsim.data.LegalCase;
import ac.qbaf.legalsim.llm.Llm;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * נקודה משפטית אחת = קודקוד אחד.
 * <p>
 * הטענות ב-data/cases נחתכו לפי אורך (כ-450 תווים), כך שטיעון אחד ארוך נעשה כמה קודקודים, והסמנטיקה סופרת כל
 * אחד מהם. כאן המודל עובר על המשפטים של כל צד לפי הסדר ונותן לכל אחד מספר נקודה; משפטים עם אותו מספר הם
 * קודקוד אחד. הטקסט של כל קודקוד הוא מילה במילה מה שכתוב בתיק: שום דבר לא מנוסח מחדש, לא נוסף ולא נמחק.
 * <p>
 * כל משפט נמצא בדיוק בנקודה אחת. תשובה שלא מקיימת את זה נשלחת שוב למודל עם הבעיות, ואחרי ATTEMPTS ניסיונות
 * היא מתוקנת לפי כלל קבוע (repair), והמשפטים שתוקנו נרשמים. שני הצדדים מקבלים אותה הוראה.
 */
public final class LegalPoints {
    static final int ATTEMPTS = 3;

    /** התשובה של המודל על משפט אחד. */
    public record Label(
            @JsonPropertyDescription("The number of the sentence")
            int sentence,
            @JsonPropertyDescription("The reason that this sentence gives or serves, in 3 to 12 plain words")
            String reason,
            @JsonPropertyDescription("The number of the legal point: the same number as an earlier sentence that "
                    + "serves the same reason, otherwise the next new number")
            int point) {
    }

    public record Labels(List<Label> labels) {
    }

    /** נקודה אחת: הסיבה כפי שהמודל ניסח אותה במשפט הראשון שלה (לקריאה בלבד), והמשפטים. */
    public record Point(String point, List<Integer> sentences) {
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
            numbered sentences. Go through them in order and decide for each sentence which legal point it belongs \
            to. You do not judge the points, and you do not rewrite the sentences.

            A legal point is ONE reason for the party's position, which the other party could answer on its own. \
            Sentences that explain, detail, repeat, illustrate or prove the same reason belong to the same point.

            The test for a new point: could the Court accept this sentence's reason and still reject the reason \
            of the point before it? If so, it is a new point, even if the topic is the same. In particular, these \
            are always different points: whether there was a restriction; its basis in law; its legitimate aim; \
            the public interest of the speech; the role of the speaker; the position of the person concerned; \
            truth, proof and checking of facts; good faith and intention; the tone or form of the words; their \
            reach and effect; the care and fairness of the domestic courts; the severity of the penalty; milder \
            alternatives. One of these questions can also hold several different points.

            - A sentence that only announces or sums up ("The restriction was necessary for the following \
            reasons") goes with the reason next to it. If it covers several reasons, it is a point of its own.
            - A sentence in which the party accepts or concedes something is a point of its own, unless it only \
            introduces the reason that follows.
            - If the party returns to an earlier reason, use that point's number again.
            Do not aim for any particular number of points.

            Answer with "labels": one entry for every sentence, in order, with three fields:
            - "sentence": its number;
            - "reason": the reason it gives or serves, in 3 to 12 plain words;
            - "point": the number of its point. The first point is 1, and each new point gets the next number.

            Example. Sentences: 1. The restriction was based on the Press Act. 2. That Act was public and clear. \
            3. The article accused a judge of taking bribes without any proof. 4. The applicant admitted that he \
            had none. 5. The fine was small. 6. The courts had always applied the Press Act in this way.
            Points: sentence 1 is point 1, sentence 2 is point 1, sentence 3 is point 2, sentence 4 is point 2, \
            sentence 5 is point 3, sentence 6 is point 1.

            Every sentence gets exactly one entry: none missing and none twice.""";

    private final Function<String, Labels> llm;

    public LegalPoints() {
        this(message -> Llm.structured(SYSTEM_PROMPT, message, Labels.class, Llm.PRECISE));
    }

    /** llm מזויף לטסטים. */
    public LegalPoints(Function<String, Labels> llm) {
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
        message.append("</submissions>\n\nGive the point of each of the sentences 1 to ").append(sentences.size()).append('.');

        String request = message.toString();
        List<Label> answer = List.of();
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            Labels labels = llm.apply(request);
            answer = labels == null || labels.labels() == null ? List.of()
                    : labels.labels().stream().filter(java.util.Objects::nonNull).toList();
            String problem = problem(answer, sentences.size());
            if (problem == null) {
                return side(sentences, answer, List.of());
            }
            request = message + "\n\nYour previous answer was not valid: " + problem
                    + " Return all the labels again, exactly one for every sentence.";
        }
        return repair(sentences, answer);
    }

    /** מה לא תקין בתשובה, או null כשלכל משפט יש בדיוק תווית תקינה אחת. */
    static String problem(List<Label> labels, int count) {
        TreeSet<Integer> seen = new TreeSet<>();
        TreeSet<Integer> twice = new TreeSet<>();
        TreeSet<Integer> unknown = new TreeSet<>();
        TreeSet<Integer> broken = new TreeSet<>();
        for (Label label : labels) {
            int n = label.sentence();
            if (n < 1 || n > count) {
                unknown.add(n);
            } else if (!seen.add(n)) {
                twice.add(n);
            }
            if (isBroken(label)) {
                broken.add(n);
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
                + (unknown.isEmpty() ? "" : "numbers that do not exist " + unknown + ". ")
                + (broken.isEmpty() ? "" : "no plain reason or no point number for " + broken + ". ");
        return text.isEmpty() ? null : text.strip();
    }

    /**
     * סיבה ריקה או עם שאריות JSON: המודל איבד את מבנה התשובה, וגם המספרים שלצידה לא אמינים. כך נראתה הריצה
     * הראשונה, שבה המספרים היו חוקיים אבל זזו בנקודה אחת.
     */
    private static boolean isBroken(Label label) {
        String reason = label.reason() == null ? "" : label.reason();
        return label.point() < 1 || reason.chars().noneMatch(Character::isLetter)
                || reason.contains("{") || reason.contains("}") || reason.contains("</think>") || reason.contains("\":");
    }

    /**
     * משפט עם שתי תוויות נשאר בנקודה הראשונה; משפט חסר מצטרף למשפט שלפניו (או שאחריו, בהתחלה). הכלל מיועד
     * למשפטים בודדים: כשחסר יותר מעשירית, או כשהתשובה שבורה, עדיף שהתיק ייכשל מאשר שהכלל יקבע את הגרף.
     */
    private static Side repair(List<String> sentences, List<Label> answer) {
        TreeMap<Integer, Label> labelOf = new TreeMap<>();
        TreeSet<Integer> repaired = new TreeSet<>();
        for (Label label : answer) {
            if (isBroken(label)) {
                throw new IllegalStateException("The model's grouping of the submissions is not readable");
            }
            int n = label.sentence();
            if (n >= 1 && n <= sentences.size() && labelOf.putIfAbsent(n, label) != null) {
                repaired.add(n);
            }
        }
        for (int n = 1; n <= sentences.size(); n++) {
            if (!labelOf.containsKey(n)) {
                repaired.add(n);
            }
        }
        if (labelOf.isEmpty() || repaired.size() > Math.max(1, sentences.size() / 10)) {
            throw new IllegalStateException("The model did not place sentences " + repaired + " of " + sentences.size());
        }
        for (int n = 1; n <= sentences.size(); n++) {
            Label neighbour = n == 1 ? labelOf.firstEntry().getValue() : labelOf.get(n - 1);
            labelOf.putIfAbsent(n, new Label(n, neighbour.reason(), neighbour.point()));
        }
        return side(sentences, List.copyOf(labelOf.values()), List.copyOf(repaired));
    }

    /** הנקודות לפי המשפט הראשון שלהן, והמשפטים בכל נקודה לפי הסדר המקורי. */
    private static Side side(List<String> sentences, List<Label> labels, List<Integer> repaired) {
        Map<Integer, Point> points = new LinkedHashMap<>();
        labels.stream().sorted(java.util.Comparator.comparingInt(Label::sentence)).forEach(label ->
                points.computeIfAbsent(label.point(), k -> new Point(label.reason().strip(), new ArrayList<>()))
                        .sentences().add(label.sentence()));
        return new Side(sentences, List.copyOf(points.values()), repaired);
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
