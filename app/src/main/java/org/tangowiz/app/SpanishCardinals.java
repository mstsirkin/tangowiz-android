package org.tangowiz.app;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Whole tokens in already folded titles. Keep the table small on the phone. */
final class SpanishCardinals {
    private static final Map<String, Integer> VALUES = new HashMap<>();
    private static final Pattern LIST_SEPARATOR = Pattern.compile("(?<=[0-9])[,–—-](?=[0-9])");
    private static final Pattern ADJACENT = Pattern.compile("(?<=[0-9]) +(?=[0-9])");

    static {
        add(0, 1, "cero uno dos tres cuatro cinco seis siete ocho nueve diez once doce trece catorce quince " +
                "dieciseis diecisiete dieciocho diecinueve veinte veintiuno veintidos veintitres " +
                "veinticuatro veinticinco veintiseis veintisiete veintiocho veintinueve");
        add(30, 10, "treinta cuarenta cincuenta sesenta setenta ochenta noventa");
        add(100, 100, "ciento doscientos trescientos cuatrocientos quinientos seiscientos setecientos ochocientos novecientos");
        add(200, 100, "doscientas trescientas cuatrocientas quinientas seiscientas setecientas ochocientas novecientas");
        add(1, 0, "un una");
        add(21, 0, "veintiun veintiuna");
        VALUES.put("cien", 100);
        VALUES.put("mil", 1000);
    }

    private static void add(int value, int step, String words) {
        for (String word : words.split(" ")) {
            VALUES.put(word, value);
            value += step;
        }
    }

    private static int number(String[] tokens, int i) {
        if (i >= tokens.length) return -1;
        Integer value = VALUES.get(tokens[i]);
        return value == null ? -1 : value;
    }

    static String fold(String text) {
        String[] tokens = LIST_SEPARATOR.matcher(text).replaceAll(" ").split(" ");
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < tokens.length;) {
            int n = number(tokens, i);
            if (n < 0) {
                result.append(tokens[i++]).append(' ');
                continue;
            }
            int total = 0;
            if (n >= 1 && n <= 9 && number(tokens, i + 1) == 1000) {
                total = n * 1000;
                i += 2;
            } else if (n == 1000) {
                total = 1000;
                i++;
            }
            n = number(tokens, i);
            if (n >= 100 && n < 1000) {
                total += n;
                if (tokens[i++].equals("cien")) {
                    result.append(total).append(' ');
                    continue;
                }
                n = number(tokens, i);
            }
            if (n < 100 && (n > 0 || (n == 0 && total == 0))) {
                total += n;
                i++;
                int units = number(tokens, i + 1);
                if (n >= 30 && units >= 1 && units <= 9 && tokens[i].equals("y")) {
                    total += units;
                    i += 2;
                }
            }
            result.append(total).append(' ');
        }
        // Preserve list boundaries when the caller removes spaces (1 2 != 12).
        return ADJACENT.matcher(result).replaceAll(",").trim();
    }

    private SpanishCardinals() {}
}
