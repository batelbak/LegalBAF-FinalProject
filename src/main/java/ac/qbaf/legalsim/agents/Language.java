package ac.qbaf.legalsim.agents;

/** השפה שהמשתמש בחר לטיעונים ולנימוקים. ההוראות מתווספות להודעה של הסוכן או של השופט. */
public enum Language {
    ENGLISH("en", "English"), HEBREW("he", "Hebrew");

    private final String code;
    private final String label;

    Language(String code, String label) {
        this.code = code;
        this.label = label;
    }

    /** לפי הקוד שהפרונטאנד שולח: en או he. ריק: אנגלית. */
    public static Language fromCode(String code) {
        if (code == null || code.isBlank()) {
            return ENGLISH;
        }
        for (Language language : values()) {
            if (language.code.equals(code)) {
                return language;
            }
        }
        throw new IllegalArgumentException("language must be en or he, got " + code);
    }

    public String code() {
        return code;
    }

    public String label() {
        return label;
    }

    public String forParty() {
        return "The language of this hearing is " + label + ". Write the text of every argument in clear, formal legal "
                + label + ", whatever language the facts or earlier arguments are in. Keep ids such as V, NV, A1 and G1 "
                + "exactly as given.";
    }

    public String forJudge() {
        return "The language of this hearing is " + label + ". Write every rationale in clear, formal legal " + label
                + ". Keep argument ids and category ids exactly as given, in English. The language an argument is "
                + "written in must not affect its strength.";
    }
}
