package ac.qbaf.legalsim.web;

import ac.qbaf.legalsim.agents.DefenseAgent;
import ac.qbaf.legalsim.agents.JudgeAgent;
import ac.qbaf.legalsim.agents.JudgeAgent.ScoredArgument;
import ac.qbaf.legalsim.agents.Language;
import ac.qbaf.legalsim.agents.LegalPoints;
import ac.qbaf.legalsim.agents.ProsecutorAgent;
import ac.qbaf.legalsim.agents.PartyAgent;
import ac.qbaf.legalsim.data.CaseLoader;
import ac.qbaf.legalsim.data.JudgmentSource;
import ac.qbaf.legalsim.qbaf.QbafGraph;
import ac.qbaf.legalsim.demo.DemoEngine;
import ac.qbaf.legalsim.data.LegalCase;
import ac.qbaf.legalsim.llm.Llm;
import ac.qbaf.legalsim.simulation.HearingTranslator;
import ac.qbaf.legalsim.simulation.InteractiveHearing;
import ac.qbaf.legalsim.simulation.LitigationStrategy;
import ac.qbaf.legalsim.simulation.RecordedHearing;
import ac.qbaf.legalsim.simulation.SimulationStore;
import ac.qbaf.legalsim.simulation.TippingPointAnalyzer;
import ac.qbaf.legalsim.simulation.TrialSimulation;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * הלוגיקה שמאחורי ה-API. התיקים ב-data/cases; תיק חדש נטען מ-HUDOC (importCase) ונשמר שם, וכך נשאר ברשימה.
 * ההערכות והסימולציות נקראות מתיקיית התוצאות של המודל הנוכחי (Llm.resultsDir), ותיק שעוד לא נותח מנותח
 * בפעם הראשונה שפותחים אותו (analyze).
 * הסימולציה האדברסרית קוראת למודל השפה ושומרת את התוצאה שם.
 * פעולות שעוד לא מומשו (אסטרטגיה, נקודות מפנה) זורקות UnsupportedOperationException,
 * וה-API מחזיר עליהן 501.
 */
public class CaseService {
    public record CaseSummary(String id, String title, String outcome, boolean assessed) {
    }

    public record CaseDetails(String id, String title, String facts, String outcome,
                              int applicantArguments, int governmentArguments, boolean assessed) {
    }

