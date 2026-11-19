package ac.qbaf.legalsim.qbaf;

import ac.qbaf.legalsim.data.LegalCase;
import ac.qbaf.legalsim.qbaf.QbafGraph.Relation;
import ac.qbaf.legalsim.qbaf.QbafSemantics.Ruling;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * הסמנטיקות מול הדוגמאות שבמאמר (docs/Baroni-Rago-Toni-2019-...pdf) ומול עקרונות Balance ו-Monotonicity.
 */
class QbafSemanticsTest {
    private static final double DELTA = 1e-9;

    private static QbafGraph graph() {
        return LegalCase.emptyGraph();
    }

    private static void add(QbafGraph g, String id, String side, String target, Relation relation, double tau) {
        g.addArgument(id, id, side, target, relation);
        g.score(id, ArgumentCategory.OTHER, tau);
    }

    /** איור 7 במאמר: R⁻(a) = {b, c}, R⁺(a) = {d, e}. כאן a היא קודקוד ההחלטה V (τ = 0.5). */
    private static QbafGraph figure7(double b, double c, double d, double e) {
        QbafGraph g = graph();
        add(g, "b", "government", QbafGraph.VIOLATION, Relation.ATTACK, b);
        add(g, "c", "government", QbafGraph.VIOLATION, Relation.ATTACK, c);
        add(g, "d", "applicant", QbafGraph.VIOLATION, Relation.SUPPORT, d);
        add(g, "e", "applicant", QbafGraph.VIOLATION, Relation.SUPPORT, e);
        return g;
    }

    @Test
    void dfQuadReproducesThePaperExample() {
        // "the DF-QuAD algorithm gives σ(a) = 0.425" עבור τ(b)=1, τ(c)=0.2, τ(d)=0.7, τ(e)=0.5
        Ruling ruling = new QbafSemantics().rule(figure7(1.0, 0.2, 0.7, 0.5));

        assertEquals(0.425, ruling.violationStrength(), DELTA);
        assertEquals(LegalCase.NO_VIOLATION, ruling.leading());
    }

    @Test
    void eulerReproducesThePaperExample() {
        // "σ(a) = 0.425 < τ(a)" עבור τ(b)=0.1, τ(c)=0.9, τ(d)=0.2, τ(e)=0.3 (מעוגל במאמר)
        Ruling ruling = new QbafSemantics(new EulerSemantics()).rule(figure7(0.1, 0.9, 0.2, 0.3));

        assertEquals(0.425, ruling.violationStrength(), 0.001);
        assertEquals(LegalCase.NO_VIOLATION, ruling.leading());
    }

    @Test
    void quadReproducesThePaperExamples() {
        QbafSemantics quad = new QbafSemantics(new QuadSemantics());

        // QuAD (2015), הדוגמה הרצה: BS(A1)=0.5, C1=0.7 תוקף, P1=0.9 תומך → SF(A1) = g(0.5, 0.15, 0.95) = 0.55
        QbafGraph a1 = graph();
        add(a1, "C1", "government", QbafGraph.VIOLATION, Relation.ATTACK, 0.7);
        add(a1, "P1", "applicant", QbafGraph.VIOLATION, Relation.SUPPORT, 0.9);
        assertEquals(0.55, quad.rule(a1).violationStrength(), DELTA);

        // BS(A2)=0.5 עם תוקף יחיד C2=0.4 ובלי תומכים → SF(A2) = 0.3
        QbafGraph a2 = graph();
        add(a2, "C2", "government", QbafGraph.VIOLATION, Relation.ATTACK, 0.4);
        assertEquals(0.3, quad.rule(a2).violationStrength(), DELTA);

        // QuAD סעיף 5: a מותקף ע"י b; b מותקף ע"י c ונתמך ע"י d; כל ציוני הבסיס 1 → SF(b) = SF(a) = 0.5
        QbafGraph baf = graph();
        add(baf, "a", "applicant", QbafGraph.VIOLATION, Relation.SUPPORT, 1.0);
        add(baf, "b", "government", "a", Relation.ATTACK, 1.0);
        add(baf, "c", "applicant", "b", Relation.ATTACK, 1.0);
        add(baf, "d", "government", "b", Relation.SUPPORT, 1.0);
        assertEquals(0.5, quad.rule(baf).strengths().get("b"), DELTA);
        assertEquals(0.5, quad.rule(baf).strengths().get("a"), DELTA);
    }

