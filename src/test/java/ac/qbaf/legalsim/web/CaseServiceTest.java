package ac.qbaf.legalsim.web;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CaseServiceTest {
    @Test
    void readsTheCaseIdFromAHudocLink() {
        assertEquals("001-127395", CaseService.caseIdFrom("https://hudoc.echr.coe.int/eng#{%22itemid%22:[%22001-127395%22]}"));
        assertEquals("001-59207", CaseService.caseIdFrom("https://hudoc.echr.coe.int/eng#{\"itemid\":[\"001-59207\"]}"));
        assertEquals("001-164453", CaseService.caseIdFrom("  001-164453 "));
    }

    @Test
    void rejectsTextWithoutACaseId() {
        assertThrows(IllegalArgumentException.class, () -> CaseService.caseIdFrom("https://hudoc.echr.coe.int/eng"));
        assertThrows(IllegalArgumentException.class, () -> CaseService.caseIdFrom(null));
    }
}
