package ac.qbaf.legalsim.llm;

/** המודל הופסק לריצה הנוכחית (ראו ModelGuard). מה שכבר נשמר נשאר. */
public final class ModelStoppedException extends IllegalStateException {
    public ModelStoppedException(String model, String reason) {
        super("Stopped using " + model + " in this run: " + reason);
    }
}
