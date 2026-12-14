package com.NeuroIndex.parser.service.impl;

import com.NeuroIndex.entity.enums.LlmTypes;
import com.NeuroIndex.entity.models.*;
import com.NeuroIndex.parser.dtos.ClaudeConversationJsonDTO;
import com.NeuroIndex.parser.dtos.ExtensionFileDTO;
import com.NeuroIndex.parser.eventRecords.GraphFormationInitiationEvent;
import com.NeuroIndex.parser.exception.CustomException;
import com.NeuroIndex.parser.repositories.AffiliatedEmailsRepo;
import com.NeuroIndex.parser.repositories.LlmsRepo;
import com.NeuroIndex.parser.repositories.UserRepo;
import com.NeuroIndex.parser.service.ClaudeIngestionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ExtensionFileIngestionServiceImplTest {
    private final ObjectMapper mapper = JsonMapper.builder().addModule(new JavaTimeModule()).build();
    private final UserRepo users = mock(UserRepo.class);
    private final AffiliatedEmailsRepo accounts = mock(AffiliatedEmailsRepo.class);
    private final LlmsRepo llms = mock(LlmsRepo.class);
    private final ClaudeIngestionService ingestion = mock(ClaudeIngestionService.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final ExtensionFileIngestionServiceImpl service = new ExtensionFileIngestionServiceImpl(
            users, mapper, accounts, llms, ingestion, events);
    private User user;
    private AffiliatedEmail account;

    @BeforeEach
    void setUp() {
        user = new User();
        user.setId(7L);
        account = AffiliatedEmail.builder().uuid("account-1").build();
        LLm llm = LLm.builder().provider(LlmTypes.CLAUDE).user(user).build();
        account.setLlm(llm);
        when(users.getUserByEmail("user@example.com")).thenReturn(user);
        when(accounts.findByUuid("account-1")).thenReturn(account);
        when(llms.findByAffiliatedEmailObject(account)).thenReturn(llm);
    }

    // Same layout as the five inspected messages: human/text alternating with
    // assistant/thinking+text. No private conversation text is stored in tests.
    private ObjectNode conversation(String id) throws Exception {
        ObjectNode record = (ObjectNode) mapper.readTree("""
                {"conversationUuid":"placeholder","accountUuid":"account-1",
                 "messageCount":12,"fetchedAt":1796984696420,"writtenAt":1796984699988,
                 "conversationUpdatedAt":1796984696420,"v":"3.2.hub",
                 "tree":{"kind":"hub_transcript","v":2,"messages":[]}}
                """);
        record.put("conversationUuid", id);
        var tree = (ObjectNode) record.path("tree");
        tree.put("conversationUuid", id);
        var messages = tree.putArray("messages");
        for (int i = 0; i < 5; i++) {
            var message = messages.addObject();
            message.put("uuid", "message-" + i);
            message.put("sender", i % 2 == 0 ? "human" : "assistant");
            message.put("index", i);
            message.put("parent_message_uuid", "message-" + (i - 1));
            message.put("created_at", "2026-11-21T16:16:00.036Z");
            message.put("updated_at", "2026-11-21T17:20:49.846Z");
            message.put("nOptions", 1);
            message.put("selectedOption", 0);
            message.putArray("siblingUuids").add("message-" + i);
            message.putArray("attachments").addObject().put("file_name", "notes.txt").put("future_field", true);
            message.putArray("files");
            message.putArray("files_v2");
            message.putArray("sync_sources");
            var content = message.putArray("content");
            if (i % 2 == 1) {
                var thinking = content.addObject().put("type", "thinking").put("thinking", "");
                thinking.putArray("summaries").addObject().put("summary", "Checking SQL syntax.");
            }
            content.addObject().put("type", "text").put("text", "SELECT " + i + ";\n").put("stopped", true);
        }
        return record;
    }

    private void upload(String json) throws Exception {
        service.parseConversationFile(ExtensionFileDTO.builder().email("user@example.com")
                .llmType(LlmTypes.CLAUDE).multipartFile(new MockMultipartFile("file", "claude.json",
                        "application/json", json.getBytes(StandardCharsets.UTF_8))).build());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private ArgumentCaptor<List<ClaudeConversationJsonDTO>> batches() {
        return ArgumentCaptor.forClass((Class) List.class);
    }

    private Conversation savedConversation() {
        return Conversation.builder().messages(List.of(Message.builder().build())).build();
    }

    @Test
    void mapsExtensionTreeAndAccountToExistingIngestionContract() throws Exception {
        upload("[" + conversation("conversation-1") + "]");
        var batches = batches();
        verify(ingestion).ingestClaudeConversations(eq(account), batches.capture());
        var dto = batches.getValue().getFirst();
        assertThat(dto.getUuid()).isEqualTo("conversation-1");
        assertThat(dto.getAccount().getUuid()).isEqualTo("account-1");
        assertThat(dto.getChatMessages()).hasSize(5);
        for (int i = 0; i < 5; i++) {
            var message = dto.getChatMessages().get(i);
            assertThat(message.getUuid()).isEqualTo("message-" + i);
            assertThat(message.getIndex()).isEqualTo(i);
            assertThat(message.getParentMessageUuid()).isEqualTo("message-" + (i - 1));
            assertThat(message.getContent().getLast().getText()).isEqualTo("SELECT " + i + ";\n");
            assertThat(message.getAttachments().getFirst().getFileName()).isEqualTo("notes.txt");
        }
        assertThat(dto.getCreatedAt()).isEqualTo(Instant.parse("2026-11-21T16:16:00.036Z"));
        assertThat(dto.getUpdatedAt()).isEqualTo(Instant.parse("2026-11-21T17:20:49.846Z"));
        verifyNoInteractions(events);
    }

    @Test
    void browserRefreshDoesNotChangeNormalizedConversation() throws Exception {
        var source = conversation("conversation-1");
        upload("[" + source + "]");
        source.put("fetchedAt", 999L).put("writtenAt", 888L).put("conversationUpdatedAt", 777L);
        upload("[" + source + "]");
        var batches = batches();
        verify(ingestion, times(2)).ingestClaudeConversations(eq(account), batches.capture());
        JsonNode first = mapper.valueToTree(batches.getAllValues().get(0));
        JsonNode second = mapper.valueToTree(batches.getAllValues().get(1));
        assertThat(first).isEqualTo(second);
    }

    @Test
    void flushesFinalPartialBatchWithoutDiscardingRecords() throws Exception {
        var input = mapper.createArrayNode();
        for (int i = 0; i < 21; i++) input.add(conversation("conversation-" + i));
        upload(input.toString());
        var batches = batches();
        verify(ingestion, times(2)).ingestClaudeConversations(eq(account), batches.capture());
        assertThat(batches.getAllValues().get(0)).hasSize(20);
        assertThat(batches.getAllValues().get(1)).hasSize(1);
    }

    @Test
    void publishesGraphEventOnlyAfterSuccessfulExtraction() throws Exception {
        var completion = new CompletableFuture<Void>();
        when(ingestion.ingestClaudeConversations(eq(account), anyList())).thenReturn(List.of(savedConversation()));
        when(ingestion.keywordExtractionInitiation(eq(account), anyList())).thenReturn(completion);
        upload("[" + conversation("conversation-1") + "]");
        verifyNoInteractions(events);
        completion.complete(null);
        verify(events).publishEvent(new GraphFormationInitiationEvent(7L));
    }

    @Test
    void extractionFailureDoesNotRebuildGraph() throws Exception {
        when(ingestion.ingestClaudeConversations(eq(account), anyList())).thenReturn(List.of(savedConversation()));
        when(ingestion.keywordExtractionInitiation(eq(account), anyList()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("extraction failed")));
        upload("[" + conversation("conversation-1") + "]");
        verifyNoInteractions(events);
    }

    @Test
    void skipsGraphForAlreadyIngestedMessagesAndEmptyInput() throws Exception {
        when(ingestion.ingestClaudeConversations(eq(account), anyList()))
                .thenReturn(List.of(Conversation.builder().messages(List.of()).build()));
        upload("[" + conversation("conversation-1") + "]");
        upload("[null]");
        upload("[]");
        verify(ingestion, never()).keywordExtractionInitiation(any(), anyList());
        verifyNoInteractions(events);
    }

    @Test
    void rejectsUnknownOrForeignAccountBeforeIngestion() throws Exception {
        var source = conversation("conversation-1");
        source.put("accountUuid", "unknown");
        assertThatThrownBy(() -> upload("[" + source + "]")).isInstanceOf(CustomException.class);
        User otherUser = new User();
        otherUser.setId(9L);
        when(llms.findByAffiliatedEmailObject(account))
                .thenReturn(LLm.builder().provider(LlmTypes.CLAUDE).user(otherUser).build());
        assertThatThrownBy(() -> upload("[" + conversation("conversation-1") + "]"))
                .isInstanceOf(CustomException.class);
        verifyNoInteractions(ingestion, events);
    }

    @Test
    void invalidLaterRecordDoesNotPartiallyIngestUpload() throws Exception {
        assertThatThrownBy(() -> upload("[" + conversation("conversation-1") + ",{}]"))
                .isInstanceOf(CustomException.class);
        assertThatThrownBy(() -> upload("[" + conversation("conversation-1") + ","))
                .isInstanceOf(java.io.IOException.class);
        verifyNoInteractions(ingestion, events);
    }

    @Test
    void groupsDifferentAccountsAndWaitsForAllExtractions() throws Exception {
        var second = AffiliatedEmail.builder().uuid("account-2").llm(account.getLlm()).build();
        when(accounts.findByUuid("account-2")).thenReturn(second);
        when(llms.findByAffiliatedEmailObject(second)).thenReturn(account.getLlm());
        when(ingestion.ingestClaudeConversations(any(), anyList())).thenReturn(List.of(savedConversation()));
        var firstDone = new CompletableFuture<Void>();
        var secondDone = new CompletableFuture<Void>();
        when(ingestion.keywordExtractionInitiation(eq(account), anyList())).thenReturn(firstDone);
        when(ingestion.keywordExtractionInitiation(eq(second), anyList())).thenReturn(secondDone);
        var record = conversation("conversation-2").put("accountUuid", "account-2");
        upload("[" + conversation("conversation-1") + "," + record + "]");
        var batches = batches();
        verify(ingestion).ingestClaudeConversations(eq(second), batches.capture());
        assertThat(batches.getValue().getFirst().getAccount().getUuid()).isEqualTo("account-2");
        firstDone.complete(null);
        verifyNoInteractions(events);
        secondDone.complete(null);
        verify(events).publishEvent(new GraphFormationInitiationEvent(7L));
    }
}
