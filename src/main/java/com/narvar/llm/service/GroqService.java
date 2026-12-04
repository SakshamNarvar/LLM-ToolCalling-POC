package com.narvar.llm.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

@Slf4j
@Service
public class GroqService {

    @Value("${groq.api.key}")
    private String apiKey;

    private final RestTemplate restTemplate = new RestTemplate();

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final ToolService toolService;
    private final GroqAuditLogger auditLogger;

    public GroqService(ToolService toolService, GroqAuditLogger auditLogger) {
        this.toolService = toolService;
        this.auditLogger = auditLogger;
    }

    private static final String GROQ_URL = "https://api.groq.com/openai/v1/chat/completions";
    private static final String TOOL_GUIDANCE =
            "Use only the tools listed in this request, with their exact names. "
                    + "Use query_sakila with its sql argument to run a Sakila SELECT.";

    // Main method
    public String askGroq(String conversationId, List<Map<String, Object>> conversationHistory) {

        try {
            boolean retriedToolCall = false;
            boolean retryingToolCall = false;
            // A rejected generation may be retried once without consuming a tool round.
            for (int round = 0; round < 5; round++) {
                log.info("Sending conversation to Groq, round {}", round + 1);

                Map<String, Object> body = createRequestBody(conversationHistory, retryingToolCall);
                String requestJson = objectMapper.writeValueAsString(body);

                HttpHeaders headers = new HttpHeaders();

                headers.setContentType(MediaType.APPLICATION_JSON);
                headers.setBearerAuth(apiKey.trim());
                headers.set("User-Agent", "NarvarChatbot/1.0");

                HttpEntity<String> request = new HttpEntity<>(requestJson, headers);

                ResponseEntity<String> response;
                try {
                    response = restTemplate.postForEntity(GROQ_URL, request, String.class);
                    log.info(response.toString());
                } catch (HttpStatusCodeException e) {
                    auditLogger.logExchange(requestJson,
                            e.getResponseBodyAsString(),
                            String.valueOf(e.getRawStatusCode()));
                    if (!retriedToolCall && isToolValidationFailure(e)) {
                        retriedToolCall = true;
                        retryingToolCall = true;
                        log.warn("Groq rejected a generated tool call. Retrying round {} once.", round + 1);
                        round--;
                        continue;
                    }
                    throw e;
                } catch (RestClientException e) {
                    auditLogger.logExchange(requestJson,
                            "<no HTTP response: " + e.getMessage() + ">",
                            "NO_HTTP_RESPONSE");
                    throw e;
                }

                retryingToolCall = false;
                String responseJson = response.getBody();
                auditLogger.logExchange(requestJson, responseJson,
                        String.valueOf(response.getStatusCodeValue()));
                Map responseBody = responseJson == null
                        ? null : objectMapper.readValue(responseJson, Map.class);

                if (responseBody == null) {
                    throw new RuntimeException(
                            "Empty response from Groq");
                }

                List choices = (List) responseBody.get("choices");

                if (choices == null || choices.isEmpty()) {
                    throw new RuntimeException(
                            "No choices returned from Groq");
                }

                Map choice = (Map) choices.get(0);
                log.info("Groq message: {}", choice);

                Map assistantMessage = (Map) choice.get("message");


                String finishReason = (String) choice.get("finish_reason");

                // Check whether Groq wants to call a tool
                List toolCalls = (List) assistantMessage.get("tool_calls");

                if ("tool_calls".equals(finishReason) || (toolCalls != null && !toolCalls.isEmpty())) {

                    String promptPreview = handleToolCalls(
                            conversationId,
                            conversationHistory,
                            assistantMessage,
                            toolCalls
                    );
                    if (promptPreview != null) {
                        Map<String, Object> previewMessage = new LinkedHashMap<>();
                        previewMessage.put("role", "assistant");
                        previewMessage.put("content", promptPreview);
                        conversationHistory.add(previewMessage);
                        return promptPreview;
                    }

                    // Call Groq again with tool results
                    continue;
                }

                // Normal assistant response
                Object content = assistantMessage.get("content");

                String answer = content == null ? "" : content.toString();

                conversationHistory.add(
                        createAssistantHistoryMessage(assistantMessage)
                );

                return answer;
            }

            return "I could not complete the requested tool operations.";

        } catch (HttpStatusCodeException e) {

            if (isToolValidationFailure(e)) {
                log.warn("Groq tool call validation failed after retry. See the audit log for details.");
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        "Groq could not generate a valid tool call.");
            }
            log.warn("Groq returned HTTP {}. See the audit log for details.", e.getRawStatusCode());

            throw new RuntimeException("Groq API Error", e);

        } catch (Exception e) {

            throw new RuntimeException(
                    "Error communicating with Groq: "
                            + e.getMessage(), e
            );
        }
    }

    private boolean isToolValidationFailure(HttpStatusCodeException error) {
        if (error.getRawStatusCode() != 400) {
            return false;
        }
        try {
            JsonNode body = objectMapper.readTree(error.getResponseBodyAsString());
            return body != null && "tool_use_failed".equals(
                    body.path("error").path("code").asText()
            );
        } catch (JsonProcessingException e) {
            return false;
        }
    }

    // Build request body
    private Map<String, Object> createRequestBody(
            List<Map<String, Object>> history, boolean retryingToolCall) {

        Map<String, Object> body = new LinkedHashMap<>();

        body.put("model", "openai/gpt-oss-20b");
        body.put("reasoning_effort", "low");
        body.put("temperature", retryingToolCall ? 0.0 : 0.2);

        body.put("messages", retryingToolCall ? withToolRetryGuidance(history) : history);

        body.put("tools", getToolDefinitions());

        body.put("tool_choice", "auto");

        body.put("parallel_tool_calls", false);

        return body;
    }

    private List<Map<String, Object>> withToolRetryGuidance(List<Map<String, Object>> history) {
        List<Map<String, Object>> messages = new ArrayList<>(history);
        Map<String, Object> instruction = new LinkedHashMap<>();
        instruction.put("role", "system");
        if (!messages.isEmpty() && "system".equals(messages.get(0).get("role"))) {
            instruction.putAll(messages.get(0));
            instruction.put("content", instruction.get("content") + "\n\n" + TOOL_GUIDANCE);
            messages.set(0, instruction);
        } else {
            instruction.put("content", TOOL_GUIDANCE);
            messages.add(0, instruction);
        }
        return messages;
    }

    // Define available tools
    private List<Map<String, Object>> getToolDefinitions() {

        List<Map<String, Object>> tools = new ArrayList<>();

        // Calculator tool
        Map<String, Object> calculatorFunction =
                new LinkedHashMap<>();

        calculatorFunction.put("name", "calculator");

        calculatorFunction.put(
                "description",
                "Perform mathematical calculations: addition, subtraction, multiplication or division."
        );

        Map<String, Object> calculatorParameters =
                new LinkedHashMap<>();

        calculatorParameters.put("type", "object");

        Map<String, Object> calculatorProperties =
                new LinkedHashMap<>();

        Map<String, Object> operation =
                new LinkedHashMap<>();

        operation.put("type", "string");
        operation.put(
                "enum",
                Arrays.asList(
                        "add",
                        "subtract",
                        "multiply",
                        "divide"
                )
        );

        Map<String, Object> a = new HashMap<>();
        a.put("type", "number");
        a.put("description", "First number");

        Map<String, Object> b = new HashMap<>();
        b.put("type", "number");
        b.put("description", "Second number");

        calculatorProperties.put("operation", operation);
        calculatorProperties.put("a", a);
        calculatorProperties.put("b", b);

        calculatorParameters.put(
                "properties",
                calculatorProperties
        );

        calculatorParameters.put(
                "required",
                Arrays.asList("operation", "a", "b")
        );

        calculatorFunction.put(
                "parameters",
                calculatorParameters
        );

        tools.add(createFunctionTool(calculatorFunction));

        Map<String, Object> schemaFunction = new LinkedHashMap<>();
        schemaFunction.put("name", "get_sakila_schema");
        schemaFunction.put("description", "Get definitions for selected Sakila tables or views before writing SQL. Request all relevant names together.");
        Map<String, Object> schemaParameters = new LinkedHashMap<>();
        schemaParameters.put("type", "object");
        Map<String, Object> schemaProperties = new LinkedHashMap<>();
        Map<String, Object> tables = new LinkedHashMap<>();
        tables.put("type", "array");
        tables.put("description", "Sakila table or view names to inspect");
        Map<String, Object> tableItem = new LinkedHashMap<>();
        tableItem.put("type", "string");
        tables.put("items", tableItem);
        tables.put("minItems", 1);
        schemaProperties.put("tables", tables);
        schemaParameters.put("properties", schemaProperties);
        schemaParameters.put("required", Collections.singletonList("tables"));
        schemaFunction.put("parameters", schemaParameters);
        tools.add(createFunctionTool(schemaFunction));

        Map<String, Object> databaseFunction = new LinkedHashMap<>();
        databaseFunction.put("name", "query_sakila");
        databaseFunction.put("description",
                "Run one read-only SELECT query against the local MySQL Sakila sample database. A single trailing semicolon is allowed. Limit results to what is needed.");

        Map<String, Object> databaseParameters = new LinkedHashMap<>();
        databaseParameters.put("type", "object");
        Map<String, Object> databaseProperties = new LinkedHashMap<>();
        Map<String, Object> sql = new LinkedHashMap<>();
        sql.put("type", "string");
        sql.put("description", "A single read-only SELECT statement for the Sakila database");
        databaseProperties.put("sql", sql);
        databaseParameters.put("properties", databaseProperties);
        databaseParameters.put("required", Collections.singletonList("sql"));
        databaseFunction.put("parameters", databaseParameters);
        tools.add(createFunctionTool(databaseFunction));

        // Date tool
        Map<String, Object> dateFunction =
                new LinkedHashMap<>();

        dateFunction.put(
                "name",
                "get_current_datetime"
        );

        dateFunction.put(
                "description",
                "Get the current date and time."
        );

        Map<String, Object> dateParameters =
                new LinkedHashMap<>();

        dateParameters.put("type", "object");

        dateParameters.put(
                "properties",
                new LinkedHashMap<String, Object>()
        );

        dateParameters.put(
                "required",
                Collections.emptyList()
        );

        dateFunction.put("parameters", dateParameters);

        tools.add(createFunctionTool(dateFunction));

        Map<String, Object> correction = new LinkedHashMap<>();
        correction.put("name", "modify_system_prompt");
        correction.put("description", "Propose replacement answer-style instructions for prompts/self-correction.txt. "
                + "Call only when the user explicitly requests a lasting change to answer style. "
                + "The application shows the exact proposal and requires the user's approval before saving.");
        Map<String, Object> correctionParameters = new LinkedHashMap<>();
        correctionParameters.put("type", "object");
        correctionParameters.put("properties", Collections.singletonMap("style",
                Collections.singletonMap("type", "string")));
        correctionParameters.put("required", Collections.singletonList("style"));
        correctionParameters.put("additionalProperties", false);
        correction.put("parameters", correctionParameters);
        tools.add(createFunctionTool(correction));

        return tools;
    }

    // Wrap function definition in Groq tool format
    private Map<String, Object> createFunctionTool(
            Map<String, Object> function) {

        Map<String, Object> tool = new LinkedHashMap<>();

        tool.put("type", "function");
        tool.put("function", function);

        return tool;
    }

    // Execute tool calls returned by Groq
    private String handleToolCalls(
            String conversationId,
            List<Map<String, Object>> history,
            Map assistantMessage,
            List toolCalls) throws Exception {

        // Preserve the assistant tool-call message in history
        history.add(
                createAssistantHistoryMessage(assistantMessage)
        );

        String promptPreview = null;
        for (Object item : toolCalls) {

            Map toolCall = (Map) item;

            String toolCallId =
                    (String) toolCall.get("id");

            Map function =
                    (Map) toolCall.get("function");

            String functionName =
                    (String) function.get("name");

            Object argumentsObject =
                    function.get("arguments");

            String rawArguments = argumentsObject instanceof String
                    ? (String) argumentsObject
                    : objectMapper.writeValueAsString(argumentsObject == null
                            ? Collections.emptyMap() : argumentsObject);
            auditLogger.logToolCall(functionName, rawArguments);

            Map<String, Object> arguments;

            if (argumentsObject instanceof String) {

                arguments = objectMapper.readValue(
                        (String) argumentsObject,
                        Map.class
                );

            } else if (argumentsObject instanceof Map) {

                arguments = (Map<String, Object>) argumentsObject;

            } else {

                arguments = new HashMap<>();
            }

            // Execute the requested Java method
            String toolResult =
                    toolService.executeTool(
                            functionName,
                            arguments,
                            conversationId
                    );
            if ("modify_system_prompt".equals(functionName)) {
                promptPreview = toolResult;
            }

            System.out.println(
                    "Tool executed: " + functionName
            );

            System.out.println(
                    "Tool result: " + toolResult
            );

            // Create tool response message
            Map<String, Object> toolMessage =
                    new LinkedHashMap<>();

            toolMessage.put("role", "tool");
            toolMessage.put("tool_call_id", toolCallId);
            toolMessage.put("name", functionName);
            toolMessage.put("content", toolResult);

            history.add(toolMessage);
        }
        return promptPreview;
    }

    // Preserve the assistant message structure needed by Groq
    private Map<String, Object> createAssistantHistoryMessage(
            Map assistantMessage) {

        Map<String, Object> message =
                new LinkedHashMap<>();

        message.put("role", "assistant");

        if (assistantMessage.get("content") != null) {
            message.put(
                    "content",
                    assistantMessage.get("content")
            );
        }

        if (assistantMessage.get("tool_calls") != null) {
            message.put(
                    "tool_calls",
                    assistantMessage.get("tool_calls")
            );
        }

        return message;
    }
}