    /** תיק או הערכה שלא נמצאו ב-data. */
    public static class NotFoundException extends RuntimeException {
        public NotFoundException(String message) {
            super(message);
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Path dataDir;
    private final Path resultsDir;
    private final CaseLoader loader;
    private final SimulationStore simulations;
    private final Supplier<TrialSimulation> simulation;

    public CaseService(Path dataDir) {
        this(dataDir, Llm.resultsDir(dataDir), TrialSimulation::new,
                new CaseLoader(dataDir, new JudgmentSource()::fetchText, null));
    }

    /** simulation: יוצר את הסימולציה. בטסטים זו סימולציה עם סוכנים מזויפים, ואין הורדה של תיקים. */
    public CaseService(Path dataDir, Path resultsDir, Supplier<TrialSimulation> simulation) {
        this(dataDir, resultsDir, simulation, new CaseLoader(dataDir,
                id -> {
                    throw new IOException("This server does not download judgments");
                },
                (id, text) -> {
                    throw new IllegalStateException("This server does not extract judgments");
                }));
    }

    /** loader: טוען תיקים מ-data/cases, ותיק חסר מוריד ומחלץ (CaseLoader). */
    public CaseService(Path dataDir, Path resultsDir, Supplier<TrialSimulation> simulation, CaseLoader loader) {
        this.dataDir = dataDir;
        this.resultsDir = resultsDir;
        this.simulations = new SimulationStore(resultsDir);
        this.simulation = simulation;
        this.loader = loader;
    }

    /** מזהה HUDOC, למשל 001-127395. */
    private static final java.util.regex.Pattern CASE_ID = java.util.regex.Pattern.compile("\\b(\\d{3}-\\d{3,})\\b");

    /**
     * המזהה מתוך כתובת HUDOC, למשל https://hudoc.echr.coe.int/eng#{"itemid":["001-127395"]} (גם כשהיא מקודדת,
     * %22), או המזהה עצמו.
     */
    static String caseIdFrom(String urlOrId) {
        if (urlOrId == null) {
            throw new IllegalArgumentException("Paste a HUDOC link or a case id");
        }
        String decoded = java.net.URLDecoder.decode(urlOrId.replace("+", "%2B"), java.nio.charset.StandardCharsets.UTF_8);
        java.util.regex.Matcher m = CASE_ID.matcher(decoded);
        if (!m.find()) {
            throw new IllegalArgumentException("No case id (such as 001-127395) in: " + urlOrId.strip());
        }
        return m.group(1);
    }

    /**
     * טוען תיק מ-HUDOC לפי הקישור: מוריד את פסק הדין, וסוכן מחלץ ממנו את העובדות, טענות הצדדים וההכרעה.
     * התיק נשמר ב-data/cases ונשאר ברשימה. תיק שכבר נטען מוחזר מיד.
     */
    public CaseSummary importCase(String urlOrId) {
        String id = caseIdFrom(urlOrId);
        if (!Files.exists(dataDir.resolve("cases").resolve(id + ".json")) && !Llm.available()) {
            throw new IllegalStateException("Loading a new case needs the model (" + Llm.model()
                    + "), which is not running.");
        }
        LegalCase legalCase;
        try {
            legalCase = loader.load(id);
        } catch (IllegalStateException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            throw new IllegalStateException("Could not load " + id + ": " + cause.getMessage()
                    + ". The judgment may not be available, or it may not be an Article 10 judgment.");
        }
        return new CaseSummary(id, legalCase.title(), legalCase.outcome(), isAssessed(id));
    }

    /** התיקים שב-data/cases, התיקים של שלב א' קודם. */
    public List<CaseSummary> list() throws IOException {
        Path dir = dataDir.resolve("cases");
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        List<String> ids;
        try (Stream<Path> files = Files.list(dir)) {
            ids = files.map(p -> p.getFileName().toString())
                    .filter(name -> name.endsWith(".json"))
                    .map(name -> name.substring(0, name.length() - ".json".length()))
                    .sorted(Comparator.comparingInt(CaseService::sampleOrder).thenComparing(id -> id))
                    .toList();
        }
        List<CaseSummary> cases = new ArrayList<>();
        for (String id : ids) {
            LegalCase legalCase = load(id);
            cases.add(new CaseSummary(id, legalCase.title(), legalCase.outcome(), isAssessed(id)));
        }
        return cases;
    }

    public CaseDetails details(String caseId) {
        LegalCase legalCase = load(caseId);
        return new CaseDetails(legalCase.id(), legalCase.title(), legalCase.facts(), legalCase.outcome(),
                legalCase.applicantSubmissions().size(), legalCase.governmentSubmissions().size(),
                isAssessed(caseId));
    }

    /** מצב א' כדיון: הסוכנים מכניסים את הטענות האמיתיות והשופט שוקל לפי ההערכה השמורה שלו. */
    public List<Object> hearing(String caseId) throws IOException {
        return hearing(caseId, false);
    }

    /** הדיון של מצב א' בשפה שנבחרה. התרגום לעברית נעשה פעם אחת ונשמר; הציונים זהים בשתי השפות. */
    public List<Object> hearing(String caseId, boolean demo, Language language) throws IOException {
        return new HearingTranslator(resultsDir, null).translate(caseId, hearing(caseId, demo), language, demo);
    }

    /** demo: מבנה וציונים מזויפים (DemoEngine), בלי מודל ובלי קבצים. */
    public List<Object> hearing(String caseId, boolean demo) throws IOException {
        LegalCase legalCase = load(caseId);
        if (demo) {
            return new DemoEngine(caseId).hearing(legalCase);
        }
        if (!isAssessed(caseId)) {
            analyze(legalCase);
        }
        List<ScoredArgument> assessment = simulations.recordedAssessment(caseId);
        return RecordedHearing.replay(simulations.withPoints(legalCase), assessment, simulations.structure(caseId));
    }

    /**
     * ניתוח ראשון של תיק: המשפטים מקובצים לנקודות, הסוכנים מקשרים את הטענות מפסק הדין (מי עונה למי) והשופט קובע ציון בסיס לכל טענה.
     * נשמר בתיקיית התוצאות של המודל, כך שבפעם הבאה התיק נפתח מיד. כמו RealGraphRun.
     */
    private synchronized void analyze(LegalCase original) throws IOException {
        if (isAssessed(original.id())) {
            return;
        }
        if (!Llm.available()) {
            throw new NotFoundException(original.id() + " has not been analysed with " + Llm.model()
                    + " yet, and the model is not running. Start it, or switch the engine to \"Demo data (no model)\".");
        }
        LegalCase legalCase = simulations.group(original, new LegalPoints());
        Map<String, List<String>> structure = simulations.structure(legalCase.id());
        if (structure == null) {
            List<PartyAgent.Submission> order = RecordedHearing.order(legalCase);
            structure = new java.util.LinkedHashMap<>();
            structure.putAll(new ProsecutorAgent().linkSubmissions(legalCase.facts(), order));
            structure.putAll(new DefenseAgent().linkSubmissions(legalCase.facts(), order));
            structure = RecordedHearing.newStructure(order, structure);
            simulations.saveStructure(legalCase.id(), structure);
        }
        QbafGraph graph = RecordedHearing.graph(legalCase, structure);
        simulations.saveAssessment(legalCase.id(),
                new JudgeAgent().assess(legalCase.facts(), JudgeAgent.argumentsIn(graph), graph));
    }

    /** מקסימום טיעונים לכל צד, ואורך מקסימלי של טיעון, בתיק שהמשתמש מכניס. */
    static final int MAX_USER_ARGUMENTS = 25;
    static final int MAX_ARGUMENT_LENGTH = 2000;

    /** מזהה התיק של הטיעונים שהמשתמש מכניס (פונקציונליות 2). הוא לא קשור לשום תיק ב-data/cases. */
    static final String USER_CASE_ID = "user";
    /** מה שהשופט והסוכנים מקבלים כשהמשתמש לא תיאר את העובדות. */
    static final String NO_FACTS = "No facts were provided. Assess each argument on its own terms, under the general "
            + "principles of the Court's Article 10 case-law on freedom of expression.";

    /**
     * פונקציונליות 2: הטיעונים של המשתמש לשני הצדדים, באותו תהליך כמו הטענות מפסק הדין — הסוכנים מקשרים (מי
     * תומך במי ומי תוקף את מי), השופט שוקל, והגרף מכריע. לא קשור לשום תיק: העובדות (אופציונליות) הן מה שהמשתמש
     * כתב, ואין הכרעה אמיתית להשוות אליה. לא נשמר.
     * demo: קישור וציונים מזויפים (DemoEngine), בלי מודל.
     */
    public List<Object> userHearing(String facts, List<String> applicant, List<String> government, boolean demo,
                                    Language language) {
        List<String> a = clean(applicant, "applicant");
        List<String> g = clean(government, "Government");
        if (a.isEmpty() && g.isEmpty()) {
            throw new IllegalArgumentException("Enter at least one argument");
        }
        LegalCase legalCase = userCase(facts, NO_FACTS, a, g);
        if (demo) {
            return new DemoEngine(USER_CASE_ID).hearing(legalCase);
        }
        if (!Llm.available()) {
            throw new IllegalStateException("The model (" + Llm.model() + ") is not running. "
                    + "Start it, or switch the engine to \"Demo data (no model)\".");
        }
        return RecordedHearing.fromSubmissions(legalCase, new ProsecutorAgent(), new DefenseAgent(), new JudgeAgent(),
                        language)
                .events();
    }

    /** מה שהסוכן היריב והשופט מקבלים בדיון אינטראקטיבי כשהמשתמש לא תיאר את המקרה. */
    static final String NO_FACTS_LIVE = "No facts were provided: counsel is preparing for a hearing and is testing "
            + "arguments. Treat the factual statements in the arguments as the only known facts of the case. Do not "
            + "invent facts; answer on the law, on the weaknesses of the argument itself, and, where it matters, by "
            + "pointing out which fact is missing or unproven. Assess each argument under the general principles of "
            + "the Court's Article 10 case-law on freedom of expression.";

    /** מקסימום דיונים אינטראקטיביים פתוחים בזיכרון; מעבר לזה הישן ביותר נמחק. */
    private static final int MAX_LIVE_HEARINGS = 50;

    private final Map<String, InteractiveHearing> liveHearings = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<>() {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, InteractiveHearing> eldest) {
                    return size() > MAX_LIVE_HEARINGS;
                }
            });

