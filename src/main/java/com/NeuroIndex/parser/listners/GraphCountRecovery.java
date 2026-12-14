package com.NeuroIndex.parser.listners;

import com.NeuroIndex.parser.helperClasses.GraphRunCounterStore;
import com.NeuroIndex.parser.persistence.GraphCountRun;
import com.NeuroIndex.parser.repositories.GraphCountRunRepo;
import com.NeuroIndex.parser.service.GraphFormationService;
import com.NeuroIndex.parser.service.impl.GraphCountRunService;
import lombok.RequiredArgsConstructor;
import lombok.extern.log4j.Log4j2;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component @RequiredArgsConstructor @Log4j2
public class GraphCountRecovery {
    private final GraphCountRunRepo repository;
    private final GraphRunCounterStore counters;
    private final GraphCountRunService runs;
    private final GraphFormationService graph;

    @Scheduled(fixedDelayString = "${graph.counts.recovery-delay-ms:60000}")
    public void recover() {
        for (var run : repository.findByStateOrderByCreatedAtAsc(GraphCountRun.State.COLLECTING)) {
            try {
                // Only a completed extraction can seal a run; never apply a
                // partial collection simply because a process stopped.
                if (counters.isSealed(run.getUserId(), run.getId())) runs.seal(run.getUserId(), run.getId());
            } catch (Exception e) { log.warn("Could not recover sealed graph run {}", run.getId(), e); }
        }
        repository.findByStateOrderByCreatedAtAsc(GraphCountRun.State.READY).stream()
                .map(GraphCountRun::getUserId).distinct().forEach(userId -> {
                    try { graph.initiateGraphFormation(userId); }
                    catch (Exception e) { log.warn("Graph count retry failed for user {}", userId, e); }
                });
        for (var run : repository.findByCleanupPendingTrueOrderByCreatedAtAsc()) {
            try { runs.cleanup(run.getUserId(), run.getId()); }
            catch (Exception e) { log.warn("Graph count cleanup retry failed for run {}", run.getId(), e); }
        }
    }
}
