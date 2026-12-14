package com.NeuroIndex.parser.service.impl;

import com.NeuroIndex.parser.helperClasses.GraphRunCounterStore;
import com.NeuroIndex.parser.persistence.GraphCountRun;
import com.NeuroIndex.parser.repositories.GraphCountRunRepo;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.util.UUID;
import java.util.List;
import java.util.HashSet;
import com.fasterxml.jackson.core.type.TypeReference;

@Service
@RequiredArgsConstructor
public class GraphCountRunService {
    private final GraphCountRunRepo runs;
    private final GraphRunCounterStore counters;
    private final ObjectMapper mapper;

    @Transactional
    public UUID begin(Long userId, List<Long> fragmentIds) {
        var run = new GraphCountRun(userId);
        try {
            run.setExpectedFragmentsJson(mapper.writeValueAsString(fragmentIds.stream().distinct().toList()));
        } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
        runs.saveAndFlush(run);
        counters.open(userId, run.getId());
        return run.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void seal(Long userId, UUID runId) throws JsonProcessingException {
        var run = runs.findForUpdate(runId).orElseThrow();
        if (!run.getUserId().equals(userId)) throw new IllegalArgumentException("Graph run user mismatch");
        if (run.getState() != GraphCountRun.State.COLLECTING) return;
        // Redis sealing is atomic with respect to record(). Persisting this
        // snapshot lets an application retry survive deletion of Redis keys.
        var snapshot = counters.seal(userId, runId);
        var expected = mapper.readValue(run.getExpectedFragmentsJson(), new TypeReference<List<Long>>() {});
        if (!snapshot.keySet().equals(new HashSet<>(expected))) {
            throw new IllegalStateException("Incomplete graph run: expected " + expected.size()
                    + " fragments, found " + snapshot.size() + "; no counts were applied");
        }
        run.setFragmentsJson(mapper.writeValueAsString(snapshot));
        run.setState(GraphCountRun.State.READY);
        runs.save(run);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void cleanup(Long userId, UUID runId) {
        var run = runs.findForUpdate(runId).orElseThrow();
        if (!run.getUserId().equals(userId)) throw new IllegalArgumentException("Graph run user mismatch");
        if (run.getState() != GraphCountRun.State.APPLIED || !run.isCleanupPending()) return;
        counters.cleanup(userId, runId);
        run.setCleanupPending(false);
        runs.save(run);
    }
}