    /**
     * תשובה לכל פעולה בדיון אינטראקטיבי: רק האירועים החדשים, ונקודות המפנה עד עכשיו.
     */
    public record LiveUpdate(String hearingId, List<Object> events,
                             List<InteractiveHearing.TippingPoint> tippingPoints) {
    }

    /**
     * פונקציונליות 3: כלי הכנה לדיון, לא קשור לשום תיק. המשתמש טוען בשם side כל טיעון שירצה, והסוכן של הצד
     * השני משיב. facts (אופציונלי): תיאור המקרה של המשתמש.
     * הדיון נשמר בזיכרון בלבד. demo: סוכנים ושופט מזויפים, בלי מודל.
     */
    public LiveUpdate openInteractive(String facts, String side, boolean demo, Language language) {
        LegalCase legalCase = userCase(facts, NO_FACTS_LIVE, List.of(), List.of());
        if (!demo && !Llm.available()) {
            throw new IllegalStateException("The model (" + Llm.model() + ") is not running. "
                    + "Start it, or switch the engine to \"Demo data (no model)\".");
        }
        InteractiveHearing hearing = demo ? new DemoEngine(USER_CASE_ID).interactive(legalCase, side)
                : new InteractiveHearing(legalCase, side, new ProsecutorAgent(), new DefenseAgent(),
                new JudgeAgent(), language);
        String id = java.util.UUID.randomUUID().toString();
        liveHearings.put(id, hearing);
        return new LiveUpdate(id, List.of(), List.of());
    }

