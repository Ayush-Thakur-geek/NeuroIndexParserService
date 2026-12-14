package com.NeuroIndex.parser.persistence;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "graph_count_run", indexes = {
        @Index(name = "idx_graph_run_state_user", columnList = "state,user_id"),
        @Index(name = "idx_graph_run_cleanup", columnList = "cleanup_pending")})
@Getter @Setter @NoArgsConstructor
public class GraphCountRun {
    public enum State { COLLECTING, READY, APPLIED }
    @Id private UUID id;
    @Column(name = "user_id", nullable = false) private Long userId;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private State state;
    @Column(columnDefinition = "text") private String fragmentsJson;
    @Column(columnDefinition = "text", nullable = false) private String expectedFragmentsJson;
    @Column(name = "cleanup_pending", nullable = false) private boolean cleanupPending;
    @Column(nullable = false) private Instant createdAt;

    public GraphCountRun(Long userId) {
        id = UUID.randomUUID();
        this.userId = userId;
        state = State.COLLECTING;
        createdAt = Instant.now();
    }
}
