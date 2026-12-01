package com.narvar.nlp.feature;

import org.tribuo.Example;
import org.tribuo.Feature;
import org.tribuo.classification.Label;
import org.tribuo.impl.ArrayExample;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class IntentFeatures {
    public static final String FILM_SEARCH = "film_search";
    private static final Pattern WORD = Pattern.compile("\\p{L}+");

    private IntentFeatures() {}

    public static Example<Label> example(String text, Label label) {
        Matcher words = WORD.matcher(text.toLowerCase(Locale.ROOT));
        Map<String, Double> counts = new LinkedHashMap<>();
        while (words.find()) {
            counts.merge(words.group(), 1.0, Double::sum);
        }
        Example<Label> example = new ArrayExample<>(label);
        counts.forEach((word, count) -> example.add(new Feature(word, count)));
        return example;
    }
}
