package ac.qbaf.legalsim.qbaf;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * שיקול משפטי במבחן של בית הדין לסעיף 10: התערבות, קבועה בחוק, מטרה לגיטימית, נחיצות בחברה דמוקרטית.
 * הרשימה נטענת מ-article10-factors.json, שגם כלי הפייתון קוראים. המזהים זהים לאלה של data/model-score/checklist.json.
 * stage: interference / lawfulness / aim / necessity / none. category: הקטגוריה הרחבה שהשיקול שייך אליה.
 */
public record LegalFactor(String id, String stage, String label, String about, ArgumentCategory category) {
    private static final Map<String, LegalFactor> ALL = load();

    public static List<LegalFactor> all() {
        return List.copyOf(ALL.values());
    }

    public static LegalFactor fromId(String id) {
        LegalFactor factor = id == null ? null : ALL.get(id.strip());
        if (factor == null) {
            throw new IllegalArgumentException("Unknown legal factor: " + id);
        }
        return factor;
    }

    private static Map<String, LegalFactor> load() {
        try (InputStream in = LegalFactor.class.getResourceAsStream("/article10-factors.json")) {
            if (in == null) {
                throw new IOException("Missing resource article10-factors.json");
            }
            List<JsonNode> nodes = new ArrayList<>();
            new ObjectMapper().readTree(in).get("factors").forEach(nodes::add);
            Map<String, LegalFactor> factors = new LinkedHashMap<>();
            for (JsonNode n : nodes) {
                factors.put(n.get("id").asText(), new LegalFactor(n.get("id").asText(), n.get("stage").asText(),
                        n.get("label").asText(), n.get("about").asText(),
                        ArgumentCategory.fromId(n.get("category").asText())));
            }
            return Collections.unmodifiableMap(factors);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
