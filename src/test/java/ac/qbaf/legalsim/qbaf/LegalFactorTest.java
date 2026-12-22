package ac.qbaf.legalsim.qbaf;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LegalFactorTest {
    @Test
    void everyFactorBelongsToAStageOfTheTest() {
        assertEquals(19, LegalFactor.all().size());
        for (LegalFactor f : LegalFactor.all()) {
            assertTrue(Set.of("interference", "lawfulness", "aim", "necessity", "none").contains(f.stage()), f.id());
        }
        assertEquals("lawfulness", LegalFactor.fromId("legal_basis").stage());
        assertThrows(IllegalArgumentException.class, () -> LegalFactor.fromId("made_up"));
        assertThrows(IllegalArgumentException.class, () -> LegalFactor.fromId(null));
    }

    @Test
    void sharesItsIdsAndDescriptionsWithTheModelScoreChecklist() throws IOException {
        for (JsonNode issue : new ObjectMapper()
                .readTree(Path.of("data/model-score/checklist.json").toFile()).get("issues")) {
            LegalFactor f = LegalFactor.fromId(issue.get("id").asText());
            assertEquals(issue.get("category").asText(), f.category().id());
            if (!f.id().equals("other")) {
                assertEquals(issue.get("about").asText(), f.about());
            }
        }
    }
}
