package com.narvar.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/** Appends Groq exchanges and tool execution details to a local audit file. */
@Component
public class GroqAuditLogger {

    private final ObjectMapper objectMapper;
    private final Path logPath;

    public GroqAuditLogger(
            ObjectMapper objectMapper,
            @Value("${chatbot.audit.log-file:logs/groq-audit.log}") String logFile) {
        this.objectMapper = objectMapper;
        this.logPath = Paths.get(logFile);
    }

    public synchronized void logExchange(String requestJson, String responseJson,
                                         String responseStatus) {
        StringBuilder entry = new StringBuilder();
        entry.append("\n===== GROQ EXCHANGE ")
                .append(ZonedDateTime.now())
                .append(" status=").append(responseStatus).append(" =====\n")
                .append("REQUEST JSON\n")
                .append(requestJson).append("\n")
                .append("RESPONSE JSON\n")
                .append(responseJson == null ? "<no response body>" : responseJson)
                .append("\n===== END GROQ EXCHANGE =====\n");
        append(entry.toString());
    }

    public synchronized void logToolCall(String toolName, String rawArguments) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("timestamp", ZonedDateTime.now().toString());
        entry.put("event", "TOOL_CALL");
        entry.put("tool", toolName);
        entry.put("raw_arguments", rawArguments);
        append("\n" + toJson(entry) + "\n");
    }

    public synchronized void logSqlExecution(String rawSql, String executedSql) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("timestamp", ZonedDateTime.now().toString());
        entry.put("event", "SQL_EXECUTED");
        entry.put("raw_sql_argument", rawSql);
        entry.put("sql_passed_to_jdbc", executedSql);
        append("\n" + toJson(entry) + "\n");
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }

    private void append(String text) {
        try {
            Path parent = logPath.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.write(logPath, text.getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                    StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new IllegalStateException("Could not write Groq audit log to " + logPath, e);
        }
    }
}
