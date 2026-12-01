package com.narvar.llm.service;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class SakilaSchemaService {
    private final Map<String, String> definitions = new LinkedHashMap<>();

    public SakilaSchemaService() throws IOException {
        String schema;
        try (java.io.InputStream input = new ClassPathResource("sakila-schema.sql").getInputStream()) {
            schema = StreamUtils.copyToString(input, StandardCharsets.UTF_8);
        }
        Matcher matcher = Pattern.compile("(?ms)^CREATE TABLE `([^`]+)` \\(.*?^\\) ENGINE=[^;]+;").matcher(schema);
        while (matcher.find()) {
            definitions.put(matcher.group(1), matcher.group());
        }
        Matcher viewMatcher = Pattern.compile("(?m)^CREATE VIEW `([^`]+)` AS .*$").matcher(schema);
        while (viewMatcher.find()) {
            definitions.put(viewMatcher.group(1), viewMatcher.group());
        }
        if (definitions.isEmpty()) {
            throw new IllegalStateException("No Sakila table definitions found in sakila-schema.sql");
        }
    }

    public String getSchemas(Object tableNames) {
        if (!(tableNames instanceof List) || ((List<?>) tableNames).isEmpty()) {
            return "Error: Provide a non-empty array of table names in tables.";
        }
        StringBuilder result = new StringBuilder("Sakila table and view schema snapshot from sakila_schema.sql:\n");
        for (Object value : (List<?>) tableNames) {
            if (!(value instanceof String) || !definitions.containsKey(value)) {
                result.append("Unknown table: ").append(value).append("\n");
            } else {
                result.append(definitions.get(value)).append("\n\n");
            }
        }
        return result.toString();
    }
}
