package org.tangowiz.app;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** Host adapter for the catalog. Base64 preserves tabs and line breaks in source labels. */
public final class TitleVariantBatch {
    public static void main(String[] args) throws Exception {
        BufferedReader reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.US_ASCII));
        String line;
        while ((line = reader.readLine()) != null) {
            String title = new String(Base64.getDecoder().decode(line), StandardCharsets.UTF_8);
            String key = DisplayLabelKey.variantTitle(title);
            System.out.println(Base64.getEncoder().encodeToString(key.getBytes(StandardCharsets.UTF_8)));
        }
    }
}
