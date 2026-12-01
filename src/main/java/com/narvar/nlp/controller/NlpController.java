package com.narvar.nlp.controller;

import com.narvar.nlp.dto.QueryRequest;
import com.narvar.nlp.service.NlpChatService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Slf4j
@RestController
@RequestMapping("/api/nlp")
public class NlpController {
    private final NlpChatService chatbot;

    public NlpController(NlpChatService chatbot) {
        this.chatbot = chatbot;
    }

    @PostMapping("/chat")
    public ResponseEntity<Map<String, String>> chat(@RequestBody QueryRequest request) {
        String question = request.getQuestion();
        if (question == null || question.trim().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Question is required.");
        }

        String conversationId = request.getConversationId();
        if (conversationId == null || conversationId.trim().isEmpty()) {
            conversationId = UUID.randomUUID().toString();
        } else {
            conversationId = conversationId.trim();
        }
        try {
            String answer = chatbot.chat(question.trim());
            Map<String, String> response = new LinkedHashMap<>();
            response.put("conversationId", conversationId);
            if (answer == null) {
                response.put("answer", "Train the NLP models with POST /api/nlp/train.");
                return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(response);
            }
            response.put("answer", answer);
            return ResponseEntity.ok(response);
        } catch (DataAccessException e) {
            log.error("NLP Sakila film lookup failed", e);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Collections.singletonMap("answer", "The Sakila film lookup is unavailable right now."));
        }
    }

    @PostMapping("/train")
    public Map<String, String> trainModel() {
        try {
            chatbot.train();
            return Collections.singletonMap("status", "trained");
        } catch (IOException | IllegalArgumentException e) {
            log.error("NLP model training failed", e);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Intent model training failed.");
        }
    }

}
