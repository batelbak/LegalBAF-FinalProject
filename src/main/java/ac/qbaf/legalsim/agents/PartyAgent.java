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
 *   <li><b>יעדים</b>: כל טיעון עונה לקודקוד אחד <i>או יותר</i> שכבר קיימים — השורש של הצד (V או NV)
 *   ו/או טיעונים קודמים (למשל "הטיעון הזה דוחה גם את D2 וגם את D4").</li>
 *   <li><b>שימוש חוזר</b>: במקום לנסח מחדש טיעון שכבר העלה, הסוכן יכול לכוון טיעון קיים שלו אל קודקודים נוספים.
 *   אותו טיעון נשאר קודקוד אחד עם כמה קשתות, כמו P1 באיור 3 של QuAD.</li>
 * </ul>
 * הסוכן בוחר אם הטיעון עונה לשורש. היחס של כל קשת נגזר מהצדדים, כדי שהגרף יישאר עקבי:
 * אל השורש של הצד — תמיכה; אל טיעון של הצד השני — התקפה; אל טיעון של אותו צד — תמיכה.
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
                    + "claim that there has been a violation) and/or ids of earlier arguments such as P2 or D1")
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
     * מקסימום טענות אחרות שטענה אמיתית יכולה לענות להן, בלי לספור את קודקודי ההחלטה. יותר מזה הוא כמעט תמיד
     * העתקה של רשימת היעדים המותרים ולא קישור אמיתי, ולכן נדחה. בסימולציות אין הגבלה, אבל אף טיעון שם לא כוון
     * בבת אחת אל יותר משלושה טיעונים, כך שבפועל הכלל זהה.
     */
    public static final int MAX_LINK_TARGETS = 3;

    /**
     * על מי מהצד השני עונה טענה אמיתית, והאם היא עומדת בפני עצמה. במה היא נימוק בתוך הצד שלה היא שאלה נפרדת (Outline).
     * reason קודם, כדי שהמודל ינמק לפני שהוא בוחר.
     */
    public record Link(
            @JsonPropertyDescription("The id of one of your submissions, exactly as given")
            String argumentId,
            @JsonPropertyDescription("One or two short sentences, written before the other answers: what question the "
                    + "submission is about, and which submissions of the other side take the opposite position on it")
            String reason,
            @JsonPropertyDescription("The ids of the submissions of the OTHER side that this one contradicts or "
                    + "weakens, at most three. An empty list if there are none")
            List<String> answers,
            @JsonPropertyDescription("true if this submission would still be a reason for your side's position had the "
                    + "other side said nothing. false if it makes sense solely as a reply")
            boolean mainPoint) {

        /** יעדים ברשימה אחת: V הוא נקודה עיקרית, וכל השאר קודקודים אחרים. */
        public Link(String argumentId, List<String> targets) {
            this(argumentId, null, targets.stream().filter(t -> !QbafGraph.isDecision(t)).toList(),
                    targets.stream().anyMatch(QbafGraph::isDecision));
        }

        /** כל היעדים, השורש ראשון. */
        public List<String> targets() {
            List<String> all = new ArrayList<>();
            if (mainPoint) {
                all.add(QbafGraph.VIOLATION);
            }
            if (answers != null) {
                all.addAll(answers);
            }
            return all.stream().filter(t -> t != null && !t.isBlank()).map(String::strip).distinct().toList();
        }
    }

    /**
     * המקום של טענה בין הטענות של הצד שלה: נקודה ראשית, או נימוק לטענה אחרת. זאת שאלה נפרדת, בלי הצד השני:
     * כשהיא נשאלה יחד עם "למי הטענה עונה", ברוב התשובות המודל לא מצא אף נימוק, ובאחרות מצא כמעט בכולן.
     */
    public record Place(
            @JsonPropertyDescription("The id of one of the submissions, exactly as given")
            String argumentId,
            @JsonPropertyDescription("One short sentence, written before under: which conclusion the submission helps "
                    + "to prove, and whether another submission states that conclusion")
            String reason,
            @JsonPropertyDescription("The id of the submission that states that conclusion. An empty string if this "
                    + "submission is a heading itself")
            String under) {
    }

    public record Outline(List<Place> places) {
    }

    public record Links(List<Link> links) {
    }

    /** טענה בסדר שבו הוצגה בדיון, לצורך קישור. */
    public record Submission(String id, String side, String text) {
    }

    private final Function<String, Move> llm;
    private final Function<String, Links> linker;
    private final Function<String, Outline> outliner;

    protected PartyAgent() {
        this.llm = message -> Llm.structured(systemPrompt(), message, Move.class, Llm.CREATIVE);
        this.linker = message -> Llm.structured(linkingPrompt(), message, Links.class, Llm.PRECISE);
        this.outliner = message -> Llm.structured(outlinePrompt(), message, Outline.class, Llm.PRECISE);
    }

    /** llm מזויף לטסטים. בלי linker, linkSubmissions מקשר הכול ישירות אל השורש. */
    protected PartyAgent(Function<String, Move> llm) {
        this(llm, null);
    }

    protected PartyAgent(Function<String, Move> llm, Function<String, Links> linker) {
        this(llm, linker, null);
    }

    /** בלי outliner, אף טענה לא מסומנת כנימוק לטענה אחרת של הצד. */
    protected PartyAgent(Function<String, Move> llm, Function<String, Links> linker,
                         Function<String, Outline> outliner) {
        this.llm = llm;
        this.linker = linker;
        this.outliner = outliner;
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
     * היחס שנגזר מהצדדים: אל השורש של הצד שלו תמיכה (כשיש רק V, הממשלה תוקפת אותו);
     * אל טיעון של אותו צד תמיכה, אל טיעון של הצד השני התקפה.
     */
    public Relation relationTo(QbafGraph graph, String target) {
        QbafGraph.Argument node = graph.argument(target);
        String owner = node.isDecision() ? QbafGraph.sideOf(target) : node.side();
        return side().equals(owner) ? Relation.SUPPORT : Relation.ATTACK;
    }

    /** מכניס טיעון חדש לגרף עם קשת אל כל אחד מהיעדים, בלי ציון. V או NV הם השורש של הצד. מחזיר את הקשתות שנוספו. */
    public List<Edge> present(QbafGraph graph, String argumentId, String text, List<String> targets) {
        Map<String, Relation> relations = new LinkedHashMap<>();
        for (String target : graph.ownRoot(side(), targets)) {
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
        for (String target : graph.ownRoot(side(), targets)) {
            if (graph.canAddEdge(argumentId, target)) {
                Relation relation = relationTo(graph, target);
                graph.addEdge(argumentId, target, relation);
                added.add(new Edge(argumentId, target, relation));
            }
        }
        return added;
    }

    /** מצב א' בלי מבנה: כל הטענות האמיתיות של הצד ישירות אל השורש. מחזיר את המזהים. */
    public List<String> presentSubmissions(QbafGraph graph, LegalCase legalCase) {
        List<String> submissions = submissionsOf(legalCase);
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < submissions.size(); i++) {
            String id = argumentId(i);
            present(graph, id, submissions.get(i), QbafGraph.VIOLATION);
            ids.add(id);
        }
        return ids;
    }

    @Override
    public String systemPrompt() {
        return brief() + """

                The hearing is an argumentation graph.""" + " " + roots() + """
                 Every argument responds to one or more earlier nodes, given as its targets:
                """ + targetRules() + """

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
                  a main point: a reason for your side's position (targets %s);
                  a rebuttal: it attacks a specific argument of the other side;
                  a reinforcement: it supports one of your own arguments with a NEW, independent reason \
                (a further fact, authority or principle), typically when that argument has been attacked.
                  Choose whichever the case calls for, and choose the targets the argument really answers.
                - A reinforcement is not a repetition: restating or rephrasing the same reason is forbidden, \
                adding a new reason for the same conclusion is not.
                - Never repeat or rephrase an argument already made by either side. If one of YOUR earlier \
                arguments already answers a newer node, do not restate it: add an item with reuse set to that \
                argument's id and targets set to the further nodes it answers. It may attack an argument that \
                attacks it.
                - Do not assign weights or predict the outcome: the judge alone weighs the arguments."""
                .formatted(DEFAULT_MAX_ARGUMENTS, root());
    }

    /** השורש כמו שהוא מוצג לסוכן של הצד: שלו, או V כשיש רק שורש אחד. */
    private String root() {
        return LegalCase.twoRoots() ? QbafGraph.decisionOf(side()) : QbafGraph.VIOLATION;
    }

    private static String roots() {
        return LegalCase.twoRoots()
                ? "At its top are two decisions, V: \"there has been a violation of Article 10\", and NV: \"there has been no "
                + "violation of Article 10\". The applicant argues for V and the Government for NV. An "
                + "argument never targets the other side's decision."
                : "At its root is one claim, V: \"there has been a violation of Article 10\". The applicant argues for it and "
                + "the Government against it.";
    }

    /** למה טיעון יכול לענות. אותו נוסח בדיוק בסימולציה ובקישור של הטענות האמיתיות, כדי ששני הגרפים יהיו ברי השוואה. */
    private String targetRules() {
        return """
                - It supports an argument of your own side when it is a reason for it: when you could say "that \
                argument, because of this one". A reason, example, fact or detail behind a more general \
                argument of your side belongs under that argument. It then moves %1$s through the argument it \
                supports, and does not target %1$s as well.
                - It attacks an argument of the other side when it contradicts or weakens it. Two arguments that \
                take opposite positions on the same question answer each other, so each may attack the other.
                - It targets %1$s when it is a main point: it %2$s %1$s itself, and not only through another \
                argument.
                One argument may do several of these, e.g. support one of your arguments and attack both D2 and \
                D4. Chains form this way: P1 supports V, D1 attacks P1, D2 supports D1, P2 attacks D2.
                """.formatted(root(), QbafGraph.sideOf(root()).equals(side()) ? "supports" : "attacks");
    }

    String linkingPrompt() {
        return brief() + """

                The real written submissions of both parties are given, the other side's first and then yours. \
                They form an argumentation graph.""" + " " + roots() + """
                 Every submission has a place in the graph:
                """ + targetRules() + """

                Each side's submissions were written as a whole, so a submission may answer any submission of \
                the other side, wherever it appears in the list. How your own submissions support each other is \
                asked separately. For each of YOUR submissions answer two separate questions. The answer to one \
                does not limit the other:
                1. answers: which submissions of the OTHER side take the opposite position on the same question, \
                or lose force if this one is right? Go through the other side's submissions one by one. Give at \
                most three, the most direct first.
                2. mainPoint: would it still be a reason for your side's position even if the other side had said \
                nothing? Only a submission that makes sense solely as a reply (for example "dictionaries do not \
                list these words as insults", replying to "the words were insulting") gets false. A reason for another \
                of your own submissions gets true.
                Sharing a topic with another submission is not enough for a link: if one is right, the other must \
                be weaker. At least one of your submissions is a main point. Only the ids listed may be used. \
                In reason, go through both questions before answering them.""";
    }

    /** הסידור של הטענות של צד אחד: מה נקודה ראשית ומה נימוק. בלי הצד השני ובלי העובדות, כדי שזאת תהיה השאלה היחידה. */
    String outlinePrompt() {
        return brief() + """

                The written submissions of YOUR side are given, in no particular order. Arrange them as an \
                outline, the way counsel would structure a pleading: headings, and under each heading the \
                submissions that help to prove it.
                - A heading states a conclusion, such as "the interference was not necessary" or "the penalty was \
                disproportionate".
                - A submission goes under another one when you could say "the other is right, because of this one": \
                it gives a reason, example, fact or detail for it. For example, "the fine was the maximum allowed" \
                goes under "the penalty was disproportionate", and "the article was based on official records" goes \
                under "the applicant acted in good faith".
                - An outline may have several levels: a submission that is under a heading may have its own reasons \
                under it. Give the most specific submission that fits.
                - A submission is a heading itself when no other submission states the conclusion it helps to prove. \
                Two submissions on separate questions, such as whether there was a legal basis and whether the \
                penalty was fair, don't go under each other.
                - A submission that concedes a point to the other side is a heading, with nothing under it.
                - Two submissions are never under each other: the more general one is above.
                Give every submission exactly once, with the one submission it is under, or an empty string for a \
                heading.""";
    }

    /** תיאור הגרף לסוכנים ולשופט: כל קודקוד עם הצד שלו וכל הקשתות שלו. */
    public static String describe(QbafGraph graph) {
        StringBuilder out = new StringBuilder();
        for (QbafGraph.Argument decision : graph.decisions()) {
            out.append(decision.id()).append(graph.decisions().size() == 1 ? " (claim): " : " (decision): ").append(decision.text()).append('\n');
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
     * טיעון חדש — טקסט לא ריק ויעדים קיימים (בלי יעד תקין: השורש);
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
                    String id = target == null ? "" : target.strip();
                    if (QbafGraph.isDecision(id) || graph.contains(id)) {
                        targets.add(id);
                    }
                }
            }
            String reuse = draft.reuse() == null ? "" : draft.reuse().strip();
            boolean ownArgument = graph.contains(reuse) && side().equals(graph.argument(reuse).side());
            if (ownArgument) {
                List<String> open = graph.ownRoot(side(), targets).stream()
                        .filter(target -> graph.canAddEdge(reuse, target)).toList();
                if (!open.isEmpty()) {
                    valid.add(new Draft(graph.argument(reuse).text(), open, reuse));
                }
            } else if (draft.text() != null && !draft.text().isBlank()) {
                if (targets.isEmpty()) {
                    targets.add(QbafGraph.VIOLATION);
                }
                valid.add(new Draft(draft.text().strip(), withoutSecondRoute(graph, targets), null));
            }
        }
        return valid;
    }

    /** נימוק לטיעון של הצד פועל דרכו, ולכן לא עונה גם לשורש (QbafGraph). */
    private List<String> withoutSecondRoute(QbafGraph graph, Set<String> targets) {
        boolean reason = targets.stream().anyMatch(t -> !QbafGraph.isDecision(t) && side().equals(graph.argument(t).side()));
        return graph.ownRoot(side(), targets).stream().filter(t -> !reason || !QbafGraph.isDecision(t)).toList();
    }

    /**
     * מצב א': קובע לכל טענה אמיתית של הצד על מה היא עונה. order: כל הטענות של שני הצדדים. טענה יכולה לענות
     * על השורש או על כל טענה אחרת, גם כזאת שבאה אחריה: כל צד כתב את הטענות שלו כמכלול. את כללי
     * הגרף מחילים ואת סדר הכניסה קובעים אחר כך (RecordedHearing.newStructure ו-RecordedHearing.order).
     * <p>
     * כמו בסימולציה, טענה יכולה לענות גם לשורש וגם לטענות (עד MAX_LINK_TARGETS). תשובה עם יותר
     * מדי יעדים נשלחת למודל פעם נוספת, ואם היא עדיין לא תקינה — השורש. לכל צד חייבת להיות לפחות
     * טענה אחת שעונה לשורש: בלי קשת אליו הצד לא יכול להזיז את ההכרעה. בלי טענה כזאת נשאלים שוב,
     * ואם עדיין אין — הטענה הראשונה של הצד עונה גם לשורש.
     * מחזיר מזהה → יעדים לטענות של הצד הזה. בלי linker, או בלי אף יעד חוקי, היעד הוא השורש.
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
                .append(describe(LegalCase.emptyGraph()));
        List<String> all = new ArrayList<>(List.of(QbafGraph.VIOLATION));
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
                .append(": ").append(root()).append(", or any other id above\n"));

        Map<String, List<String>> result = new LinkedHashMap<>();
        List<String> fallback = List.of(QbafGraph.VIOLATION);
        allowed.keySet().forEach(id -> result.put(id, fallback));
        if (linker == null || allowed.isEmpty()) {
            return result;
        }
        Set<String> rejected = applyLinks(linker.apply(message.toString()), allowed, result);
        if (!rejected.isEmpty()) {
            message.append("\nYour previous answer gave ").append(rejected.stream().map(labels::get).collect(java.util.stream.Collectors.joining(", ")))
                    .append(" more than ").append(MAX_LINK_TARGETS).append(" submissions as targets, which is not a real link. ")
                    .append("Answer again: give each of them only the one or two ")
                    .append("submissions it directly answers, if any.");
            Map<String, List<String>> retried = new LinkedHashMap<>();
            applyLinks(linker.apply(message.toString()), allowed, retried);
            rejected.forEach(id -> {
                if (retried.containsKey(id)) {
                    result.put(id, retried.get(id));
                }
            });
        }
        if (!speaksToTheClaim(result)) {
            // צד בלי אף טענה שעונה לשורש לא יכול להזיז את השורש לכיוון שלו, ולכן שואלים שוב
            message.append("\nIn your answer no submission targets " + root() + ", so your side would present no case of its own. ")
                    .append("Answer again for all your submissions: mainPoint is true for those that would still ")
                    .append("be reasons for your side's position even had the other side said nothing.");
            Map<String, List<String>> retried = new LinkedHashMap<>();
            applyLinks(linker.apply(message.toString()), allowed, retried);
            if (speaksToTheClaim(retried)) {
                allowed.keySet().forEach(id -> result.put(id, retried.getOrDefault(id, fallback)));
            }
            if (!speaksToTheClaim(result)) {
                // אחרון: הטענה הראשונה של הצד, שבפסק הדין היא בדרך כלל עילת התלונה או ההגנה המרכזית
                List<String> first = new ArrayList<>(fallback);
                first.addAll(result.get(allowed.keySet().iterator().next()));
                result.put(allowed.keySet().iterator().next(), first);
            }
        }
        List<Submission> own = shuffled.stream().filter(submission -> submission.side().equals(side())).toList();
        underOwn(own, labels).forEach((id, heading) -> result.merge(id, List.of(heading), PartyAgent::join));
        return result;
    }

    private static List<String> join(List<String> a, List<String> b) {
        List<String> all = new ArrayList<>(a);
        all.addAll(b);
        return List.copyOf(all);
    }

    /** טענה → הטענה של אותו צד שהיא נימוק לה. labels: המזהה שהמודל רואה. נקודות ראשיות לא מופיעות. */
    private Map<String, String> underOwn(List<Submission> own, Map<String, String> labels) {
        Map<String, String> under = new LinkedHashMap<>();
        if (outliner == null || own.size() < 2) {
            return under;
        }
        Map<String, String> ids = new HashMap<>();
        StringBuilder message = new StringBuilder("<submissions>\n");
        for (Submission s : own) {
            ids.put(labels.get(s.id()), s.id());
            message.append(labels.get(s.id())).append(": ").append(s.text()).append('\n');
        }
        Outline outline = outliner.apply(message.append("</submissions>").toString());
        if (outline == null || outline.places() == null) {
            return under;
        }
        for (Place place : outline.places()) {
            String id = place == null || place.argumentId() == null ? null : ids.get(place.argumentId().strip());
            String heading = id == null || place.under() == null ? null : ids.get(place.under().strip());
            if (heading != null && !heading.equals(id)) {
                under.putIfAbsent(id, heading);
            }
        }
        return under;
    }

    /**
     * הקישורים שרוב הערבובים מסכימים עליהם. קישור בודד תלוי הרבה בסדר שבו המודל רואה את הטענות, ולכן קישור
     * שמופיע רק במיעוט הערבובים נחשב רעש. טענה שאין לה אף יעד שהרוב מסכים עליו עונה לשורש.
     * <p>
     * נימוק בתוך הצד: אם ברוב הערבובים הטענה היא נימוק למשהו, היא הולכת אל הטענה שנבחרה הכי הרבה פעמים. בתיקו
     * נבחרת זאת שיותר טענות אחרות הן נימוקים לה, כלומר הכללית יותר, ואם גם זה שווה אין קישור.
     */
    public static Map<String, List<String>> majority(List<Submission> order, List<Map<String, List<String>>> votes) {
        Map<String, String> side = new HashMap<>();
        order.forEach(s -> side.put(s.id(), s.side()));
        Map<String, Map<String, Integer>> own = new HashMap<>();
        Map<String, Integer> reasonsUnder = new HashMap<>();
        Map<String, List<String>> result = new LinkedHashMap<>();
        for (Submission s : order) {
            Map<String, Integer> count = new LinkedHashMap<>();
            for (Map<String, List<String>> vote : votes) {
                QbafGraph.oneRoot(vote.getOrDefault(s.id(), List.of())).forEach(t -> {
                    if (s.side().equals(side.get(t))) {
                        own.computeIfAbsent(s.id(), id -> new LinkedHashMap<>()).merge(t, 1, Integer::sum);
                        reasonsUnder.merge(t, 1, Integer::sum);
                    } else {
                        count.merge(t, 1, Integer::sum);
                    }
                });
            }
            result.put(s.id(), count.entrySet().stream().filter(e -> e.getValue() * 2 > votes.size())
                    .map(Map.Entry::getKey).toList());
        }
        own.forEach((id, headings) -> {
            if (headings.values().stream().mapToInt(Integer::intValue).sum() * 2 > votes.size()) {
                int most = java.util.Collections.max(headings.values());
                List<String> best = headings.keySet().stream().filter(t -> headings.get(t) == most).toList();
                int widest = best.stream().mapToInt(reasonsUnder::get).max().orElseThrow();
                List<String> general = best.stream().filter(t -> reasonsUnder.get(t) == widest).toList();
                if (general.size() == 1) {
                    result.merge(id, general, PartyAgent::join);
                }
            }
        });
        result.replaceAll((id, targets) -> targets.isEmpty() ? List.of(QbafGraph.VIOLATION) : targets);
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
                link.answers() == null ? null : link.answers().stream().map(original).toList(),
                link.mainPoint())).toList());
    }

    /**
     * דיון אינטראקטיבי: קובע על מה עונה טיעון חדש אחד של הצד הזה, שהמשתמש ניסח, מול הגרף עד עכשיו.
     * אותם כללים כמו ב-linkSubmissions: השורש ו/או עד MAX_LINK_TARGETS טיעונים.
     * בלי תשובה תקינה: השורש.
     */
    public List<String> linkArgument(String facts, QbafGraph graph, String id, String text) {
        List<String> fallback = List.of(QbafGraph.VIOLATION);
        if (linker == null) {
            return fallback;
        }
        Set<String> targets = new LinkedHashSet<>(fallback);
        graph.partyArguments().forEach(a -> targets.add(a.id()));
        Map<String, Set<String>> allowed = Map.of(id, targets);
        String message = "<facts>\n" + facts + "\n</facts>\n\n<graph>\n" + describe(graph) + "</graph>\n\n"
                + "This is a live hearing, so you have exactly one new submission, made after everything in the "
                + "graph. Link only this one. It does not have to target " + root() + " if it is solely a reply.\n" + id + " (" + side() + "): " + text
                + "\n\nYour submissions and the ids each may respond to:\n" + id + ": "
                + String.join(", ", graph.ownRoot(side(), targets)) + "\n";
        Map<String, List<String>> result = new LinkedHashMap<>();
        if (!applyLinks(linker.apply(message), allowed, result).isEmpty()) {
            applyLinks(linker.apply(message + "\nYour previous answer gave more than " + MAX_LINK_TARGETS
                    + " arguments as targets, which is not a real link. Give only the "
                    + "one or two arguments it directly answers, if any."), allowed, result);
        }
        List<Submission> own = new ArrayList<>(graph.partyArguments().stream().filter(a -> side().equals(a.side()))
                .map(a -> new Submission(a.id(), a.side(), a.text())).toList());
        own.add(new Submission(id, side(), text));
        Map<String, String> sameIds = new HashMap<>();
        own.forEach(s -> sameIds.put(s.id(), s.id()));
        String heading = underOwn(own, sameIds).get(id);
        List<String> links = result.getOrDefault(id, fallback);
        return heading == null ? links : join(links.stream().filter(t -> !QbafGraph.isDecision(t)).toList(), List.of(heading));
    }

    private static boolean speaksToTheClaim(Map<String, List<String>> links) {
        return links.values().stream().flatMap(List::stream).anyMatch(QbafGraph::isDecision);
    }

    /**
     * מכניס ל-result את הקישורים התקינים. יעד שאינו ברשימה המותרת מושמט. מחזיר את הטענות שקיבלו יותר
     * מ-MAX_LINK_TARGETS טענות כיעד — אלה לא נכנסות. השורש לא נספר במגבלה, ו-NV נחשב לשורש (QbafGraph.oneRoot).
     */
    private static Set<String> applyLinks(Links links, Map<String, Set<String>> allowed,
                                          Map<String, List<String>> result) {
        Set<String> rejected = new LinkedHashSet<>();
        if (links == null || links.links() == null) {
            return rejected;
        }
        for (Link link : links.links()) {
            if (link == null || !allowed.containsKey(link.argumentId())) {
                continue;
            }
            Set<String> targets = new LinkedHashSet<>();
            for (String target : QbafGraph.oneRoot(link.targets())) {
                if (allowed.get(link.argumentId()).contains(target)) {
                    targets.add(target);
                }
            }
            if (link.answers() != null && link.answers().stream().distinct().count() > MAX_LINK_TARGETS) {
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
