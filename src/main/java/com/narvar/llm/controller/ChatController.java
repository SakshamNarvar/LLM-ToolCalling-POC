package com.narvar.llm.controller;

import com.narvar.llm.dto.ChatRequest;
import com.narvar.llm.service.ConversationService;
import com.narvar.llm.service.GroqService;
import com.narvar.llm.service.SelfCorrectionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import javax.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/llm/chat")
public class ChatController {

    @Autowired
    private GroqService groqService;

    @Autowired
    private ConversationService conversationService;

    @Autowired
    private SelfCorrectionService selfCorrection;

    @PostMapping
    public Map<String, String> chat(@RequestBody ChatRequest request, HttpServletRequest httpRequest) {

        String conversationId = request.getConversationId();
        String question = request.getQuestion();
        log.info("\nReceived request: \nConversationId: {}, Prompt: '{}'", conversationId, question);

        if (conversationId == null || conversationId.trim().isEmpty()) {
            log.error("Conversation ID is missing in the request");
            throw new IllegalArgumentException(
                    "Conversation ID is required");
        }

        if (question == null || question.trim().isEmpty()) {
            log.error("Question is missing in the request");
            throw new IllegalArgumentException(
                    "Question is required");
        }

        String command = question.trim();
        String approvalPrefix = SelfCorrectionService.APPROVAL_COMMAND + " ";
        String answer;
        if (command.startsWith(approvalPrefix)) {
            String address = httpRequest.getRemoteAddr();
            if (!"127.0.0.1".equals(address) && !"::1".equals(address)
                    && !"0:0:0:0:0:0:0:1".equals(address)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Prompt changes must be approved from the server machine.");
            }
            try {
                answer = selfCorrection.approve(conversationId, command.substring(approvalPrefix.length()).trim());
            } catch (IOException e) {
                log.warn("Failed to save approved answer style", e);
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                        "The approved style could not be saved.");
            }
        } else {
            List<Map<String, Object>> history = conversationService.getConversation(conversationId);
            synchronized (history) {
                conversationService.refreshSystemPrompt(history);
                Map<String, Object> userMessage = new LinkedHashMap<>();
                userMessage.put("role", "user");
                userMessage.put("content", question);
                history.add(userMessage);
                answer = groqService.askGroq(conversationId, history);
            }
        }
        log.info("Chatbot response: {}", answer);

        // Return response
        Map<String, String> result = new HashMap<>();

        result.put("conversationId", conversationId);
        result.put("answer", answer);

        return result;
    }
}
