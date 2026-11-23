package com.narvar.controller;

import com.narvar.dto.ChatMessage;
import com.narvar.dto.ChatRequest;
import com.narvar.service.ConversationService;
import com.narvar.service.GroqService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/chat")
public class ChatController {

    @Autowired
    private GroqService groqService;

    @Autowired
    private ConversationService conversationService;

    @PostMapping
    public Map<String, String> chat(@RequestBody ChatRequest request) {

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

        // Retrieve conversation history
        List<Map<String, Object>> history = conversationService.getConversation(conversationId);

        // Add user message
        Map<String, Object> userMessage = new LinkedHashMap<>();

        userMessage.put("role", "user");
        userMessage.put("content", question);

        conversationService.addMessage(
                conversationId,
                userMessage
        );

        // Send conversation to Groq
        String answer = groqService.askGroq(history);
        log.info("Chatbot response: {}", answer);

        // Return response
        Map<String, String> result = new HashMap<>();

        result.put("conversationId", conversationId);
        result.put("answer", answer);

        return result;
    }
}