    @Test
    void quadIsNotBalancedButDfQuadIs() {
        // IJAR 2019 אחרי Proposition 36: R⁻(a) = {b, c}, R⁺(a) = {d, e}, כל ציוני הבסיס 1.
        // QuAD נותנת σ(a) = 0.5 אף שהתוקפים והתומכים שקולים; DF-QuAD משאירה σ(a) = τ(a) = 1
        QbafGraph g = graph();
        add(g, "a", "applicant", QbafGraph.VIOLATION, Relation.SUPPORT, 1.0);
        add(g, "b", "government", "a", Relation.ATTACK, 1.0);
        add(g, "c", "government", "a", Relation.ATTACK, 1.0);
        add(g, "d", "applicant", "a", Relation.SUPPORT, 1.0);
        add(g, "e", "applicant", "a", Relation.SUPPORT, 1.0);

        java.util.Map<String, Double> quad = new QuadSemantics().strengths(g);
        java.util.Map<String, Double> dfQuad = new DfQuadSemantics().strengths(g);

        assertEquals(0.5, quad.get("a"), DELTA);
        assertEquals(1.0, dfQuad.get("a"), DELTA);
        assertTrue(Principles.balanceViolations(g, quad).stream().anyMatch(v -> v.startsWith("a:")));
        assertTrue(Principles.balanceViolations(g, dfQuad).isEmpty());
    }

    @Test
    void zeroStrengthArgumentsHaveNoEffectAndFullStrengthSaturates() {
        // QuAD סעיף 4.1: תוקף או תומך בעוצמה 0 "אפשר להתעלם ממנו"; תוקף בעוצמה 1 מרווה את ההתקפה
        for (GradualSemantics s : QbafSemantics.all()) {
            QbafGraph g = graph();
            add(g, "P1", "applicant", QbafGraph.VIOLATION, Relation.SUPPORT, 0.6);
            double before = s.strengths(g).get(QbafGraph.VIOLATION);
            add(g, "D1", "government", QbafGraph.VIOLATION, Relation.ATTACK, 0.0);
            assertEquals(before, s.strengths(g).get(QbafGraph.VIOLATION), DELTA, s.name());
        }
        QbafGraph g = graph();
        add(g, "P1", "applicant", QbafGraph.VIOLATION, Relation.SUPPORT, 0.6);
        add(g, "D1", "government", "P1", Relation.ATTACK, 1.0);
        add(g, "D2", "government", "P1", Relation.ATTACK, 0.3);
        assertEquals(0.0, new DfQuadSemantics().strengths(g).get("P1"), DELTA);
    }

    @Test
    void semanticsIsSelectableAndAlternativesCoverAllThree() {
        assertEquals("DF-QuAD", QbafSemantics.byId(null).name());
        assertEquals("DF-QuAD", QbafSemantics.byId("nonsense").name());
        assertEquals("QuAD", QbafSemantics.byId("quad").name());
        assertEquals("Euler-based", QbafSemantics.byId(" Euler ").name());
        assertEquals("DF-QuAD", QbafSemantics.byId("DF_QUAD").name());

        java.util.Map<String, QbafSemantics.Alternative> alternatives =
                QbafSemantics.alternatives(figure7(1.0, 0.2, 0.7, 0.5));
        assertEquals(java.util.List.of("df-quad", "quad", "euler"), java.util.List.copyOf(alternatives.keySet()));
        assertEquals(0.425, alternatives.get("df-quad").violationStrength(), DELTA);
        assertEquals(LegalCase.NO_VIOLATION, alternatives.get("df-quad").leading());
    }

