package ac.qbaf.legalsim.simulation;

import ac.qbaf.legalsim.agents.DefenseAgent;
import ac.qbaf.legalsim.agents.JudgeAgent;
import ac.qbaf.legalsim.agents.JudgeAgent.PartyArgument;
import ac.qbaf.legalsim.agents.JudgeAgent.ScoredArgument;
import ac.qbaf.legalsim.agents.Language;
import ac.qbaf.legalsim.agents.PartyAgent;
import ac.qbaf.legalsim.agents.PartyAgent.Draft;
import ac.qbaf.legalsim.agents.ProsecutorAgent;
import ac.qbaf.legalsim.data.LegalCase;
import ac.qbaf.legalsim.qbaf.QbafGraph;
import ac.qbaf.legalsim.qbaf.QbafGraph.Edge;
import ac.qbaf.legalsim.qbaf.QbafSemantics;
import ac.qbaf.legalsim.qbaf.QbafSemantics.Ruling;
import ac.qbaf.legalsim.simulation.RecordedHearing.Linked;
import ac.qbaf.legalsim.simulation.RecordedHearing.Presented;
import ac.qbaf.legalsim.simulation.RecordedHearing.Pruned;
import ac.qbaf.legalsim.simulation.RecordedHearing.Weighed;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * פונקציונליות 3: דיון אינטראקטיבי. המשתמש טוען בשם צד אחד, וסוכן הצד השני משיב לו אחרי כל טיעון.
 * <p>
 * המשתמש תמיד מדבר ראשון, בכל צד שבחר, והסוכן היריב רק מגיב. סבב = טיעון של המשתמש והתשובה עליו.
 * בכל מהלך (argue): הסוכן של הצד של המשתמש מכניס את הטיעון שלו לגרף (למה הוא עונה), השופט שוקל אותו,
 * הסוכן היריב משיב, והשופט שוקל את התשובה. ההכרעה מחושבת מחדש אחרי כל צעד. השופט לא מוסיף טיעונים.
 * <p>
 * האירועים באותו פורמט של RecordedHearing. מהלך שנכשל באמצע (שגיאת מודל) לא משנה את הדיון, ואפשר לשלוח שוב.
 */
public final class InteractiveHearing {
    /** מקסימום פריטים בתשובה אחת של הסוכן היריב: פחות מבסימולציה, כדי שהמשתמש יוכל לענות. */
    static final int MAX_REPLIES = 2;
    /** מקסימום טיעונים של המשתמש בדיון אחד. */
    public static final int MAX_USER_ARGUMENTS = 25;
    /**
     * מתי תשובה של היריב מתחברת גם להכרעה: רק כשיש בה סיבה נפרדת לפי סעיף 10(2). אחרת היא משפיעה על ההכרעה
     * רק דרך הטיעון שהיא עונה לו, ואותו נימוק לא נספר פעמיים.
     */
    static final String LINK_RULE = """
            How to choose the targets of each argument. An argument answers one of two things:
            (a) an argument of the other side: target that argument;
            (b) the decision itself, that is, whether the interference with freedom of expression was \
            justified under Article 10(2): whether it was prescribed by law, whether it pursued a legitimate \
            aim, and whether it was necessary in a democratic society. Target the decision (V or NV).
            Target both an argument and a decision only if the argument makes two separate points: one that \
            answers the other side's argument, and another that is a new reason under Article 10(2).
            Test: imagine the other side's argument does not exist. If your argument still gives a reason on \
            one of those three questions, it also targets the decision. If not, it targets the other side's \
            argument only.
            When an argument targets both, its text states the separate reason as its own sentence, opening \
            with "In addition" (in Hebrew: "בנוסף").""";
    /** הערך של agent באירוע present כשהטיעון הוא של המשתמש. */
    public static final String USER = "user";

