package com.narvar.llm.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Service
public class ConversationService {

    private final Map<String, List<Map<String, Object>>>
            conversations = new HashMap<>();

    private final String systemPrompt;

    public ConversationService(@Value("${chatbot.system-prompt.location}") Resource promptResource,
                               @Value("${chatbot.business-knowledge.location}") Resource businessResource) throws IOException {
        systemPrompt = readRequired(promptResource) + "\n\nBusiness knowledge:\n" + readRequired(businessResource);
    }

    private static String readRequired(Resource resource) throws IOException {
        try (InputStream input = resource.getInputStream()) {
            String content = StreamUtils.copyToString(input, StandardCharsets.UTF_8).trim();
            if (content.isEmpty()) {
                throw new IllegalStateException("Prompt file is empty: " + resource);
            }
            return content;
        }
    }

    public List<Map<String, Object>> getConversation(String conversationId) {

        return conversations.computeIfAbsent(
                conversationId,
                id -> {

                    List<Map<String, Object>> messages =
                            new ArrayList<>();

                    Map<String, Object> systemMessage =
                            new LinkedHashMap<>();

                    systemMessage.put("role", "system");
                    systemMessage.put("content", systemPrompt);

                    messages.add(systemMessage);

                    return messages;
                }
        );
    }

    public void addMessage(
            String conversationId,
            Map<String, Object> message) {

        getConversation(conversationId).add(message);
    }

    public void clearConversation(String conversationId) {
        conversations.remove(conversationId);
    }
}
