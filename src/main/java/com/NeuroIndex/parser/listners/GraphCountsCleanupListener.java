package com.NeuroIndex.parser.listners;

import com.NeuroIndex.parser.eventRecords.GraphCountsAppliedEvent;
import com.NeuroIndex.parser.service.impl.GraphCountRunService;
import lombok.RequiredArgsConstructor;
import lombok.extern.log4j.Log4j2;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.*;

@Component @RequiredArgsConstructor @Log4j2
public class GraphCountsCleanupListener {
    private final GraphCountRunService runs;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterCommit(GraphCountsAppliedEvent event) {
        try {
            runs.cleanup(event.userId(), event.runId());
        } catch (Exception failure) {
            log.warn("Graph run {} committed; Redis cleanup will be retried", event.runId(), failure);
        }
    }
}