    /** נקודת מפנה: אחרי הטיעון הזה ההכרעה המובילה התהפכה מ-from אל to. margin: σ(V) − σ(NV) אחריו. */
    public record TippingPoint(int round, String argumentId, String from, String to, double margin) {
    }

    /** מצב הדיון. כל מהלך עובד על עותק, ורק מהלך שהצליח מחליף את המצב. */
    private static final class State {
        private QbafGraph graph = LegalCase.emptyGraph();
        private final Map<String, String> pruned = new LinkedHashMap<>();
        private final Map<String, Integer> raised = new HashMap<>();
        private final List<TippingPoint> tippingPoints = new ArrayList<>();
        private int round = 1;
        private String lastLead;

        private State copy() {
            State copy = new State();
            copy.graph = graph.copy();
            copy.pruned.putAll(pruned);
            copy.raised.putAll(raised);
            copy.tippingPoints.addAll(tippingPoints);
            copy.round = round;
            copy.lastLead = lastLead;
            return copy;
        }
    }

    private final LegalCase legalCase;
    private final PartyAgent own;
    private final PartyAgent opponent;
    private final JudgeAgent judge;
    private final Language language;
    private State state = new State();
    private boolean closed;

    /** userSide: applicant או government. language: השפה של תשובות הסוכן ונימוקי השופט. */
    public InteractiveHearing(LegalCase legalCase, String userSide, ProsecutorAgent prosecutor, DefenseAgent defense,
                              JudgeAgent judge, Language language) {
        this.language = language;
        this.legalCase = legalCase;
        this.judge = judge;
        if (prosecutor.side().equals(userSide)) {
            this.own = prosecutor;
            this.opponent = defense;
        } else if (defense.side().equals(userSide)) {
            this.own = defense;
            this.opponent = prosecutor;
        } else {
            throw new IllegalArgumentException("side must be applicant or government, got " + userSide);
        }
    }

    /** טיעון של המשתמש, והתשובה של הסוכן היריב. מחזיר את האירועים של המהלך הזה בלבד. */
    public synchronized List<Object> argue(String text) {
        requireOpen();
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Enter an argument");
        }
        if (state.raised.getOrDefault(own.side(), 0) >= MAX_USER_ARGUMENTS) {
            throw new IllegalArgumentException("At most " + MAX_USER_ARGUMENTS
                    + " arguments in one hearing. Close the hearing to get the decision.");
        }
        State next = state.copy();
        List<Object> events = new ArrayList<>();
        String facts = legalCase.facts();
        String claim = text.strip();

        String id = nextId(next, own);
        List<String> targets = own.linkArgument(facts, next.graph, id, claim);
        List<Edge> edges = own.present(next.graph, id, claim, targets);
        events.add(new Presented("present", next.round, USER, own.side(), id, claim, edges));

        // שתי הקריאות תלויות רק בגרף שאחרי הטיעון של המשתמש, ולכן רצות במקביל והתשובה מגיעה מהר יותר
        int round = next.round;
        QbafGraph seen = next.graph.copy();
        CompletableFuture<List<Draft>> reply = CompletableFuture.supplyAsync(
                () -> opponent.argue(facts, seen, round, MAX_REPLIES, language.forParty() + "\n\n" + LINK_RULE));
        weigh(next, List.of(new PartyArgument(id, own.side(), claim)), events);

