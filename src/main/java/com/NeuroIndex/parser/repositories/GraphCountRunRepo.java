package com.NeuroIndex.parser.repositories;

import com.NeuroIndex.parser.persistence.GraphCountRun;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.util.*;

public interface GraphCountRunRepo extends JpaRepository<GraphCountRun, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from GraphCountRun r where r.id = :id")
    Optional<GraphCountRun> findForUpdate(@Param("id") UUID id);
    List<GraphCountRun> findByUserIdAndStateOrderByCreatedAtAsc(Long userId, GraphCountRun.State state);
    List<GraphCountRun> findByStateOrderByCreatedAtAsc(GraphCountRun.State state);
    List<GraphCountRun> findByCleanupPendingTrueOrderByCreatedAtAsc();
}
