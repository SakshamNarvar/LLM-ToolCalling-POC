package com.narvar.nlp.model;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

public enum FilmIntent {
    FILM_DESCRIPTION("description"),
    FILM_LENGTH("length"),
    RENTAL_RATE("rental_rate"),
    FILM_RATING("rating"),
    UNSUPPORTED(null);

    private final String column;

    FilmIntent(String column) {
        this.column = column;
    }

    public String label() {
        return name().toLowerCase(Locale.ROOT);
    }

    public String column() {
        return column;
    }

    public static Set<String> labels() {
        return Arrays.stream(values()).map(FilmIntent::label).collect(Collectors.toSet());
    }

    public static FilmIntent fromLabel(String label) {
        for (FilmIntent intent : values()) {
            if (intent.label().equals(label)) {
                return intent;
            }
        }
        return UNSUPPORTED;
    }
}
