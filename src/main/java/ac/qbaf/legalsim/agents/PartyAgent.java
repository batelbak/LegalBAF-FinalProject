package ac.qbaf.legalsim.agents;

import ac.qbaf.legalsim.data.LegalCase;
import ac.qbaf.legalsim.llm.Llm;
import ac.qbaf.legalsim.qbaf.QbafGraph;
import ac.qbaf.legalsim.qbaf.QbafGraph.Edge;
import ac.qbaf.legalsim.qbaf.QbafGraph.Relation;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * סוכן של צד בדיון (תביעה / הגנה). הוא זה שמכניס את הטיעונים של הצד שלו לגרף ה-QBAF.
 * <p>
 * מה פתוח להחלטת הסוכן בכל מהלך:
 * <ul>
 *   <li><b>יעדים</b>: כל טיעון עונה לקודקוד אחד <i>או יותר</i> שכבר קיימים — קודקודי ההחלטה V (הפרה) ו/או NV
 *   (אין הפרה), או טיעונים קודמים (למשל "הטיעון הזה דוחה גם את D2 וגם את D4").</li>
 *   <li><b>שימוש חוזר</b>: במקום לנסח מחדש טיעון שכבר העלה, הסוכן יכול לכוון טיעון קיים שלו אל קודקודים נוספים.
 *   אותו טיעון נשאר קודקוד אחד עם כמה קשתות, כמו P1 באיור 3 של QuAD.</li>
 * </ul>
 * הסוכן בוחר לאיזו החלטה (או לשתיהן) הטיעון עונה. היחס של כל קשת נגזר מהצדדים, כדי שהגרף יישאר עקבי:
 * אל ההחלטה שהצד מבקש — תמיכה (המבקש → V, הממשלה → NV); אל ההחלטה שהצד השני מבקש — התקפה
 * (המבקש → NV, הממשלה → V); אל טיעון של הצד השני — התקפה; אל טיעון של אותו צד — תמיכה.
 * הסוכן לא קובע ציונים: את ציון הבסיס של כל טיעון קובע השופט.
 * <p>
 * שני מצבים:
 * מצב א' — מכניס את הטענות האמיתיות מפסק הדין, אחרי שהסוכן קבע לכל טענה על מה היא עונה (linkSubmissions).
 * סימולציה — מנסח טיעונים חדשים מתוך העובדות והגרף עד עכשיו (argue).
 */
public abstract class PartyAgent extends Agent {
    /** מקסימום פריטים (טיעונים חדשים ושימושים חוזרים) במהלך אחד בסימולציה. */
    public static final int DEFAULT_MAX_ARGUMENTS = 3;

    /**
     * מהלך אחד שנרשם בדיון. edges: הקשתות שנוספו במהלך הזה. reuse: הסוכן כיוון טיעון קיים אל יעדים נוספים.
     * duplicateOf: השופט קבע שהטיעון חוזר על טיעון קודם, והוא מוזג אליו (null אם לא).
     */
    public record Turn(int round, String argumentId, String side, String text, List<Edge> edges, boolean reuse,
                       String duplicateOf) {
    }

    /** פריט במהלך של סוכן: טיעון חדש, או שימוש חוזר בטיעון קיים שלו. */
    public record Draft(
            @JsonPropertyDescription("One self-contained legal argument of one to three sentences. "
                    + "Leave empty when reuse is set.")
            String text,
            @JsonPropertyDescription("The ids of the nodes this argument responds to, at least one: V (the "
                    + "decision 'violation') and/or NV (the decision 'no violation'), and/or ids of earlier "
                    + "arguments such as P2 or D1")
            List<String> targets,
            @JsonPropertyDescription("Normally an empty string. To point one of YOUR OWN earlier arguments at "
                    + "further targets instead of restating it, give that argument's id here")
            String reuse) {

        /** טיעון חדש. */
        public Draft(String text, List<String> targets) {
            this(text, targets, null);
        }

        /** טיעון חדש עם יעד אחד. */
        public Draft(String text, String target) {
            this(text, List.of(target), null);
        }

        public boolean isReuse() {
            return reuse != null;
        }
    }

