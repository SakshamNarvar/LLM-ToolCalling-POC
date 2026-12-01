package com.narvar.nlp.training;

import com.narvar.nlp.feature.IntentFeatures;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

public final class TrainIntentModel {
    public static final String TOPIC_MODEL = "intents";
    public static final String FILM_FIELD_MODEL = "film/requested-field";
    private static final String TRAINING_ROOT = "nlp/training/";
    private static final Path MODEL_ROOT = Paths.get("target", "nlp", "training");

    public static void main(String[] args) throws IOException {
        trainAndSave();
    }

    public static Map<String, Model<Label>> trainAndSave() throws IOException {
        Map<String, Model<Label>> models = new LinkedHashMap<>();
        for (Map.Entry<String, Resource> entry : trainingFiles().entrySet()) {
            models.put(entry.getKey(), train(entry.getValue()));
        }
        for (Map.Entry<String, Model<Label>> entry : models.entrySet()) {
            save(entry.getValue(), modelPath(entry.getKey()));
        }
        return models;
    }

    public static Map<String, Model<Label>> loadSavedModels() throws IOException {
        Map<String, Model<Label>> models = new LinkedHashMap<>();
        for (String id : trainingFiles().keySet()) {
            Path path = modelPath(id);
            if (!Files.isRegularFile(path)) {
                throw new IOException("Model file missing: " + path);
            }
            models.put(id, Model.deserializeFromFile(path).castModel(Label.class));
        }
        return models;
    }

    private static Map<String, Resource> trainingFiles() throws IOException {
        Map<String, Resource> files = new TreeMap<>();
        Resource[] resources = new PathMatchingResourcePatternResolver()
                .getResources("classpath*:" + TRAINING_ROOT + "**/*.csv");
        for (Resource resource : resources) {
            String path = resource.getURL().getPath();
            int start = path.lastIndexOf("/" + TRAINING_ROOT);
            if (start < 0) {
                throw new IOException("Cannot resolve training resource: " + resource);
            }
            String id = path.substring(start + 1 + TRAINING_ROOT.length(), path.length() - ".csv".length());
            if (!id.matches("[a-zA-Z0-9_-]+(?:/[a-zA-Z0-9_-]+)*") || files.put(id, resource) != null) {
                throw new IOException("Invalid or duplicate training model name: " + id);
            }
        }
        if (!files.containsKey(TOPIC_MODEL) || !files.containsKey(FILM_FIELD_MODEL)) {
            throw new IOException("Missing topic or film field training CSV in " + TRAINING_ROOT);
        }
        return files;
    }

    private static Path modelPath(String id) {
        return MODEL_ROOT.resolve(id + ".pb");
    }

    private static Model<Label> train(Resource csv) throws IOException {
        LabelFactory factory = new LabelFactory();
        MutableDataset<Label> dataset = new MutableDataset<>(
                new SimpleDataSourceProvenance(csv.getDescription(), OffsetDateTime.now(), factory), factory);
        Set<String> seen = new HashSet<>();
        CSVFormat format = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).build();
        try (Reader reader = new InputStreamReader(csv.getInputStream(), StandardCharsets.UTF_8);
             CSVParser parser = format.parse(reader)) {
            if (!parser.getHeaderNames().equals(Arrays.asList("text", "intent"))
                    && !parser.getHeaderNames().equals(Arrays.asList("text", "field"))) {
                throw new IOException("Expected text,intent or text,field header in " + csv);
            }
            for (CSVRecord record : parser) {
                if (!record.isConsistent()) {
                    throw new IOException("Expected two columns in " + csv + " at record " + record.getRecordNumber());
                }
                String label = record.get(1).trim();
                Example<Label> example = IntentFeatures.example(record.get("text"), new Label(label));
                if (label.isEmpty() || example.size() == 0) {
                    throw new IOException("Invalid training example in " + csv + " at record " + record.getRecordNumber());
                }
                dataset.add(example);
                seen.add(label);
            }
        }
        if (seen.size() < 2) {
            throw new IOException("At least two labels are required in " + csv);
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
