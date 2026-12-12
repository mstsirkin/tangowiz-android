package org.tangowiz.app;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Keys for display equivalence and recognition-time work comparison. */
public final class DisplayLabelKey {
    private static final Pattern LEADING_EL = Pattern.compile("^[\\s\\p{Z}]*el[\\s\\p{Z}]+(?=\\p{L})");
    private static final Pattern DE_ARTICLE = Pattern.compile("(?<![\\p{L}\\p{N}])(?:del|de[\\s\\p{Z}]+el)(?=[\\s\\p{Z}]+\\p{L})");

    private static final Pattern TRAILING_NOTE = Pattern.compile("\\s*(?:\\([^()]*\\)|\\[[^\\[\\]]*\\])$");
    private static final Pattern TRAILING_MILONGA = Pattern.compile("[\\s\\p{Z}]+milonga$", Pattern.CASE_INSENSITIVE);
    private static final String DISPLAY_PUNCTUATION = "[\\p{P}&&[^\\p{Ps}\\p{Pe}/]]";
    private static final Pattern DISPLAY_FORMATTING = formattingPunctuation(DISPLAY_PUNCTUATION);
    private static final Pattern WORK_FORMATTING = formattingPunctuation("\\p{P}");
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}]+");
    private static final Pattern DOUBLED_CONSONANT = Pattern.compile("(?<=[a-z])([bdfgjkmnpqstvwz])\\1+(?=[a-z])");
    private static final Pattern NTS_SPELLING = Pattern.compile("(?<=n)t(?=s)");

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
    public static String normalizeTitle(String value) {
        return titleKey(value, DISPLAY_FORMATTING);
    }

    private static String titleKey(String value, Pattern formatting) {
        String text = Normalizer.normalize(value, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT);
        text = MARKS.matcher(text).replaceAll("");
        text = formatting.matcher(text).replaceAll(" ");
        text = LEADING_EL.matcher(text).replaceFirst("");
        text = DE_ARTICLE.matcher(text).replaceAll("de");
        // These spelling variants do not flatten Spanish consonant digraphs such as ll and rr.
        text = DOUBLED_CONSONANT.matcher(text).replaceAll("$1");
        text = NTS_SPELLING.matcher(text).replaceAll("");
        return SPACES.matcher(text).replaceAll("");
    }
    /** Work-level ranking equivalence. Recording identities and labels retain their versions. */
    public static String normalizeWorkTitle(String value) {
        String title = value.trim();
        while (true) {
            String base = TRAILING_NOTE.matcher(title).replaceFirst("").trim();
            base = TRAILING_MILONGA.matcher(base).replaceFirst("").trim();
            if (base.isEmpty() || base.equals(title)) {
                return titleKey(title, WORK_FORMATTING);
            }
            title = base;
        }
    }
    public static boolean equivalent(String a, String b) {
        String key = normalize(a);
        return !key.isEmpty() && key.equals(normalize(b));
    }
}