    /** התשובה המובנית של סוכן במהלך אחד. */
    public record Move(
            @JsonPropertyDescription("The items of this turn. No item may repeat an argument already made.")
            List<Draft> arguments) {
    }

    /**
     * מקסימום קודקודים שטענה אמיתית יכולה לענות להם. יותר מזה הוא כמעט תמיד העתקה של רשימת היעדים המותרים
     * ולא קישור אמיתי, ולכן נדחה.
     */
    public static final int MAX_LINK_TARGETS = 2;

    /**
     * קישור טענה אמיתית אל הקודקודים שהיא עונה להם: קודקודי החלטה בלבד — V ו/או NV (נקודה עיקרית, שכבה 1),
     * או 1–2 טענות אחרות (תגובה, שמשפיעה על ההחלטות רק דרך הקודקוד שהיא עונה לו).
     * reason לפני targets כדי שהמודל ינמק לפני שהוא בוחר.
     */
    public record Link(
            @JsonPropertyDescription("The id of one of your submissions, exactly as given")
            String argumentId,
            @JsonPropertyDescription("One short sentence, written before choosing targets: the specific earlier "
                    + "point this submission answers, or 'main point' if it argues a decision on its own")
            String reason,
            @JsonPropertyDescription("For a main point, decision ids only: V, NV, or both. For a response, the "
                    + "ids of the one or two submissions it directly answers. Never a decision together with "
                    + "submission ids, never a long list")
            List<String> targets) {

        public Link(String argumentId, List<String> targets) {
            this(argumentId, null, targets);
        }
    }

    public record Links(List<Link> links) {
    }

    /** טענה בסדר שבו הוצגה בדיון, לצורך קישור. */
    public record Submission(String id, String side, String text) {
    }

    private final Function<String, Move> llm;
    private final Function<String, Links> linker;

    protected PartyAgent() {
        this.llm = message -> Llm.structured(systemPrompt(), message, Move.class, Llm.CREATIVE);
        this.linker = message -> Llm.structured(linkingPrompt(), message, Links.class, Llm.PRECISE);
    }

    /** llm מזויף לטסטים. בלי linker, linkSubmissions מקשר הכול ישירות אל ההחלטה שהצד מבקש. */
    protected PartyAgent(Function<String, Move> llm) {
        this(llm, null);
    }

    protected PartyAgent(Function<String, Move> llm, Function<String, Links> linker) {
        this.llm = llm;
        this.linker = linker;
    }

    /** הצד בפסק הדין: applicant / government. */
    public abstract String side();

    /** ההחלטה שהצד מבקש. */
    public abstract String decision();

    /** קידומת למזהי הטענות האמיתיות של הצד: A1, A2... / G1, G2... */
    protected abstract String idPrefix();

    /** קידומת למזהי הטיעונים שהסוכן מנסח בסימולציה: P1, P2... / D1, D2... */
    protected abstract String simulatedIdPrefix();

    /** הטענות האמיתיות של הצד מפסק הדין. */
    protected abstract List<String> submissionsOf(LegalCase legalCase);

    /** תיאור התפקיד של הצד בתחילת ה-system prompt. */
    protected abstract String brief();

    /** קודקוד ההחלטה שהצד מבקש: V למבקש, NV לממשלה. */
    public String decisionNode() {
        return QbafGraph.decisionOf(side());
    }

    /** המזהה של הטענה ה-index (מ-0) של הצד: A1, A2... / G1, G2... */
    public String argumentId(int index) {
        return idPrefix() + (index + 1);
    }

    /** המזהה של הטיעון ה-index (מ-0) שהסוכן ניסח בסימולציה: P1, P2... / D1, D2... */
    public String simulatedArgumentId(int index) {
        return simulatedIdPrefix() + (index + 1);
    }

    /** הטענות האמיתיות של הצד מפסק הדין. */
    public List<String> submissions(LegalCase legalCase) {
        return submissionsOf(legalCase);
    }

