package ac.qbaf.legalsim.simulation;

import ac.qbaf.legalsim.agents.JudgeAgent.ScoredArgument;
import ac.qbaf.legalsim.agents.LegalPoints;
import ac.qbaf.legalsim.data.LegalCase;
import ac.qbaf.legalsim.qbaf.QbafGraph;
import ac.qbaf.legalsim.report.GraphReport;
import ac.qbaf.legalsim.simulation.TrialSimulation.Result;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * שמירה של תוצאות הסימולציה, כדי לנתח בלי לשלם שוב על קריאות ל-API.
 * התיקייה היא תיקיית התוצאות של המודל (Llm.resultsDir), למשל data או data/local/ollama-gemma4-12b.
 * &lt;results&gt;/simulations/&lt;id&gt;.json — התמליל, האירועים, ציר הזמן, ההערכות וההשוואה.
 * &lt;results&gt;/simulations/graphs/&lt;id&gt;.html — הגרף הסופי, באותה תצוגה של data/graphs.
 */
public final class SimulationStore {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    private final Path resultsDir;

    public SimulationStore(Path resultsDir) {
        this.resultsDir = resultsDir;
    }

    public Path resultPath(String caseId) {
        return resultsDir.resolve("simulations").resolve(caseId + ".json");
    }

    public Optional<Result> load(String caseId) throws IOException {
        Path path = resultPath(caseId);
        if (!Files.exists(path)) {
            return Optional.empty();
        }
        return Optional.of(JSON.readValue(path.toFile(), Result.class));
    }

    /** כותב את התוצאה ואת דף הגרף. מחזיר את נתיב ה-HTML. */
    public Path save(Result result) throws IOException {
        Path path = resultPath(result.caseId());
        Files.createDirectories(path.getParent());
        write(path, result);
        return GraphReport.write(path.getParent().resolve("graphs"), result.graph());
    }

    /** דרך קובץ זמני: ריצה שנעצרת באמצע לא משאירה קובץ חתוך, שהריצה הבאה הייתה מנסה להשתמש בו. */
    private static void write(Path path, Object value) throws IOException {
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        JSON.writeValue(temporary.toFile(), value);
        Files.move(temporary, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    /** ההערכה השמורה של השופט על הטענות האמיתיות. null אם התיק עוד לא הוערך. */
    public List<ScoredArgument> recordedAssessment(String caseId) throws IOException {
        Path path = assessmentPath(caseId);
        if (!Files.exists(path)) {
            return null;
        }
        return JSON.readValue(path.toFile(), new TypeReference<>() {
        });
    }

    public Path assessmentPath(String caseId) {
        return resultsDir.resolve("assessments").resolve(caseId + ".json");
    }

    public void saveAssessment(String caseId, List<ScoredArgument> assessment) throws IOException {
        Path path = assessmentPath(caseId);
        Files.createDirectories(path.getParent());
        write(path, assessment);
    }

    /**
     * המבנה של הטענות האמיתיות: מזהה טענה → הקודקודים שהיא עונה להם (C ו/או טענות קודמות).
     * null אם הסוכנים עוד לא קישרו את התיק — אז כל טענה מצביעה על C.
     */
    public Map<String, List<String>> structure(String caseId) throws IOException {
        Path path = structurePath(caseId);
        if (!Files.exists(path)) {
            return null;
        }
        return JSON.readValue(path.toFile(), new TypeReference<LinkedHashMap<String, List<String>>>() {
        });
    }

    public void saveStructure(String caseId, Map<String, List<String>> structure) throws IOException {
        Path path = structurePath(caseId);
        Files.createDirectories(path.getParent());
        write(path, structure);
    }

    /** הקישורים השמורים מכל ערבוב, או null. מהם אפשר לבנות את המבנה מחדש בלי לקרוא למודל. */
    public List<Map<String, List<String>>> linkVotes(String caseId) throws IOException {
        Path path = resultsDir.resolve("link-votes").resolve(caseId + ".json");
        if (!Files.exists(path)) {
            return null;
        }
        return JSON.readValue(path.toFile(), new TypeReference<List<Map<String, List<String>>>>() {
        });
    }

    /** הקישורים מכל ערבוב, לפני הרוב: link-votes/&lt;id&gt;.json. */
    public void saveLinkVotes(String caseId, List<Map<String, List<String>>> votes) throws IOException {
        Path path = resultsDir.resolve("link-votes").resolve(caseId + ".json");
        Files.createDirectories(path.getParent());
        write(path, votes);
    }

    /** מה השופט כתב לעצמו לפני הציונים: thinking/&lt;id&gt;.json, רשימה עם פריט לכל ניסיון. בלי חשיבה לא נשמר כלום. */
    public void saveThoughts(String caseId, List<String> thoughts) throws IOException {
        if (thoughts.stream().allMatch(String::isBlank)) {
            return;
        }
        Path path = resultsDir.resolve("thinking").resolve(caseId + ".json");
        Files.createDirectories(path.getParent());
        write(path, thoughts);
    }

    public void savePoints(String caseId, LegalPoints.Grouping grouping) throws IOException {
        Path path = pointsPath(caseId);
        Files.createDirectories(path.getParent());
        write(path, grouping);
    }

    public boolean hasPoints(String caseId) {
        return Files.exists(pointsPath(caseId));
    }

    /**
     * התיק כפי שהריצה הזאת ראתה אותו: כל טענה היא נקודה משפטית אחת, לפי points/&lt;id&gt;.json. בריצות ישנות אין
     * קובץ כזה, והמזהים בתוצאות שלהן הם של הטענות כפי שנחתכו — ולכן התיק חוזר כמו שהוא.
     */
    public LegalCase withPoints(LegalCase legalCase) throws IOException {
        return hasPoints(legalCase.id())
                ? JSON.readValue(pointsPath(legalCase.id()).toFile(), LegalPoints.Grouping.class).apply(legalCase)
                : legalCase;
    }

    /** מקבץ את הטענות לנקודות בפעם הראשונה ושומר. תיק שכבר קושר בלי נקודות (ריצה ישנה) לא משתנה. */
    public LegalCase group(LegalCase legalCase, LegalPoints grouper) throws IOException {
        if (!hasPoints(legalCase.id()) && structure(legalCase.id()) == null
                && recordedAssessment(legalCase.id()) == null) {
            savePoints(legalCase.id(), grouper.group(legalCase));
        }
        return withPoints(legalCase);
    }

    private Path pointsPath(String caseId) {
        return resultsDir.resolve("points").resolve(caseId + ".json");
    }

    private Path structurePath(String caseId) {
        return resultsDir.resolve("structures").resolve(caseId + ".json");
    }

    /** גרף הטענות האמיתיות עם ציוני השופט השמורים, להשוואה. null אם אין הערכה. */
    public QbafGraph recordedGraph(LegalCase legalCase) throws IOException {
        List<ScoredArgument> assessment = recordedAssessment(legalCase.id());
        if (assessment == null) {
            return null;
        }
        return RecordedHearing.weighedGraph(withPoints(legalCase), assessment, structure(legalCase.id()));
    }
}
