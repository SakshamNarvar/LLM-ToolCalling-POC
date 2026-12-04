package com.narvar.nlp.service;

import com.narvar.nlp.feature.IntentFeatures;
import com.narvar.nlp.model.FilmIntent;
import com.narvar.nlp.training.TrainIntentModel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.tribuo.Example;
import org.tribuo.Feature;
import org.tribuo.Model;
import org.tribuo.classification.Label;
import org.tribuo.classification.LabelFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Slf4j
@Service
public final class NlpChatService {
    private static final double MIN_SCORE = 0.70;
    private static final String FILM_HINT = "I can look up a Sakila film's description, runtime, rental rate, or rating.";

    private final JdbcTemplate jdbc;
    private Model<Label> model;
    private List<FilmTitle> titleCatalog;

    public NlpChatService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        try {
            model = TrainIntentModel.loadSavedModel();
        } catch (IOException | IllegalArgumentException e) {
            log.info("NLP model is unavailable. Use POST /api/nlp/train. {}", e.getMessage());
        }
    }

    public synchronized void train() throws IOException {
        model = TrainIntentModel.trainAndSave();
    }

    public synchronized String chat(String text) {
        if (model == null) {
            return null;
        }

        String normalizedText = IntentFeatures.normalize(text);
        List<FilmTitle> matches = findTitles(normalizedText);
        String intentText = normalizedText;
        for (FilmTitle film : matches) {
            intentText = intentText.replace(film.normalized, " ");
        }
        FilmIntent intent = predict(model, intentText);
        if (intent == FilmIntent.UNSUPPORTED) {
            return FILM_HINT;
        }
        if (matches.isEmpty()) {
            return "I couldn't match a Sakila film title. Include the full title in your question.";
        }
        if (matches.size() > 1) {
            return "I found more than one matching film. Ask about one film at a time.";
        }

        FilmTitle film = matches.get(0);
        // The column is restricted to the four constants in FilmIntent.
        return jdbc.query("SELECT " + intent.column() + " AS film_value FROM sakila.film WHERE film_id = ?",
                statement -> statement.setInt(1, film.id),
                rows -> {
                    if (!rows.next()) {
                        titleCatalog = null;
                        return "I couldn't find " + film.title + " in Sakila.";
                    }
                    String value = rows.getString("film_value");
                    if (value == null || value.trim().isEmpty()) {
                        return "Sakila has no " + intent.column().replace('_', ' ') + " recorded for " + film.title + ".";
                    }
                    return formatAnswer(film.title, intent, value);
                });
    }

    private static FilmIntent predict(Model<Label> model, String text) {
        Example<Label> example = IntentFeatures.example(text, new LabelFactory().getUnknownOutput());
        int known = 0;
        for (Feature feature : example) {
            if (model.getFeatureIDMap().get(feature.getName()) != null) {
                known++;
            }
        }
        if (known < 2) {
            return FilmIntent.UNSUPPORTED;
        }
        Label result = model.predict(example).getOutput();
        return result.getScore() >= MIN_SCORE ? FilmIntent.fromLabel(result.getLabel()) : FilmIntent.UNSUPPORTED;
    }

    private static String formatAnswer(String title, FilmIntent intent, String value) {
        switch (intent) {
            case FILM_DESCRIPTION:
                return title + ": " + value;
            case FILM_LENGTH:
                return title + " runs for " + value + " minutes.";
            case RENTAL_RATE:
                return "The rental rate for " + title + " is " + value + ".";
            case FILM_RATING:
                return title + " is rated " + value + ".";
            default:
                throw new IllegalArgumentException("Unsupported film intent: " + intent);
        }
    }

    private List<FilmTitle> findTitles(String normalizedText) {
        if (titleCatalog == null) {
            titleCatalog = jdbc.query("SELECT film_id, title FROM sakila.film",
                    (row, index) -> new FilmTitle(row.getInt("film_id"), row.getString("title")));
            titleCatalog.sort(Comparator.comparingInt((FilmTitle film) -> film.normalized.length()).reversed());
        }
        String remaining = normalizedText;
        List<FilmTitle> matches = new ArrayList<>();
        Set<String> matchedNames = new HashSet<>();
        for (FilmTitle film : titleCatalog) {
            if (matchedNames.contains(film.normalized)) {
                matches.add(film);
            } else if (remaining.contains(film.normalized)) {
                matches.add(film);
                matchedNames.add(film.normalized);
                // Once a full title matches, ignore shorter titles inside that same span.
                remaining = remaining.replace(film.normalized, " | ");
            }
        }
        return matches;
    }

    private static final class FilmTitle {
        private final int id;
        private final String title;
        private final String normalized;

        private FilmTitle(int id, String title) {
            this.id = id;
            this.title = title;
            this.normalized = IntentFeatures.normalize(title);
        }
    }
}
