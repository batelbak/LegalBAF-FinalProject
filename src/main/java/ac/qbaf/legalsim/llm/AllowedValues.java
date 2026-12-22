package ac.qbaf.legalsim.llm;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;
import java.util.function.Supplier;

/** הערכים היחידים ששדה טקסט יכול לקבל. נכנסים ל-JSON Schema כ-enum, ולכן המודל לא יכול להמציא ערך אחר. */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER})
public @interface AllowedValues {
    Class<? extends Supplier<List<String>>> value();
}
