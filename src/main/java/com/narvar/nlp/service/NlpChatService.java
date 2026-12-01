package com.narvar.nlp.service;

import com.narvar.nlp.feature.IntentFeatures;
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
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Slf4j
@Service
public final class NlpChatService {
    private static final double MIN_SCORE = 0.70;
    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final String RUNTIME_HINT = "I can look up a film's runtime. Try: How long is Academy Dinosaur?";

    private final JdbcTemplate jdbc;
    private Map<String, Model<Label>> models = Collections.emptyMap();
    private List<FilmTitle> titleCatalog;

    public NlpChatService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        try {
            models = TrainIntentModel.loadSavedModels();
        } catch (IOException | IllegalArgumentException e) {
            log.info("NLP models are unavailable. Use POST /api/nlp/train. {}", e.getMessage());
        }
    }

    public synchronized void train() throws IOException {
        models = TrainIntentModel.trainAndSave();
    }

    public synchronized String chat(String text) {
        if (models.isEmpty()) {
            return null;
        }
        String topic = predict(models.get(TrainIntentModel.TOPIC_MODEL), text);
        if (!IntentFeatures.FILM_SEARCH.equals(topic)) {
            return RUNTIME_HINT;
        }
        String field = predict(models.get(TrainIntentModel.FILM_FIELD_MODEL), text);
        if (!"length".equals(field)) {
            return RUNTIME_HINT;
        }

        List<FilmTitle> matches = findTitles(text);
        if (matches.isEmpty()) {
            return "I couldn't match a Sakila film title. Include the full title in your runtime question.";
        }
        if (matches.size() > 1) {
            return "I found more than one film title. Ask for the runtime of one film at a time.";
        }

        FilmTitle film = matches.get(0);
        return jdbc.query("SELECT length FROM sakila.film WHERE film_id = ?",
                statement -> statement.setInt(1, film.id),
                rows -> {
                    if (!rows.next()) {
                        titleCatalog = null;
                        return "I couldn't find " + film.title + " in Sakila.";
                    }
                    int minutes = rows.getInt("length");
                    return rows.wasNull() ? "Sakila has no runtime recorded for " + film.title + "."
                            : film.title + " runs for " + minutes + " minutes.";
                });
    }

    private static String predict(Model<Label> model, String text) {
        Example<Label> example = IntentFeatures.example(text, new LabelFactory().getUnknownOutput());
        int known = 0;
        for (Feature feature : example) {
            if (model.getFeatureIDMap().get(feature.getName()) != null) {
                known++;
            }
        }
        if (known < 2) {
            return null;
        }
        Label result = model.predict(example).getOutput();
        return result.getScore() >= MIN_SCORE ? result.getLabel() : null;
    }

    private List<FilmTitle> findTitles(String text) {
        if (titleCatalog == null) {
            titleCatalog = jdbc.query("SELECT film_id, title FROM sakila.film",
                    (row, index) -> new FilmTitle(row.getInt("film_id"), row.getString("title")));
            titleCatalog.sort(Comparator.comparingInt((FilmTitle film) -> film.normalized.length()).reversed());
        }
        String remaining = normalize(text);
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

    private static String normalize(String text) {
        return " " + SEPARATORS.matcher(text.toLowerCase(Locale.ROOT)).replaceAll(" ").trim() + " ";
    }

    private static final class FilmTitle {
        private final int id;
        private final String title;
        private final String normalized;

        private FilmTitle(int id, String title) {
            this.id = id;
            this.title = title;
            this.normalized = normalize(title);
        }
    }
}