    @Test
    void unchallengedArgumentKeepsItsBaseScoreAndEmptyGraphIsUndecided() {
        // GP1 / Stability: בלי תוקפים ותומכים σ = τ
        QbafGraph g = graph();
        add(g, "P1", "applicant", QbafGraph.VIOLATION, Relation.SUPPORT, 0.6);
        Ruling ruling = new QbafSemantics().rule(g);

        assertEquals(0.6, ruling.strengths().get("P1"), DELTA);
        assertEquals(0.8, ruling.violationStrength(), DELTA);
        assertEquals(LegalCase.VIOLATION, ruling.leading());
        assertEquals(QbafSemantics.UNDECIDED, new QbafSemantics().rule(graph()).leading());
    }

    @Test
    void balancedAttackAndSupportLeaveTheClaimNeutral() {
        // Balance: תוקפים ותומכים שקולים → σ = τ, ולכן undecided
        QbafGraph g = graph();
        add(g, "P1", "applicant", QbafGraph.VIOLATION, Relation.SUPPORT, 0.7);
        add(g, "D1", "government", QbafGraph.VIOLATION, Relation.ATTACK, 0.7);

        for (GradualSemantics s : new GradualSemantics[]{new DfQuadSemantics(), new EulerSemantics()}) {
            Ruling ruling = new QbafSemantics(s).rule(g);
            assertEquals(0.5, ruling.violationStrength(), DELTA, s.name());
            assertEquals(QbafSemantics.UNDECIDED, ruling.leading(), s.name());
        }
    }

    @Test
    void aRebuttalWeakensTheArgumentItAttacksAndSoItsEffectOnTheClaim() {
        QbafGraph g = graph();
        add(g, "P1", "applicant", QbafGraph.VIOLATION, Relation.SUPPORT, 0.8);
        add(g, "D1", "government", QbafGraph.VIOLATION, Relation.ATTACK, 0.6);
        double before = new QbafSemantics().rule(g).violationStrength();

        // D2 תוקף את P1: P1 נחלש (0.8 − 0.8·0.9 = 0.08), ולכן V נחלשת
        add(g, "D2", "government", "P1", Relation.ATTACK, 0.9);
        Ruling after = new QbafSemantics().rule(g);

        assertEquals(0.08, after.strengths().get("P1"), DELTA);
        assertTrue(after.violationStrength() < before);
        assertEquals(LegalCase.NO_VIOLATION, after.leading());
        // וחיזוק של P1 מחזיר חלק מהכוח: A הוא תומך של P1
        add(g, "P2", "applicant", "P1", Relation.SUPPORT, 0.9);
        assertTrue(new QbafSemantics().rule(g).strengths().get("P1") > 0.08);
    }

    @Test
    void strongerAttackerNeverRaisesStrength() {
        // Monotonicity
        double previous = Double.MAX_VALUE;
        for (double tau = 0.0; tau <= 1.0; tau += 0.25) {
            QbafGraph g = graph();
            add(g, "P1", "applicant", QbafGraph.VIOLATION, Relation.SUPPORT, 0.6);
            add(g, "D1", "government", QbafGraph.VIOLATION, Relation.ATTACK, tau);
            double sigma = new QbafSemantics().rule(g).violationStrength();
            assertTrue(sigma <= previous + DELTA);
            previous = sigma;
        }
    }

    @Test
    void cannotDecideBeforeEveryArgumentIsScored() {
        QbafGraph g = graph();
        g.addArgument("P1", "p1", "applicant", QbafGraph.VIOLATION, Relation.SUPPORT);

        assertThrows(IllegalStateException.class, () -> new QbafSemantics().rule(g));
    }