    /** טיעון של המשתמש בדיון פתוח, והתשובה של הסוכן היריב. */
    public LiveUpdate argueInteractive(String hearingId, String text) {
        InteractiveHearing hearing = liveHearing(hearingId);
        if (text.strip().length() > MAX_ARGUMENT_LENGTH) {
            throw new IllegalArgumentException("Each argument may be at most " + MAX_ARGUMENT_LENGTH + " characters");
        }
        List<Object> events = hearing.argue(text);
        return new LiveUpdate(hearingId, events, hearing.tippingPoints());
    }

    /** סוגר את הדיון: ההכרעה ונקודות המפנה. */
    public LiveUpdate closeInteractive(String hearingId) {
        InteractiveHearing hearing = liveHearing(hearingId);
        LiveUpdate update = new LiveUpdate(hearingId, hearing.close(), hearing.tippingPoints());
        liveHearings.remove(hearingId);
        return update;
    }

    private InteractiveHearing liveHearing(String hearingId) {
        InteractiveHearing hearing = liveHearings.get(hearingId);
        if (hearing == null) {
            throw new NotFoundException("This hearing is no longer open on the server. Reset and begin a new one.");
        }
        return hearing;
    }

    /** "תיק" של המשתמש: העובדות שכתב, או noFacts אם לא כתב. אין פסק דין אמיתי להשוות אליו. */
    private static LegalCase userCase(String facts, String noFacts, List<String> applicant, List<String> government) {
        String text = facts == null || facts.isBlank() ? noFacts : facts.strip();
        if (text.length() > 20_000) {
            throw new IllegalArgumentException("The facts may be at most 20,000 characters");
        }
        return new LegalCase(USER_CASE_ID, "Your arguments", text, applicant, government, true, null);
    }

