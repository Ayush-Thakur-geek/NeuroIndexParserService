package com.NeuroIndex.parser.listners;

import com.NeuroIndex.parser.dtos.LuceneKeywordExtractDTO;
import com.NeuroIndex.parser.eventRecords.KeywordExtractionEvent;
import com.NeuroIndex.parser.service.KeyWordExtractionService;
import com.NeuroIndex.parser.service.impl.GraphCountRunService;
import com.NeuroIndex.parser.eventRecords.GraphFormationInitiationEvent;
import org.springframework.context.ApplicationEventPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.log4j.Log4j2;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;

@Component
@RequiredArgsConstructor
@Log4j2
public class KeywordExtractionListener {

    private final KeyWordExtractionService keyWordExtractionService;
    private final GraphCountRunService graphRuns;
    private final ApplicationEventPublisher publisher;
    private static final int BATCH_SIZE = 50;

    @Async("keywordExtractionExecutor")
    @TransactionalEventListener(
            phase = TransactionPhase.AFTER_COMMIT
    )
    public void handleKeywordExtraction(
            KeywordExtractionEvent event
    ) {

        List<LuceneKeywordExtractDTO> tasks = event.tasks();
        if (tasks == null || tasks.isEmpty()) return;
        Long userId = tasks.getFirst().getUserId();
        if (tasks.stream().anyMatch(task -> !java.util.Objects.equals(userId, task.getUserId()))) {
            throw new IllegalArgumentException("Keyword extraction event must contain one user");
        }
        var runId = graphRuns.begin(userId, tasks.stream().map(LuceneKeywordExtractDTO::getSemanticFragmentId).toList());
        tasks.forEach(task -> task.setGraphRunId(runId));

        for (int i = 0; i < tasks.size(); i += BATCH_SIZE) {

            int end =
                    Math.min(i + BATCH_SIZE, tasks.size());

            List<LuceneKeywordExtractDTO> batch =
                    tasks.subList(i, end);

            try {

                keyWordExtractionService
                        .extractingKeyWords(batch);

            } catch (Exception e) {

                log.error(
                        "Keyword extraction batch failed",
                        e
                );
                return; // Leave the incomplete run unapplied and retain its counters.
            }

        }
        try {
            graphRuns.seal(userId, runId);
            publisher.publishEvent(new GraphFormationInitiationEvent(userId));
        } catch (Exception e) {
            log.error("Could not seal graph count run {}", runId, e);
        }
    }
}