    @Test
    void graphIsATreeOfEarlierNodes() {
        QbafGraph g = graph();
        g.addArgument("P1", "p1", "applicant", QbafGraph.VIOLATION, Relation.SUPPORT);
        g.addArgument("D1", "d1", "government", "P1", Relation.ATTACK);
        g.addArgument("P2", "p2", "applicant", "D1", Relation.ATTACK);

        assertEquals(3, g.depth("P2"));
        assertEquals(java.util.List.of("D1"), g.attackers("P1"));
        assertEquals(java.util.List.of("P1"), g.supporters(QbafGraph.VIOLATION));
        // היעד חייב להיות קיים כבר, ולכן אין מעגלים
        assertThrows(IllegalArgumentException.class,
                () -> g.addArgument("D2", "d2", "government", "P9", Relation.ATTACK));
        assertThrows(IllegalArgumentException.class,
                () -> g.addArgument("P1", "again", "applicant", QbafGraph.VIOLATION, Relation.SUPPORT));
        assertThrows(IllegalArgumentException.class, () -> g.score(QbafGraph.VIOLATION, ArgumentCategory.OTHER, 0.9));
        assertThrows(IllegalArgumentException.class, () -> g.score("P1", ArgumentCategory.OTHER, 1.2));
    }

    @Test
    void theVerdictIsTheDecisionWithTheHigherFinalStrength() {
        QbafGraph g = graph();
        assertEquals(List.of(QbafGraph.VIOLATION, QbafGraph.NO_VIOLATION),
                g.decisions().stream().map(QbafGraph.Argument::id).toList());
        // בלי טיעונים שתי ההחלטות ב-0.5: תיקו
        assertEquals(QbafSemantics.UNDECIDED, new QbafSemantics().rule(g).leading());

        // P1 תומך ב-V (0.6); D1 תומך ב-NV (0.8) ותוקף את V. σ(V) = 0.5 + 0.5·(0.6 − 0.8) → 0.4; σ(NV) = 0.9
        add(g, "P1", "applicant", QbafGraph.VIOLATION, Relation.SUPPORT, 0.6);
        g.addArgument("D1", "D1", "government", Map.of(QbafGraph.NO_VIOLATION, Relation.SUPPORT));
        g.addEdge("D1", QbafGraph.VIOLATION, Relation.ATTACK);
        g.score("D1", ArgumentCategory.OTHER, 0.8);
        Ruling ruling = new QbafSemantics().rule(g);

        assertEquals(0.5 - 0.5 * 0.2, ruling.violationStrength(), DELTA);
        assertEquals(0.5 + 0.5 * 0.8, ruling.noViolationStrength(), DELTA);
        assertEquals(LegalCase.NO_VIOLATION, ruling.leading());
        assertEquals(ruling.violationStrength() - ruling.noViolationStrength(), ruling.margin(), DELTA);

        // P2 של המבקש תוקף את NV (0.9) ומחליש אותו: תוקפים 0.9 מול תומכים 0.8 → σ(NV) = 0.5 − 0.5·0.1 = 0.45
        add(g, "P2", "applicant", QbafGraph.NO_VIOLATION, Relation.ATTACK, 0.9);
        Ruling after = new QbafSemantics().rule(g);
        assertEquals(0.5 - 0.5 * 0.1, after.noViolationStrength(), DELTA);
        assertEquals(LegalCase.NO_VIOLATION, after.leading());
        assertTrue(after.noViolationStrength() < ruling.noViolationStrength());
    }

    @Test
    void decisionNodesHaveNoOutgoingEdgesAndCannotBeMerged() {
        QbafGraph g = graph();
        add(g, "P1", "applicant", QbafGraph.VIOLATION, Relation.SUPPORT, 0.5);
        assertTrue(!g.canAddEdge(QbafGraph.VIOLATION, QbafGraph.NO_VIOLATION));
        assertTrue(!g.canAddEdge(QbafGraph.NO_VIOLATION, "P1"));
        assertTrue(g.merge("P1", QbafGraph.VIOLATION).isEmpty());
        assertEquals("applicant", QbafGraph.sideOf(QbafGraph.VIOLATION));
        assertEquals(QbafGraph.NO_VIOLATION, QbafGraph.decisionOf("government"));
    }
}
