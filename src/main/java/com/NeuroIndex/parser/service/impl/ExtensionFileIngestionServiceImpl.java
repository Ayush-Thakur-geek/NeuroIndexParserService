package com.NeuroIndex.parser.service.impl;

import com.NeuroIndex.entity.enums.LlmTypes;
import com.NeuroIndex.entity.models.AffiliatedEmail;
import com.NeuroIndex.entity.models.Conversation;
import com.NeuroIndex.entity.models.LLm;
import com.NeuroIndex.entity.models.User;
import com.NeuroIndex.parser.dtos.ClaudeConversationJsonDTO;
import com.NeuroIndex.parser.dtos.ClaudeExtensionConversationDTO;
import com.NeuroIndex.parser.dtos.ExtensionFileDTO;
import com.NeuroIndex.parser.eventRecords.GraphFormationInitiationEvent;
import com.NeuroIndex.parser.exception.CustomException;
import com.NeuroIndex.parser.repositories.AffiliatedEmailsRepo;
import com.NeuroIndex.parser.repositories.LlmsRepo;
import com.NeuroIndex.parser.repositories.UserRepo;
import com.NeuroIndex.parser.service.ClaudeIngestionService;
import com.NeuroIndex.parser.service.ExtensionFileIngestionService;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.log4j.Log4j2;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

@Service
@RequiredArgsConstructor
@Log4j2
public class ExtensionFileIngestionServiceImpl implements ExtensionFileIngestionService {
    private static final int BATCH_SIZE = 20;
    private final UserRepo userRepo;
    private final ObjectMapper objectMapper;
    private final AffiliatedEmailsRepo affiliatedEmailsRepo;
    private final LlmsRepo llmsRepo;
    private final ClaudeIngestionService claudeIngestionService;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    public String parseConversationFile(ExtensionFileDTO dto) throws IOException {
        if (dto == null || dto.getLlmType() != LlmTypes.CLAUDE) {
            throw invalid("Only Claude extension exports are supported");
        }
        User user = userRepo.getUserByEmail(dto.getEmail());
        if (user == null) throw new CustomException("User not found", "USER_NOT_FOUND", 404, null);
        if (dto.getMultipartFile() == null || dto.getMultipartFile().isEmpty()) {
            throw invalid("A non-empty conversation file is required");
        }
        handleClaude(user, dto.getMultipartFile());
        return "OK";
    }

    private void handleClaude(User user, MultipartFile file) throws IOException {
        // Validate the complete upload before writes; never mix accounts in a batch.
        Map<String, List<ClaudeConversationJsonDTO>> records = new LinkedHashMap<>();
        try (var input = file.getInputStream();
             var parser = objectMapper.getFactory().createParser(input)) {
            if (parser.nextToken() != JsonToken.START_ARRAY) {
                throw invalid("The extension export must be a JSON array");
            }
            while (parser.nextToken() != JsonToken.END_ARRAY) {
                if (parser.currentToken() == JsonToken.VALUE_NULL) continue;
                if (parser.currentToken() != JsonToken.START_OBJECT) {
                    throw invalid("Expected a conversation object in the export array");
                }
                var source = objectMapper.readValue(parser, ClaudeExtensionConversationDTO.class);
                var conversation = toIngestionDto(source);
                if (conversation.getChatMessages().isEmpty()) continue;
                records.computeIfAbsent(source.getAccountUuid(), ignored -> new ArrayList<>()).add(conversation);
            }
            if (parser.nextToken() != null) throw invalid("Unexpected data after the export array");
        }

        Map<String, AffiliatedEmail> accounts = new LinkedHashMap<>();
        for (String accountUuid : records.keySet()) {
            AffiliatedEmail account = affiliatedEmailsRepo.findByUuid(accountUuid);
            if (account == null) throw invalid("Unknown affiliated Claude account: " + accountUuid);
            LLm llm = llmsRepo.findByAffiliatedEmailObject(account);
            if (llm == null || llm.getProvider() != LlmTypes.CLAUDE || llm.getUser() == null
                    || user.getId() == null || !Objects.equals(llm.getUser().getId(), user.getId())) {
                throw invalid("Claude account does not belong to the requested user: " + accountUuid);
            }
            // Reuse the resolved provider instead of a detached lazy proxy in
            // the subsequent keyword-extraction call.
            account.setLlm(llm);
            accounts.put(accountUuid, account);
        }

        Map<String, List<Conversation>> ingested = new LinkedHashMap<>();
        for (var entry : records.entrySet()) {
            List<Conversation> conversations = new ArrayList<>();
            var accountRecords = entry.getValue();
            for (int start = 0; start < accountRecords.size(); start += BATCH_SIZE) {
                var batch = List.copyOf(accountRecords.subList(start, Math.min(start + BATCH_SIZE, accountRecords.size())));
                log.info("Ingesting Claude extension batch: account={}, conversations={}", entry.getKey(), batch.size());
                conversations.addAll(claudeIngestionService.ingestClaudeConversations(accounts.get(entry.getKey()), batch));
            }
            // An earlier official export may already contain all these messages.
            conversations.removeIf(c -> c.getMessages() == null || c.getMessages().isEmpty());
            if (!conversations.isEmpty()) ingested.put(entry.getKey(), conversations);
        }
        if (ingested.isEmpty()) return;

        List<CompletableFuture<Void>> extractionTasks = new ArrayList<>();
        ingested.forEach((accountUuid, conversations) -> extractionTasks.add(
                claudeIngestionService.keywordExtractionInitiation(accounts.get(accountUuid), conversations)));
        CompletableFuture.allOf(extractionTasks.toArray(CompletableFuture[]::new))
                .whenComplete((ignored, exception) -> {
                    if (exception != null) {
                        log.error("Claude extension keyword extraction failed for user={}", user.getId(), exception);
                        return;
                    }
                    eventPublisher.publishEvent(new GraphFormationInitiationEvent(user.getId()));
                });
    }

