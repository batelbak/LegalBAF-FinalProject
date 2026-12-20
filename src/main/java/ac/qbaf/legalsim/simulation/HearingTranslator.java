package ac.qbaf.legalsim.simulation;

import ac.qbaf.legalsim.agents.Language;
import ac.qbaf.legalsim.llm.Llm;
import ac.qbaf.legalsim.simulation.RecordedHearing.Presented;
import ac.qbaf.legalsim.simulation.RecordedHearing.Pruned;
import ac.qbaf.legalsim.simulation.RecordedHearing.Weighed;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Function;

/**
 * תרגום של דיון שמור (פונקציונליות 1): טענות פסק הדין ונימוקי השופט. רק הטקסט מתורגם; הציונים, הקשתות
 * וההכרעה לא משתנים. התרגום נשמר ב-translations/&lt;תיק&gt;.&lt;שפה&gt;.json (טקסט מקור → תרגום), ולכן
 * כל טקסט מתורגם פעם אחת בלבד.
 */
public class HearingTranslator {
    public record Item(
            @JsonPropertyDescription("The id exactly as given, e.g. T3")
            String id,
            @JsonPropertyDescription("The translated text")
            String text) {
    }

    public record Translation(List<Item> items) {
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PROMPT = """
            You translate legal texts from proceedings before the European Court of Human Rights. Translate each \
            item fully and faithfully into clear, formal legal %s. Do not add, omit, soften or summarise anything. \
            Keep argument ids such as A1 or G3 and case names as they are. Return exactly one item for every id.""";
    /** כמה טקסטים בקריאה אחת: קטן מספיק כדי שהתשובה לא תיחתך, והקריאות רצות במקביל. */
    private static final int BATCH = 12;

    private final Path dir;
    private final Function<String, Translation> llm;

    /** dir: תיקיית התוצאות של המודל. llm == null: המודל האמיתי. */
    public HearingTranslator(Path dir, Function<String, Translation> llm) {
        this.dir = dir.resolve("translations");
        this.llm = llm;
    }

    /**
     * cachedOnly: בלי לקרוא למודל (מצב הדגמה); טקסט שעוד לא תורגם נשאר במקור.
     */
    public synchronized List<Object> translate(String caseId, List<Object> events, Language language,
                                               boolean cachedOnly) throws IOException {
        if (language == Language.ENGLISH) {
            return events;
        }
        Path file = dir.resolve(caseId + "." + language.code() + ".json");
        Map<String, String> known = Files.exists(file)
                ? JSON.readValue(Files.readString(file), new TypeReference<LinkedHashMap<String, String>>() {
                }) : new LinkedHashMap<>();
        Set<String> missing = new LinkedHashSet<>();
        for (Object event : events) {
            String text = textOf(event);
            if (text != null && !text.isBlank() && !known.containsKey(text)) {
                missing.add(text);
            }
        }
        if (!missing.isEmpty() && !cachedOnly) {
            if (llm == null && !Llm.available()) {
                throw new IllegalStateException("Translating this case needs the model (" + Llm.model()
                        + "), which is not running. Switch the language to English to open it.");
            }
            known.putAll(ask(List.copyOf(missing), language));
            Files.createDirectories(dir);
            Files.writeString(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(known));
        }
        return events.stream().map(event -> withText(event, known)).toList();
    }

    private Map<String, String> ask(List<String> texts, Language language) {
        Function<String, Translation> call = llm != null ? llm : message -> Llm.structured(
                PROMPT.formatted(language.label()), message, Translation.class, Llm.PRECISE);
        List<CompletableFuture<Map<String, String>>> batches = new ArrayList<>();
        for (int from = 0; from < texts.size(); from += BATCH) {
            List<String> batch = texts.subList(from, Math.min(from + BATCH, texts.size()));
            batches.add(CompletableFuture.supplyAsync(() -> askBatch(batch, call)));
        }
        Map<String, String> result = new LinkedHashMap<>();
        try {
            batches.forEach(b -> result.putAll(b.join()));
        } catch (CompletionException e) {
            throw e.getCause() instanceof RuntimeException cause ? cause : e;
        }
        return result;
    }

    private static Map<String, String> askBatch(List<String> batch, Function<String, Translation> call) {
        StringBuilder message = new StringBuilder();
        for (int i = 0; i < batch.size(); i++) {
            message.append('T').append(i + 1).append(": ").append(batch.get(i)).append("\n\n");
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Item item : call.apply(message.toString()).items()) {
            for (int i = 0; i < batch.size(); i++) {
                if (("T" + (i + 1)).equals(item.id()) && item.text() != null && !item.text().isBlank()) {
                    result.put(batch.get(i), item.text().strip());
                }
            }
        }
        if (result.size() < batch.size()) {
            throw new IllegalStateException("The translation came back incomplete. Please try again.");
        }
        return result;
    }

    private static String textOf(Object event) {
        return event instanceof Presented p ? p.text() : event instanceof Weighed w ? w.rationale()
                : event instanceof Pruned d ? d.rationale() : null;
    }

    private static Object withText(Object event, Map<String, String> known) {
        String text = textOf(event);
        if (text == null || !known.containsKey(text)) {
            return event;
        }
        String t = known.get(text);
        if (event instanceof Presented p) {
            return new Presented(p.type(), p.round(), p.agent(), p.side(), p.argumentId(), t, p.edges());
        }
        if (event instanceof Weighed w) {
            return new Weighed(w.type(), w.round(), w.argumentId(), w.category(), w.strength(), w.baseScore(), t,
                    w.strengths(), w.violationStrength(), w.noViolationStrength(), w.leading());
        }
        Pruned d = (Pruned) event;
        return new Pruned(d.type(), d.round(), d.argumentId(), d.duplicateOf(), t, d.edges(), d.strengths(),
                d.violationStrength(), d.noViolationStrength(), d.leading());
    }
}