    private static List<String> clean(List<String> arguments, String side) {
        List<String> kept = arguments == null ? List.of()
                : arguments.stream().filter(t -> t != null && !t.isBlank()).map(String::strip).toList();
        if (kept.size() > MAX_USER_ARGUMENTS) {
            throw new IllegalArgumentException("At most " + MAX_USER_ARGUMENTS + " arguments for the " + side);
        }
        if (kept.stream().anyMatch(t -> t.length() > MAX_ARGUMENT_LENGTH)) {
            throw new IllegalArgumentException("Each argument may be at most " + MAX_ARGUMENT_LENGTH + " characters");
        }
        return kept;
    }

    /**
     * הסימולציה האדברסרית. סימולציה שמורה עם אותו מספר סבבים מוחזרת בלי קריאות ל-API, אלא אם fresh.
     * ריצה חדשה נשמרת ב-data/simulations.
     */
    public TrialSimulation.Result simulate(String caseId, int rounds, boolean fresh) throws IOException {
        return simulate(caseId, rounds, fresh, false);
    }

    /** demo: סוכנים ושופט מזויפים (DemoEngine). התוצאה לא נשמרת ולא נקראת מהשמורות. */
    public TrialSimulation.Result simulate(String caseId, int rounds, boolean fresh, boolean demo) throws IOException {
        LegalCase legalCase = load(caseId);
        if (demo) {
            DemoEngine engine = new DemoEngine(caseId);
            return engine.simulation().run(legalCase, rounds, PartyAgent.DEFAULT_MAX_ARGUMENTS,
                    engine.recordedGraph(legalCase));
        }
        if (!fresh) {
            Optional<TrialSimulation.Result> saved = simulations.load(caseId);
            if (saved.isPresent() && saved.get().rounds() == rounds) {
                return saved.get();
            }
        }
        TrialSimulation.Result result = simulation.get().run(legalCase, rounds, PartyAgent.DEFAULT_MAX_ARGUMENTS,
                simulations.recordedGraph(legalCase));
        simulations.save(result);
        return result;
    }

    public List<Map<String, Object>> counterArguments(String caseId, String claim) {
        return new LitigationStrategy().counterarguments(claim, asMap(load(caseId)));
    }

    public Map<String, Object> tippingPoints(String caseId) {
        return new TippingPointAnalyzer().analyze(asMap(load(caseId)), List.of());
    }

    private LegalCase load(String caseId) {
        if (!caseId.matches("[0-9]{3}-[0-9]+") || !Files.exists(dataDir.resolve("cases").resolve(caseId + ".json"))) {
            throw new NotFoundException("Unknown case: " + caseId);
        }
        return loader.load(caseId);
    }

    private boolean isAssessed(String caseId) {
        return Files.exists(assessmentPath(caseId));
    }

    private Path assessmentPath(String caseId) {
        return resultsDir.resolve("assessments").resolve(caseId + ".json");
    }

    private static Map<String, Object> asMap(LegalCase legalCase) {
        return JSON.convertValue(legalCase, new TypeReference<>() {
        });
    }

    private static int sampleOrder(String id) {
        int index = CaseLoader.SAMPLE_IDS.indexOf(id);
        return index < 0 ? Integer.MAX_VALUE : index;
    }
}