    private ClaudeConversationJsonDTO toIngestionDto(ClaudeExtensionConversationDTO source) throws IOException {
        if (source.getConversationUuid() == null || source.getConversationUuid().isBlank()
                || source.getAccountUuid() == null || source.getAccountUuid().isBlank()
                || source.getTree() == null || source.getTree().getMessages() == null) {
            throw invalid("Each conversation requires conversationUuid, accountUuid and tree.messages");
        }
        if (source.getTree().getConversationUuid() != null
                && !source.getConversationUuid().equals(source.getTree().getConversationUuid())) {
            throw invalid("Conversation UUID does not match its message tree");
        }
        List<ClaudeConversationJsonDTO.ChatMessage> messages = new ArrayList<>();
        var reader = objectMapper.readerFor(ClaudeConversationJsonDTO.ChatMessage.class)
                .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        for (var message : source.getTree().getMessages()) {
            if (message == null || message.getUuid() == null || message.getUuid().isBlank()
                    || message.getSender() == null || message.getSender().isBlank() || message.getContent() == null) {
                throw invalid("Each message requires uuid, sender and content");
            }
            if (message.getContent().stream().anyMatch(c -> c == null || c.getType() == null)) {
                throw invalid("Each content block requires a type");
            }
            // Reuse the ingestion DTO's content and attachment schemas. Ignore
            // extension-only display/branching fields without changing the mapper.
            JsonNode messageJson = objectMapper.valueToTree(message);
            messages.add(reader.readValue(messageJson));
        }
        return ClaudeConversationJsonDTO.builder()
                .uuid(source.getConversationUuid())
                .account(ClaudeConversationJsonDTO.Account.builder().uuid(source.getAccountUuid()).build())
                .chatMessages(messages)
                // Browser fetch/write timestamps change without new content and
                // must not alter the shared ingester's conversation hash.
                .createdAt(messages.stream().map(ClaudeConversationJsonDTO.ChatMessage::getCreatedAt)
                        .filter(Objects::nonNull).min(Instant::compareTo).orElse(null))
                .updatedAt(messages.stream().map(m -> m.getUpdatedAt() == null ? m.getCreatedAt() : m.getUpdatedAt())
                        .filter(Objects::nonNull).max(Instant::compareTo).orElse(null))
                .build();
    }

    private CustomException invalid(String message) {
        return new CustomException(message, "INVALID_EXTENSION_EXPORT", 400, null);
    }
}
