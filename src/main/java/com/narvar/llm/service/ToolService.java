package com.narvar.llm.service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.ZonedDateTime;
import java.util.Map;
import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class ToolService {

    private static final int MAX_QUERY_ROWS = 50;
    private static final Pattern SQL_COMMENT_OR_SEPARATOR =
            Pattern.compile(";|--|/\\*|\\*/|#");
    private static final Pattern WRITE_OPERATION = Pattern.compile(
            "\\b(insert|update|delete|replace|drop|alter|create|truncate|grant|revoke|call|do|load|outfile|dumpfile)\\b",
            Pattern.CASE_INSENSITIVE);

    private final JdbcTemplate jdbcTemplate;
    private final GroqAuditLogger auditLogger;
    private final SakilaSchemaService schemaService;
    private final SelfCorrectionService selfCorrection;

    public ToolService(JdbcTemplate jdbcTemplate, GroqAuditLogger auditLogger, SakilaSchemaService schemaService,
                       SelfCorrectionService selfCorrection) {
        this.jdbcTemplate = jdbcTemplate;
        this.auditLogger = auditLogger;
        this.schemaService = schemaService;
        this.selfCorrection = selfCorrection;
    }

    public String executeTool(String toolName, Map<String, Object> arguments, String conversationId) {

        try {
            switch (toolName) {

                case "calculator":
                    return calculator(arguments);

                case "get_current_datetime":
                    return getCurrentDateTime();

                case "query_sakila":
                    return querySakila(arguments);

                case "get_sakila_schema":
                    return schemaService.getSchemas(arguments.get("tables"));

                case "modify_system_prompt":
                    return selfCorrection.propose(conversationId, arguments.get("style"));

                default:
                    return "Error: Unknown tool: " + toolName;
            }

        } catch (Exception e) {
            return "Tool execution error: " + e.getMessage();
        }
    }

    private String querySakila(Map<String, Object> args) {
        Object sqlValue = args.get("sql");
        if (sqlValue == null) {
            return "Error: SQL query is required";
        }

        String sql = String.valueOf(sqlValue).trim();
        // Accept the conventional single trailing SQL terminator, but never
        // pass it through as a possible second statement separator.
        if (sql.endsWith(";")) {
            sql = sql.substring(0, sql.length() - 1).trim();
        }
        String normalized = sql.toLowerCase(Locale.ROOT);
        if (!normalized.matches("(?s)^select\\b.*")
                || SQL_COMMENT_OR_SEPARATOR.matcher(sql).find()
                || WRITE_OPERATION.matcher(sql).find()
                || normalized.contains(" for update")
                || normalized.contains(" lock in share mode")) {
            return "Error: Only a single read-only SELECT query is allowed";
        }

        try {
            auditLogger.logSqlExecution(String.valueOf(sqlValue), sql);
            List<Map<String, Object>> rows = jdbcTemplate.query(
                    sql,
                    statement -> {
                        statement.setMaxRows(MAX_QUERY_ROWS);
                        statement.setQueryTimeout(10);
                    },
                    resultSet -> {
                        List<Map<String, Object>> results = new ArrayList<>();
                        int columnCount = resultSet.getMetaData().getColumnCount();
                        while (resultSet.next()) {
                            Map<String, Object> row = new LinkedHashMap<>();
                            for (int i = 1; i <= columnCount; i++) {
                                row.put(resultSet.getMetaData().getColumnLabel(i),
                                        resultSet.getObject(i));
                            }
                            results.add(row);
                        }
                        return results;
                    });
            return "Rows returned (maximum " + MAX_QUERY_ROWS + "): " + rows;
        } catch (Exception e) {
            return "Database query error: " + e.getMessage();
        }
    }

    private String calculator(Map<String, Object> args) {

        String operation =
                String.valueOf(args.get("operation"));

        BigDecimal a = new BigDecimal(
                String.valueOf(args.get("a")));

        BigDecimal b = new BigDecimal(
                String.valueOf(args.get("b")));

        BigDecimal result;

        switch (operation) {

            case "add":
                result = a.add(b);
                break;

            case "subtract":
                result = a.subtract(b);
                break;

            case "multiply":
                result = a.multiply(b);
                break;

            case "divide":

                if (b.compareTo(BigDecimal.ZERO) == 0) {
                    return "Error: Division by zero";
                }

                result = a.divide(b, MathContext.DECIMAL64);
                break;

            default:
                return "Error: Unsupported operation";
        }

        return result.stripTrailingZeros().toPlainString();
    }

    private String getCurrentDateTime() {

        return ZonedDateTime.now().toString();
    }
}
