package com.narvar.llm.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class ConversationService {

    private final Map<String, List<Map<String, Object>>>
            conversations = new ConcurrentHashMap<>();

    private final String corePrompt;
    private final SelfCorrectionService selfCorrection;

    public ConversationService(@Value("${chatbot.system-prompt.location}") Resource promptResource,
                               @Value("${chatbot.business-knowledge.location}") Resource businessResource,
                               SelfCorrectionService selfCorrection) throws IOException {
        this.selfCorrection = selfCorrection;
        corePrompt = readRequired(promptResource)
                + "\n\nBusiness knowledge:\n" + readRequired(businessResource);
    }

    public void refreshSystemPrompt(List<Map<String, Object>> history) {
        history.get(0).put("content", corePrompt + "\n\nAnswer style and self-correction:\n"
                + selfCorrection.currentStyle());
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
                    messages.add(systemMessage);
                    refreshSystemPrompt(messages);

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
