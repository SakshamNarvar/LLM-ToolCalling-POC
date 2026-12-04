package com.narvar.llm.service;

import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class SelfCorrectionService {
    public static final String APPROVAL_COMMAND = "/approve-prompt";
    private static final int MAX_STYLE_LENGTH = 4000;
    private final Path path = Paths.get("prompts", "self-correction.txt").toAbsolutePath().normalize();
    private final Map<String, Proposal> pending = new HashMap<>();
    private volatile String style;

    public SelfCorrectionService() throws IOException {
        style = readStyle();
        if (style.isEmpty()) {
            throw new IOException("Answer style file is empty: " + path);
        }
    }

    public String currentStyle() {
        return style;
    }

    public synchronized String propose(String conversationId, Object proposedStyle) {
        if (!(proposedStyle instanceof String)) {
            return "Provide the full proposed answer style as a string.";
        }
        String replacement = ((String) proposedStyle).trim();
        if (replacement.isEmpty() || replacement.length() > MAX_STYLE_LENGTH) {
            return "The proposed answer style must contain 1 to 4000 characters.";
        }
        if (replacement.equals(style)) {
            return "The proposed answer style already matches the file.";
        }
        Instant now = Instant.now();
        pending.values().removeIf(proposal -> !proposal.expiresAt.isAfter(now));
        Proposal proposal = new Proposal(style, replacement, now.plusSeconds(600));
        pending.put(conversationId, proposal);
        return "Proposed replacement for prompts/self-correction.txt:\n\n" + replacement
                + "\n\nTo apply this change, send " + APPROVAL_COMMAND + " " + proposal.token
                + " as your next message in this conversation from the server machine. The proposal expires in 10 minutes.";
    }

    public synchronized String approve(String conversationId, String token) throws IOException {
        Proposal proposal = pending.get(conversationId);
        if (proposal == null || !proposal.token.equals(token) || !proposal.expiresAt.isAfter(Instant.now())) {
            return "No matching active prompt proposal exists in this conversation.";
        }
        String diskStyle = readStyle();
        if (!proposal.original.equals(diskStyle)) {
            pending.remove(conversationId);
            if (!diskStyle.isEmpty()) {
                style = diskStyle;
            }
            return "The prompt file changed after this proposal. Request a new proposal.";
        }

        Path temporary = Files.createTempFile(path.getParent(), ".self-correction-", ".tmp");
        try {
            Files.write(temporary, (proposal.replacement + "\n").getBytes(StandardCharsets.UTF_8));
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
        style = proposal.replacement;
        pending.remove(conversationId);
        return "Saved prompts/self-correction.txt. The new answer style applies on the next chat turn.";
    }

    private String readStyle() throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                || !path.getParent().equals(path.getParent().toRealPath())) {
            throw new IOException("Expected a regular answer style file at " + path);
        }
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8).trim();
    }

    private static final class Proposal {
        private final String token = UUID.randomUUID().toString();
        private final String original;
        private final String replacement;
        private final Instant expiresAt;

        private Proposal(String original, String replacement, Instant expiresAt) {
            this.original = original;
            this.replacement = replacement;
            this.expiresAt = expiresAt;
        }
    }
}