    /**
     * היחס שנגזר מהצדדים: אל ההחלטה שהצד מבקש תמיכה, אל ההחלטה של הצד השני התקפה;
     * אל טיעון של אותו צד תמיכה, אל טיעון של הצד השני התקפה.
     */
    public Relation relationTo(QbafGraph graph, String target) {
        QbafGraph.Argument node = graph.argument(target);
        String owner = node.isDecision() ? QbafGraph.sideOf(target) : node.side();
        return side().equals(owner) ? Relation.SUPPORT : Relation.ATTACK;
    }

    /** מכניס טיעון חדש לגרף עם קשת אל כל אחד מהיעדים, בלי ציון. מחזיר את הקשתות שנוספו. */
    public List<Edge> present(QbafGraph graph, String argumentId, String text, List<String> targets) {
        Map<String, Relation> relations = new LinkedHashMap<>();
        for (String target : targets) {
            relations.put(target, relationTo(graph, target));
        }
        graph.addArgument(argumentId, text, side(), relations);
        return graph.edgesFrom(argumentId);
    }

    /** טיעון חדש עם יעד אחד. */
    public List<Edge> present(QbafGraph graph, String argumentId, String text, String target) {
        return present(graph, argumentId, text, List.of(target));
    }

    /**
     * שימוש חוזר: מכוון טיעון קיים של הצד אל יעדים נוספים. יעד שהקשת אליו לא חוקית (כבר קיימת, או שהייתה
     * סוגרת מעגל) מדולג. מחזיר את הקשתות שנוספו בפועל.
     */
    public List<Edge> reuse(QbafGraph graph, String argumentId, List<String> targets) {
        if (!graph.contains(argumentId) || !side().equals(graph.argument(argumentId).side())) {
            throw new IllegalArgumentException(argumentId + " is not an argument of the " + side());
        }
        List<Edge> added = new ArrayList<>();
        for (String target : targets) {
            if (graph.canAddEdge(argumentId, target)) {
                Relation relation = relationTo(graph, target);
                graph.addEdge(argumentId, target, relation);
                added.add(new Edge(argumentId, target, relation));
            }
        }
        return added;
    }

