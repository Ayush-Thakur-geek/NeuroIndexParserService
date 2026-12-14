package com.NeuroIndex.parser.eventRecords;

import java.util.UUID;

public record GraphCountsAppliedEvent(Long userId, UUID runId) { }
