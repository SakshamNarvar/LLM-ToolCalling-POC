package com.narvar.nlp.feature;

import org.tribuo.Example;
import org.tribuo.Feature;
import org.tribuo.classification.Label;
import org.tribuo.impl.ArrayExample;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

public final class IntentFeatures {
    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}]+");

    private IntentFeatures() {}

    public static String normalize(String text) {
        return " " + SEPARATORS.matcher(text.toLowerCase(Locale.ROOT)).replaceAll(" ").trim() + " ";
    }

    public static Example<Label> example(String text, Label label) {
        Map<String, Double> counts = new LinkedHashMap<>();
        String previous = null;
        for (String word : normalize(text).trim().split(" +")) {
            if (word.isEmpty()) {
                continue;
            }
            counts.merge(word, 1.0, Double::sum);
            if (previous != null) {
                counts.merge(previous + " " + word, 1.0, Double::sum);
            }
            previous = word;
        }
        Example<Label> example = new ArrayExample<>(label);
        counts.forEach((word, count) -> example.add(new Feature(word, count)));
        return example;
    }
}
