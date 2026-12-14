package com.NeuroIndex.parser.persistence;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** A semantic fragment is immutable; a changed message produces new fragments. */
@Entity
@Table(name = "graph_counted_fragment")
@Getter @NoArgsConstructor
public class GraphCountedFragment {
    @Id private Long fragmentId;
    @Column(nullable = false) private Long userId;
    public GraphCountedFragment(Long fragmentId, Long userId) {
        this.fragmentId = fragmentId;
        this.userId = userId;
    }
}