        enter(next, join(reply), events);
        next.round++;
        state = next;
        return events;
    }

    /** סוגר את הדיון ומחזיר את ההכרעה. אם לתיק יש פסק דין אמיתי, הוא מצורף להשוואה. */
    public synchronized List<Object> close() {
        requireOpen();
        if (state.graph.partyArguments().isEmpty()) {
            throw new IllegalArgumentException("Enter at least one argument before closing the hearing");
        }
        closed = true;
        return List.of(RecordedHearing.verdict(judge, state.graph, legalCase));
    }

    /** הטיעונים שהפכו את ההכרעה המובילה עד עכשיו, לפי הסדר. */
    public synchronized List<TippingPoint> tippingPoints() {
        return List.copyOf(state.tippingPoints);
    }

    private void requireOpen() {
        if (closed) {
            throw new IllegalArgumentException("The hearing is closed");
        }
    }

    /** מכניס את המהלך של הסוכן היריב: טיעונים חדשים ושימושים חוזרים, ואז השופט שוקל את החדשים. */
    private void enter(State s, List<Draft> drafts, List<Object> events) {
        List<PartyArgument> fresh = new ArrayList<>();
        for (Draft draft : drafts) {
            // בזמן שהסוכן ניסח, השופט אולי מיזג את הטיעון שהוא עונה לו אל טיעון קודם
            Set<String> targets = new LinkedHashSet<>();
            draft.targets().forEach(t -> targets.add(RecordedHearing.resolve(t, s.pruned)));
            if (draft.isReuse()) {
                List<Edge> added = opponent.reuse(s.graph, draft.reuse(), List.copyOf(targets));
                if (!added.isEmpty()) {
                    Ruling ruling = rule(s, draft.reuse());
                    events.add(new Linked("link", s.round, opponent.role(), opponent.side(), draft.reuse(), added,
                            ruling.strengths(), ruling.violationStrength(), ruling.noViolationStrength(),
                            ruling.leading()));
                }
            } else {
                String id = nextId(s, opponent);
                List<Edge> edges = opponent.present(s.graph, id, draft.text(), List.copyOf(targets));
                events.add(new Presented("present", s.round, opponent.role(), opponent.side(), id, draft.text(),
                        edges));
                fresh.add(new PartyArgument(id, opponent.side(), draft.text()));
            }
        }
        weigh(s, fresh, events);
    }

    private void weigh(State s, List<PartyArgument> fresh, List<Object> events) {
        if (fresh.isEmpty()) {
            return;
        }
        for (ScoredArgument scored : judge.assess(legalCase.facts(), fresh, s.graph,
                language.forJudge())) {
            String id = scored.argument().id();
            String original = RecordedHearing.resolve(scored.duplicateOf(), s.pruned);
            Optional<List<Edge>> moved = original == null ? Optional.empty() : s.graph.merge(id, original);
            if (moved.isPresent()) {
                s.pruned.put(id, original);
                Ruling ruling = rule(s, id);
                events.add(new Pruned("prune", s.round, id, original, scored.rationale(), moved.get(),
                        ruling.strengths(), ruling.violationStrength(), ruling.noViolationStrength(),
                        ruling.leading()));
            } else {
                judge.score(s.graph, scored.withoutDuplicate(), Map.of());
                Ruling ruling = rule(s, id);
                events.add(new Weighed("weigh", s.round, id, scored.category().id(), scored.strength(),
                        s.graph.argument(id).baseScore(), scored.rationale(), ruling.strengths(),
                        ruling.violationStrength(), ruling.noViolationStrength(), ruling.leading()));
            }
        }
    }

    /** ההכרעה על הטיעונים שכבר נשקלו, ורישום נקודת מפנה אם המוביל התחלף בעקבות argumentId. */
    private Ruling rule(State s, String argumentId) {
        Ruling ruling = judge.decide(s.graph.scoredSubgraph());
        if (!QbafSemantics.UNDECIDED.equals(ruling.leading())) {
            if (s.lastLead != null && !s.lastLead.equals(ruling.leading())) {
                s.tippingPoints.add(new TippingPoint(s.round, argumentId, s.lastLead, ruling.leading(),
                        ruling.margin()));
            }
            s.lastLead = ruling.leading();
        }
        return ruling;
    }

    private static String nextId(State s, PartyAgent agent) {
        return agent.argumentId(s.raised.merge(agent.side(), 1, Integer::sum) - 1);
    }

    private static <T> T join(CompletableFuture<T> future) {
        try {
            return future.join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw e;
        }
    }
}