    /** מצב א' בלי מבנה: כל הטענות האמיתיות של הצד ישירות אל ההחלטה שהצד מבקש. מחזיר את המזהים. */
    public List<String> presentSubmissions(QbafGraph graph, LegalCase legalCase) {
        List<String> submissions = submissionsOf(legalCase);
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < submissions.size(); i++) {
            String id = argumentId(i);
            present(graph, id, submissions.get(i), decisionNode());
            ids.add(id);
        }
        return ids;
    }

    @Override
    public String systemPrompt() {
        return brief() + """

                The hearing is an argumentation graph. At its root are two decision nodes: V, "there has been \
                a violation of Article 10", and NV, "there has been no violation". Every argument responds to \
                one or more earlier nodes, given as its targets:
                - target the decision your side seeks (%s): your argument supports it;
                - target the decision the other side seeks (%s): your argument attacks it;
                - target an argument of the other side: your argument attacks (rebuts or undermines) it;
                - target one of your own side's arguments: your argument supports (reinforces) it.
                You choose which decision or decisions an argument speaks to: a point for your own position \
                targets %s, a point that undermines the other side's position targets %s, and a point that does \
                both may target both. One argument may have several targets when it genuinely answers several \
                nodes, e.g. a single point that rebuts both D2 and D4. Chains form this way: P1 supports V, D1 \
                attacks P1, P2 attacks D1.

                You receive only the facts of the case and the graph so far. Reason only from these facts and \
                from general principles of the Court's Article 10 case-law. Do not rely on any knowledge of how \
                this particular case was actually argued or decided.

                Rules for every turn:
                - Give at most %d items. Use them all while an important point is still unmade; do not pad.
                - Before writing, go through the questions the Court asks, and pick those that matter most on \
                these facts and that your side has not covered yet: was there an interference; was it \
                prescribed by a clear and foreseeable law; did it pursue a legitimate aim; public interest of \
                the expression; role of the speaker; status and earlier conduct of the person concerned; fact \
                or value judgment and its factual basis; good faith and checking; tone, form and context; \
                reach and impact; violence or hatred; weight of the competing right or interest; quality of \
                the domestic courts' reasoning; procedural safeguards; severity of the sanction and its \
                chilling effect; milder alternatives.
                - Each new argument makes one point on one of these questions and ties it to a specific fact \
                of this case. In the first round make main points on different questions, the strongest first. \
                Later rounds answer the other side's strongest arguments and raise important questions still \
                missing.
                - Use only facts stated in the facts. Never invent or assume a fact, date, amount, quotation, \
                law or judgment. If the facts do not say something, do not claim it.
                - Each new argument is one self-contained claim of one to three sentences.
                - Each item is one of three kinds of move, and none is preferred over the others:
                  a main point: a reason for or against a decision (targets V and/or NV);
                  a rebuttal: it attacks a specific argument of the other side;
                  a reinforcement: it supports one of your own arguments with a NEW, independent reason \
                (a further fact, authority or principle), typically when that argument has been attacked.
                  Choose whichever the case calls for, and choose the targets the argument really answers.
                - A reinforcement is not a repetition: restating or rephrasing the same reason is forbidden, \
                adding a new reason for the same conclusion is not.
                - Never repeat or rephrase an argument already made by either side. If one of YOUR earlier \
                arguments already answers a newer node, do not restate it: add an item with reuse set to that \
                argument's id and targets set to the further nodes it answers. An argument cannot answer a node \
                that itself depends on that argument.
                - Do not assign weights or predict the outcome: the judge alone weighs the arguments."""
                .formatted(decisionNode(), otherDecision(), decisionNode(), otherDecision(), DEFAULT_MAX_ARGUMENTS);
    }

    /** קודקוד ההחלטה שהצד השני מבקש. */
    private String otherDecision() {
        return QbafGraph.VIOLATION.equals(decisionNode()) ? QbafGraph.NO_VIOLATION : QbafGraph.VIOLATION;
    }

    private String linkingPrompt() {
        return brief() + """

                The real written submissions of both parties are given, the other side's first and then yours. \
                They will form an argumentation graph whose roots are two decision nodes: V, "there has been a \
                violation of Article 10", and NV, "there has been no violation". Each side's submissions \
                were written as a whole, so a submission may answer any submission of the other side, wherever it \
                appears in the list. Classify each of YOUR submissions as exactly one of two kinds:
                - A main point: one of the grounds of your side's case (for example legality, legitimate aim, \
                the public interest of the speech, or the proportionality of the penalty). Its targets are \
                decision ids only: the decision your side seeks (%s) if it is a reason for your position, the \
                decision the other side seeks (%s) if it is a reason against theirs, or both.
                - A response: it answers a specific other submission, either rebutting or undermining a point \
                of the other side, or developing or reinforcing another of your own points. Its targets are \
                that one submission, or two when it explicitly answers both. A response never also targets a \
                decision: it affects the decisions through the point it answers.
                The test: if the submission would still be a reason for your side's position even had the point \
                it contradicts never been made, it is a main point, even though it also contradicts that point. \
                Only a submission that makes sense solely as a reply (for example "dictionaries do not list these \
                words as insults", replying to "the words were insulting") is a response. Both sides present \
                their own case, so at least one of your submissions, and usually several, are main points.
                Sharing a topic with another submission is not enough to answer it. Most submissions answer at \
                most one node, and a submission never answers every other one. Two submissions cannot answer \
                each other: link the one that replies, not the one replied to. Only the ids listed for a \
                submission may be used. In reason, name the specific point answered before choosing targets."""
                .formatted(decisionNode(), otherDecision());
    }

    /** תיאור הגרף לסוכנים ולשופט: כל קודקוד עם הצד שלו וכל הקשתות שלו. */
    public static String describe(QbafGraph graph) {
        StringBuilder out = new StringBuilder();
        for (QbafGraph.Argument decision : graph.decisions()) {
            out.append(decision.id()).append(" (decision): ").append(decision.text()).append('\n');
        }
        for (QbafGraph.Argument argument : graph.partyArguments()) {
            out.append(argument.id()).append(" (").append(argument.side()).append(") ")
                    .append(describeEdges(graph.edgesFrom(argument.id()))).append(": ")
                    .append(argument.text()).append('\n');
        }
        return out.toString();
    }

    /** "attacks D1, supports V". */
    public static String describeEdges(List<Edge> edges) {
        List<String> parts = new ArrayList<>();
        for (Edge edge : edges) {
            parts.add(edge.relation().id() + "s " + edge.to());
        }
        return String.join(", ", parts);
    }

    /**
     * סימולציה: מנסח את המהלך הבא של הצד מתוך העובדות והגרף עד עכשיו.
     * מחזיר עד maxArguments פריטים תקינים:
     * טיעון חדש — טקסט לא ריק ויעדים קיימים (בלי יעד תקין: ההחלטה שהצד מבקש);
     * שימוש חוזר — טיעון קיים של הצד הזה ולפחות יעד אחד שאפשר להוסיף אליו קשת. פריט לא תקין נזרק.
     */
    public List<Draft> argue(String facts, QbafGraph graph, int round, int maxArguments) {
        return argue(facts, graph, round, maxArguments, "");
    }

    /** instruction: הוראה נוספת בסוף ההודעה, למשל שפת הדיון. ריק אם אין. */
    public List<Draft> argue(String facts, QbafGraph graph, int round, int maxArguments, String instruction) {
        StringBuilder message = new StringBuilder("<facts>\n").append(facts).append("\n</facts>\n\n<graph>\n");
        message.append(describe(graph));
        if (graph.partyArguments().isEmpty()) {
            message.append("No arguments have been made yet. You open the hearing.\n");
        }
        message.append("</graph>\n\nThis is round ").append(round).append(". You speak for the ").append(side())
                .append(". Give at most ").append(maxArguments).append(" items, each with its targets.");
        if (!instruction.isBlank()) {
            message.append("\n\n").append(instruction);
        }

        Move move = llm.apply(message.toString());
        List<Draft> drafts = move == null ? null : move.arguments();
        if (drafts == null) {
            return List.of();
        }
        List<Draft> valid = new ArrayList<>();
        for (Draft draft : drafts) {
            if (draft == null || valid.size() >= maxArguments) {
                continue;
            }
            Set<String> targets = new LinkedHashSet<>();
            if (draft.targets() != null) {
                for (String target : draft.targets()) {
                    if (target != null && graph.contains(target.strip())) {
                        targets.add(target.strip());
                    }
                }
            }
            String reuse = draft.reuse() == null ? "" : draft.reuse().strip();
            boolean ownArgument = graph.contains(reuse) && side().equals(graph.argument(reuse).side());
            if (ownArgument) {
                targets.removeIf(target -> !graph.canAddEdge(reuse, target));
                if (!targets.isEmpty()) {
                    valid.add(new Draft(graph.argument(reuse).text(), List.copyOf(targets), reuse));
                }
            } else if (draft.text() != null && !draft.text().isBlank()) {
                if (targets.isEmpty()) {
                    targets.add(decisionNode());
                }
                valid.add(new Draft(draft.text().strip(), List.copyOf(targets), null));
            }
        }
        return valid;
    }

    /**
     * מצב א': קובע לכל טענה אמיתית של הצד על מה היא עונה. order: כל הטענות של שני הצדדים. טענה יכולה לענות
     * על קודקודי ההחלטה או על כל טענה אחרת, גם כזאת שבאה אחריה: כל צד כתב את הטענות שלו כמכלול. מעגלים
     * מוסרים ואת סדר הכניסה לגרף קובעים אחר כך (RecordedHearing.acyclic ו-RecordedHearing.order).
     * <p>
     * כל טענה היא נקודה עיקרית (V ו/או NV בלבד) או תגובה (1–MAX_LINK_TARGETS טענות, בלי החלטות). תגובה
     * שמסומנת גם אל החלטה מאבדת את ההחלטה, כך שהיא משפיעה על ההכרעה רק דרך הקודקוד שהיא עונה לו. תשובה עם יותר
     * מדי יעדים נשלחת למודל פעם נוספת, ואם היא עדיין לא תקינה — ההחלטה שהצד מבקש. לכל צד חייבת להיות לפחות
     * נקודה עיקרית אחת: בלי קשת אל ההחלטות הצד לא יכול להזיז את ההכרעה לכיוון שלו. בלי נקודה עיקרית נשאלים שוב,
     * ואם עדיין אין — הטענה הראשונה של הצד עוברת להחלטה שהצד מבקש.
     * מחזיר מזהה → יעדים לטענות של הצד הזה. בלי linker, או בלי אף יעד חוקי, היעד הוא ההחלטה שהצד מבקש.
     */
    public Map<String, List<String>> linkSubmissions(String facts, List<Submission> order) {
        return linkSubmissions(facts, order, 0);
    }

    /** shuffle: איזה ערבוב של הטענות המודל רואה. */
    public Map<String, List<String>> linkSubmissions(String facts, List<Submission> order, int shuffle) {
        // מודלים קטנים מקשרים לפי מספר (G1 אל A1, G2 אל A2) ולא לפי תוכן, ולכן הם רואים את הטענות בסדר מעורבב
        // ועם מזהים שלא תואמים בין הצדדים. ההודעות והתשובות עוברות תרגום; מחוץ למתודה הזאת המזהים רגילים.
        Map<String, String> labels = labels(order, shuffle);
        List<Submission> shuffled = new ArrayList<>(order);
        shuffled.sort(java.util.Comparator.comparingInt(s -> Integer.parseInt(labels.get(s.id()).substring(1))));
        Function<String, Links> linker = this.linker == null ? null
                : message -> withoutLabels(this.linker.apply(message), labels);

        Map<String, Set<String>> allowed = new LinkedHashMap<>();
        StringBuilder message = new StringBuilder("<facts>\n").append(facts).append("\n</facts>\n\n<submissions>\n")
                .append(QbafGraph.VIOLATION).append(" (decision): ").append(LegalCase.VIOLATION_TEXT).append('\n')
                .append(QbafGraph.NO_VIOLATION).append(" (decision): ").append(LegalCase.NO_VIOLATION_TEXT)
                .append('\n');
        List<String> all = new ArrayList<>(QbafGraph.DECISIONS);
        // כל צד בנפרד, כפי שבפסק הדין: הרשימות נכתבו כל אחת כמכלול
        for (boolean own : List.of(false, true)) {
            for (Submission s : shuffled) {
                if (s.side().equals(side()) == own) {
                    message.append(labels.get(s.id())).append(" (").append(s.side()).append("): ").append(s.text()).append('\n');
                }
            }
        }
        order.forEach(s -> all.add(s.id()));
        for (Submission s : order) {
            if (s.side().equals(side())) {
                Set<String> targets = new LinkedHashSet<>(all);
                targets.remove(s.id());
                allowed.put(s.id(), targets);
            }
        }
        message.append("</submissions>\n\nYour submissions and the ids each may respond to:\n");
        shuffled.stream().filter(s -> allowed.containsKey(s.id())).forEach(s -> message.append(labels.get(s.id()))
                .append(": V, NV, or any other id above\n"));

        Map<String, List<String>> result = new LinkedHashMap<>();
        List<String> fallback = List.of(decisionNode());
        allowed.keySet().forEach(id -> result.put(id, fallback));
        if (linker == null || allowed.isEmpty()) {
            return result;
        }
        Set<String> rejected = applyLinks(linker.apply(message.toString()), allowed, result);
        if (!rejected.isEmpty()) {
            message.append("\nYour previous answer gave ").append(rejected.stream().map(labels::get).collect(java.util.stream.Collectors.joining(", ")))
                    .append(" more than ").append(MAX_LINK_TARGETS).append(" targets, which is not a real link. ")
                    .append("Answer again: each of them is either a main point with decision targets only (V, NV ")
                    .append("or both), or a ")
                    .append("response with the one or two earlier submissions it directly answers.");
            Map<String, List<String>> retried = new LinkedHashMap<>();
            applyLinks(linker.apply(message.toString()), allowed, retried);
            rejected.forEach(id -> {
                if (retried.containsKey(id)) {
                    result.put(id, retried.get(id));
                }
            });
        }
        if (!hasMainPoint(result)) {
            // צד בלי אף נקודה עיקרית לא יכול להזיז את ההחלטות לכיוון שלו, ולכן שואלים שוב
            message.append("\nYour answer has no main point, so your side would present no case of its own. ")
                    .append("Answer again for all your submissions: mark as main points (decision targets only) ")
                    .append("those that would still be reasons for your side's position even had the other side ")
                    .append("said nothing, and keep as responses only those that make sense solely as a reply.");
            Map<String, List<String>> retried = new LinkedHashMap<>();
            applyLinks(linker.apply(message.toString()), allowed, retried);
            if (hasMainPoint(retried)) {
                allowed.keySet().forEach(id -> result.put(id, retried.getOrDefault(id, fallback)));
            }
            if (!hasMainPoint(result)) {
                // אחרון: הטענה הראשונה של הצד, שבפסק הדין היא בדרך כלל עילת התלונה או ההגנה המרכזית
                result.put(allowed.keySet().iterator().next(), fallback);
            }
        }
        return result;
    }

    /**
     * הקישורים שרוב הערבובים מסכימים עליהם. קישור בודד תלוי הרבה בסדר שבו המודל רואה את הטענות, ולכן קישור
     * שמופיע רק במיעוט הערבובים נחשב רעש. טענה שהרוב סימן כתגובה אבל לא הסכים למה — נקודה עיקרית של הצד שלה.
     */
    public static Map<String, List<String>> majority(List<Submission> order, List<Map<String, List<String>>> votes) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        for (Submission s : order) {
            Map<String, Integer> count = new LinkedHashMap<>();
            for (Map<String, List<String>> vote : votes) {
                vote.getOrDefault(s.id(), List.of()).forEach(t -> count.merge(t, 1, Integer::sum));
            }
            List<String> agreed = count.entrySet().stream().filter(e -> e.getValue() * 2 > votes.size())
                    .map(Map.Entry::getKey).toList();
            result.put(s.id(), agreed.isEmpty() ? List.of(QbafGraph.decisionOf(s.side())) : agreed);
        }
        return result;
    }

    /** מזהה זמני לכל טענה, S1, S2..., בסדר אקראי קבוע: אותו תיק מקבל תמיד אותו ערבוב. */
    static Map<String, String> labels(List<Submission> order, int shuffle) {
        List<String> ids = new ArrayList<>();
        order.forEach(s -> ids.add(s.id()));
        java.util.Collections.shuffle(ids, new java.util.Random(order.hashCode() + shuffle));
        Map<String, String> labels = new LinkedHashMap<>();
        for (String id : ids) {
            labels.put(id, "S" + (labels.size() + 1));
        }
        return labels;
    }

    private static Links withoutLabels(Links links, Map<String, String> labels) {
        if (links == null || links.links() == null) {
            return links;
        }
        Map<String, String> ids = new HashMap<>();
        labels.forEach((id, label) -> ids.put(label, id));
        Function<String, String> original = s -> s == null ? null : ids.getOrDefault(s.strip(), s);
        return new Links(links.links().stream().map(link -> link == null ? null
                : new Link(original.apply(link.argumentId()), link.reason(),
                link.targets() == null ? null : link.targets().stream().map(original).toList())).toList());
    }

    /**
     * דיון אינטראקטיבי: קובע על מה עונה טיעון חדש אחד של הצד הזה, שהמשתמש ניסח, מול הגרף עד עכשיו.
     * אותם כללים כמו ב-linkSubmissions: נקודה עיקרית (החלטות בלבד) או תגובה ל-1–MAX_LINK_TARGETS טיעונים.
     * בלי תשובה תקינה: ההחלטה שהצד מבקש.
     */
    public List<String> linkArgument(String facts, QbafGraph graph, String id, String text) {
        List<String> fallback = List.of(decisionNode());
        if (linker == null) {
            return fallback;
        }
        Set<String> targets = new LinkedHashSet<>(QbafGraph.DECISIONS);
        graph.partyArguments().forEach(a -> targets.add(a.id()));
        Map<String, Set<String>> allowed = Map.of(id, targets);
        String message = "<facts>\n" + facts + "\n</facts>\n\n<graph>\n" + describe(graph) + "</graph>\n\n"
                + "This is a live hearing, so you have exactly one new submission, made after everything in the "
                + "graph. Classify only this one. It may be a main point or a response, whichever it really is; "
                + "your side does not need a main point in this turn.\n" + id + " (" + side() + "): " + text
                + "\n\nYour submissions and the ids each may respond to:\n" + id + ": "
                + String.join(", ", targets) + "\n";
        Map<String, List<String>> result = new LinkedHashMap<>();
        if (!applyLinks(linker.apply(message), allowed, result).isEmpty()) {
            applyLinks(linker.apply(message + "\nYour previous answer gave more than " + MAX_LINK_TARGETS
                    + " targets, which is not a real link. Give only the one or two arguments it directly answers, "
                    + "or decision targets only."), allowed, result);
        }
        return result.getOrDefault(id, fallback);
    }

    private static boolean hasMainPoint(Map<String, List<String>> links) {
        return links.values().stream()
                .anyMatch(targets -> !targets.isEmpty() && targets.stream().allMatch(QbafGraph::isDecision));
    }

    /**
     * מכניס ל-result את הקישורים התקינים. יעד שאינו ברשימה המותרת מושמט; החלטה לצד טענות מושמטת (תגובה
     * לא נוגעת ישירות בהחלטות). מחזיר את הטענות שקיבלו יותר מ-MAX_LINK_TARGETS יעדים — אלה לא נכנסות.
     * נקודה עיקרית יכולה לענות לשתי ההחלטות, ולכן המגבלה חלה רק על טענות.
     */
    private static Set<String> applyLinks(Links links, Map<String, Set<String>> allowed,
                                          Map<String, List<String>> result) {
        Set<String> rejected = new LinkedHashSet<>();
        if (links == null || links.links() == null) {
            return rejected;
        }
        for (Link link : links.links()) {
            if (link == null || !allowed.containsKey(link.argumentId()) || link.targets() == null) {
                continue;
            }
            Set<String> targets = new LinkedHashSet<>();
            for (String target : link.targets()) {
                if (target != null && allowed.get(link.argumentId()).contains(target.strip())) {
                    targets.add(target.strip());
                }
            }
            if (targets.stream().anyMatch(t -> !QbafGraph.isDecision(t))) {
                targets.removeIf(QbafGraph::isDecision);
            }
            if (targets.size() > MAX_LINK_TARGETS) {
                rejected.add(link.argumentId());
            } else if (!targets.isEmpty()) {
                result.put(link.argumentId(), List.copyOf(targets));
            }
        }
        return rejected;
    }

    /** מתאם לממשק הכללי של Agent: legalCase עם facts. history לא בשימוש — הסוכן רואה את הגרף. */
    @Override
    public Map<String, Object> respond(Map<String, Object> legalCase, List<Map<String, Object>> history) {
        List<Draft> drafts = argue(String.valueOf(legalCase.get("facts")), LegalCase.emptyGraph(), 1,
                DEFAULT_MAX_ARGUMENTS);
        return Map.of("side", side(), "arguments", drafts);
    }
}
