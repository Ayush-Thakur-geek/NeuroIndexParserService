package com.NeuroIndex.parser.service.impl;

import com.NeuroIndex.entity.models.*;
import com.NeuroIndex.parser.dtos.LuceneKeywordExtractDTO;
import com.NeuroIndex.parser.repositories.*;
import com.NeuroIndex.parser.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ClaudeGraphCountRunTest {
    private final KeyWordExtractionService extraction = mock(KeyWordExtractionService.class);
    private final GraphCountRunService runs = mock(GraphCountRunService.class);
    private final ClaudeIngestionServiceImpl ingestion = new ClaudeIngestionServiceImpl(
            mock(ConversationRepo.class), mock(MessageRepo.class), mock(AffiliatedEmailsRepo.class), new ObjectMapper(),
            mock(SemanticFragmentationService.class), extraction, mock(ApplicationEventPublisher.class), Runnable::run,
            mock(SemanticFragmentRepo.class), mock(EntityManager.class), mock(JdbcTemplate.class), runs);

    private AffiliatedEmail account() {
        User user = new User(); user.setId(1L);
        LLm llm = LLm.builder().user(user).build(); llm.setId(2L);
        return AffiliatedEmail.builder().llm(llm).build();
    }
    private List<Conversation> conversations() {
        SemanticFragment fragment = new SemanticFragment(); fragment.setId(3L);
        Message message = Message.builder().semanticFragments(List.of(fragment)).build(); message.setId(4L);
        Conversation conversation = Conversation.builder().messages(List.of(message)).build(); conversation.setId(5L);
        return List.of(conversation);
    }

    @Test @SuppressWarnings({"unchecked", "rawtypes"})
    void successfulExtractionPropagatesRunIdAndSealsAfterWork() throws Exception {
        UUID run = UUID.randomUUID();
        when(runs.begin(1L, List.of(3L))).thenReturn(run);
        ingestion.keywordExtractionInitiation(account(), conversations()).join();
        ArgumentCaptor<List<LuceneKeywordExtractDTO>> batch = ArgumentCaptor.forClass((Class) List.class);
        var order = inOrder(runs, extraction);
        order.verify(runs).begin(1L, List.of(3L));
        order.verify(extraction).extractingKeyWords(batch.capture());
        order.verify(runs).seal(1L, run);
        assertThat(batch.getValue().getFirst().getGraphRunId()).isEqualTo(run);
    }

    @Test void failedExtractionNeverSealsItsRun() throws Exception {
        when(runs.begin(any(), anyList())).thenReturn(UUID.randomUUID());
        doThrow(new IllegalStateException("extraction failed")).when(extraction).extractingKeyWords(anyList());
        assertThatThrownBy(() -> ingestion.keywordExtractionInitiation(account(), conversations()).join())
                .hasRootCauseMessage("extraction failed");
        verify(runs, never()).seal(any(), any());
    }
}
