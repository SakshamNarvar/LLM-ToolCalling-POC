package com.narvar.nlp.training;

import com.narvar.nlp.feature.IntentFeatures;
import com.narvar.nlp.model.FilmIntent;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ClassPathResource;
import org.tribuo.Example;
import org.tribuo.Model;
import org.tribuo.MutableDataset;
import org.tribuo.classification.Label;
import org.tribuo.classification.LabelFactory;
import org.tribuo.classification.sgd.linear.LinearSGDTrainer;
import org.tribuo.classification.sgd.objectives.LogMulticlass;
import org.tribuo.math.optimisers.AdaGrad;
import org.tribuo.provenance.SimpleDataSourceProvenance;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

public final class TrainIntentModel {
    private static final String TRAINING_FILE = "nlp/training/intents.csv";
    private static final Path MODEL_PATH = Paths.get("target", "nlp", "training", "intents.pb");

    public static void main(String[] args) throws IOException {
        trainAndSave();
    }

    public static Model<Label> trainAndSave() throws IOException {
        Model<Label> model = train(new ClassPathResource(TRAINING_FILE));
        save(model, MODEL_PATH);
        return model;
    }

    public static Model<Label> loadSavedModel() throws IOException {
        if (!Files.isRegularFile(MODEL_PATH)) {
            throw new IOException("Model file missing: " + MODEL_PATH);
        }
        Model<Label> model = Model.deserializeFromFile(MODEL_PATH).castModel(Label.class);
        Set<String> savedLabels = model.getOutputIDInfo().getDomain().stream()
                .map(Label::getLabel).collect(Collectors.toSet());
        if (!savedLabels.equals(FilmIntent.labels())) {
            throw new IOException("Saved model uses old intent labels. Retrain with the current CSV.");
        }
        return model;
    }

    private static Model<Label> train(Resource csv) throws IOException {
        LabelFactory factory = new LabelFactory();
        MutableDataset<Label> dataset = new MutableDataset<>(
                new SimpleDataSourceProvenance(csv.getDescription(), OffsetDateTime.now(), factory), factory);
        Set<String> seen = new HashSet<>();
        Set<String> expectedLabels = FilmIntent.labels();
        CSVFormat format = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).build();
        try (Reader reader = new InputStreamReader(csv.getInputStream(), StandardCharsets.UTF_8);
             CSVParser parser = format.parse(reader)) {
            if (!parser.getHeaderNames().equals(Arrays.asList("text", "intent", "film_title"))) {
                throw new IOException("Expected text,intent,film_title header in " + csv);
            }
            for (CSVRecord record : parser) {
                if (!record.isConsistent()) {
                    throw new IOException("Expected three columns in " + csv + " at record " + record.getRecordNumber());
                }
                String label = record.get("intent").trim();
                String title = record.get("film_title").trim();
                String text = IntentFeatures.normalize(record.get("text"));
                if (!expectedLabels.contains(label) || (title.isEmpty() && !FilmIntent.UNSUPPORTED.label().equals(label))) {
                    throw new IOException("Invalid training example in " + csv + " at record " + record.getRecordNumber());
                }
                if (!title.isEmpty()) {
                    String normalizedTitle = IntentFeatures.normalize(title);
                    if (normalizedTitle.trim().isEmpty() || !text.contains(normalizedTitle)) {
                        throw new IOException("Annotated title is absent from the text at record " + record.getRecordNumber());
                    }
                    text = text.replace(normalizedTitle, " ");
                }
                Example<Label> example = IntentFeatures.example(text, new Label(label));
                if (example.size() == 0) {
                    throw new IOException("Training example has no intent words at record " + record.getRecordNumber());
                }
                dataset.add(example);
                seen.add(label);
            }
        }
        if (!seen.equals(expectedLabels)) {
            throw new IOException("The training CSV must include all five film intent labels.");
        }
        LinearSGDTrainer trainer = new LinearSGDTrainer(new LogMulticlass(), new AdaGrad(0.5), 30, 42L);
        return trainer.train(dataset);
    }

    private static void save(Model<Label> model, Path path) throws IOException {
        Path modelDirectory = Files.createDirectories(path.getParent());
        Path temporaryModel = Files.createTempFile(modelDirectory, "intent-model-", ".pb");
        try {
            model.serializeToFile(temporaryModel);
            Files.move(temporaryModel, path, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporaryModel);
        }
        System.out.println("Saved " + path);
    }
}
