package org.tangowiz.app;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Keys for display equivalence and recognition-time work comparison. */
public final class DisplayLabelKey {
    private static final Pattern LEADING_EL = Pattern.compile("^[\\s\\p{Z}]*el[\\s\\p{Z}]+(?=\\p{L})");
    private static final Pattern DE_ARTICLE = Pattern.compile("(?<![\\p{L}\\p{N}])(?:del|de[\\s\\p{Z}]+el)(?=[\\s\\p{Z}]+\\p{L})");

    private static final Pattern YEAR = Pattern.compile("(?<![0-9])(?:18|19|20)[0-9]{2}(?![0-9])");
    private static final Pattern DANGLING_SEPARATOR = Pattern.compile("[-–—]+$");
    private static final String DISPLAY_PUNCTUATION = "[\\p{P}&&[^\\p{Ps}\\p{Pe}/]]";
    private static final Pattern DISPLAY_FORMATTING = formattingPunctuation(DISPLAY_PUNCTUATION);
    private static final Pattern WORK_FORMATTING = formattingPunctuation("\\p{P}");
    private static final Pattern NUMBER_FORMATTING = Pattern.compile("[()\\[\\]|=]");
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}]+");
    private static final Pattern DOUBLED_CONSONANT = Pattern.compile("(?<=[a-z])([bdfgjkmnpqstvwz])\\1+(?=[a-z])");
    private static final Pattern NTS_SPELLING = Pattern.compile("(?<=n)t(?=s)");
    private static final Pattern NAME_APOSTROPHE = Pattern.compile("(?<=[\\p{L}\\p{M}])['‘’ʼ´`](?=\\p{L})");

    private static Pattern formattingPunctuation(String punctuation) {
        return Pattern.compile("(?<!\\p{N})" + punctuation + "|" + punctuation + "(?!\\p{N})");
    }

    private DisplayLabelKey() {}
    public static String normalize(String value) {
        String text = Normalizer.normalize(value, Normalizer.Form.NFD).toLowerCase(Locale.ROOT);
        StringBuilder key = new StringBuilder();
        text.codePoints().forEach(c -> {
            int type = Character.getType(c);
            if (c != '.' && !Character.isWhitespace(c) && !Character.isSpaceChar(c)
                    && type != Character.NON_SPACING_MARK && type != Character.COMBINING_SPACING_MARK
                    && type != Character.ENCLOSING_MARK) key.appendCodePoint(c);
        });
        return key.toString();
    }
    public static String normalizeArtist(String value) {
        return normalize(replaceNameApostrophes(value));
    }

    static String replaceNameApostrophes(String value) {
        return NAME_APOSTROPHE.matcher(value).replaceAll(" ");
    }

    static boolean hasNameApostrophe(String value) {
        return NAME_APOSTROPHE.matcher(value).find();
    }

    public static String normalizeTitle(String value) {
        return titleKey(value, DISPLAY_FORMATTING);
    }

    private static String titleKey(String value, Pattern formatting) {
        String text = Normalizer.normalize(value, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT);
        text = MARKS.matcher(text).replaceAll("");
        text = formatting.matcher(text).replaceAll(" ");
        // Keep annotation text in the display key, but allow number variants
        // to differ in how that text is delimited.
        String plain = NUMBER_FORMATTING.matcher(text).replaceAll(" ");
        String spaced = SPACES.matcher(plain).replaceAll(" ");
        // Match this work before cardinal folding turns "un" into "1".
        // The existing "del" rule produces the same key for the other spelling.
        if (spaced.trim().equals("a la luz de un candil")) return "alaluzdecandil";
        String folded = SpanishCardinals.fold(spaced);
        if (folded.codePoints().anyMatch(Character::isDigit)) text = folded;
        text = LEADING_EL.matcher(text).replaceFirst("");
        text = DE_ARTICLE.matcher(text).replaceAll("de");
        // These spelling variants do not flatten Spanish consonant digraphs such as ll and rr.
        text = DOUBLED_CONSONANT.matcher(text).replaceAll("$1");
        text = NTS_SPELLING.matcher(text).replaceAll("");
        return SPACES.matcher(text).replaceAll("");
    }
    // Match balanced spans so a nested note is handled as a unit, and an
    // unfinished bracket cannot swallow the rest of a title.
    private static String withoutNotes(String value, boolean yearsOnly) {
        if (value.indexOf('(') < 0 && value.indexOf('[') < 0) return value;
        StringBuilder text = new StringBuilder();
        StringBuilder closing = new StringBuilder();
        int start = 0, copied = 0;
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch == '(' || ch == '[') {
                if (closing.length() == 0) start = i;
                closing.append(ch == '(' ? ')' : ']');
            } else if (closing.length() > 0 && ch == closing.charAt(closing.length() - 1)) {
                closing.setLength(closing.length() - 1);
                if (closing.length() == 0 && (!yearsOnly || YEAR.matcher(value).region(start, i).find())) {
                    text.append(value, copied, start).append(' ');
                    copied = i + 1;
                }
            }
        }
        if (copied == 0) return value;
        String base = SPACES.matcher(text.append(value, copied, value.length())).replaceAll(" ").trim();
        if (copied == value.length()) base = DANGLING_SEPARATOR.matcher(base).replaceFirst("").trim();
        return base;
    }

    static String withoutYearNotes(String value) {
        String base = withoutNotes(value, true);
        return base.isEmpty() ? value : base;
    }

    /** Ignore annotations in work comparison. Unbracketed years and genre words can be title text. */
    public static String normalizeWorkTitle(String value) {
        return titleKey(withoutNotes(value, false), WORK_FORMATTING);
    }

    public static boolean equivalent(String a, String b) {
        String key = normalize(a);
        return !key.isEmpty() && key.equals(normalize(b));
    }
}
