package com.NeuroIndex.parser.service.impl;

import com.NeuroIndex.entity.models.*;
import com.NeuroIndex.parser.dtos.PhraseToNodeDTO;
import com.NeuroIndex.parser.helperClasses.GraphRunCounterStore;
import com.NeuroIndex.parser.listners.GraphCountsCleanupListener;
import com.NeuroIndex.parser.persistence.GraphCountRun;
import com.NeuroIndex.parser.repositories.*;
import com.NeuroIndex.parser.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactoryBean;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.*;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import redis.clients.jedis.UnifiedJedis;
import javax.sql.DataSource;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

@SpringJUnitConfig(GraphCountTransactionTest.Config.class)
class GraphCountTransactionTest {
    @Autowired GraphCountRunService lifecycle;
    @Autowired GraphFormationService graph;
    @Autowired GraphCountRunRepo runs;
    @Autowired GraphCountedFragmentRepo counted;
    @Autowired GraphRunCounterStore counters;
    @Autowired SemanticEdgeRepo edges;
    @Autowired SemanticNodeRepo nodes;
    @Autowired SemanticFragmentRepo fragments;
    @Autowired SemanticFragmentNodeRepo mappings;
    @Autowired UserRepo users;
    SemanticEdge edge;

    @BeforeEach void setup() {
        runs.deleteAllInBatch();
        counted.deleteAllInBatch();
        reset(counters, edges, nodes, fragments, mappings, users);
        User user = new User(); user.setId(1L);
        when(users.lockForGraphUpdate(1L)).thenReturn(Optional.of(user));
        SemanticNode a = SemanticNode.builder().userId(1L).label("alpha").fragmentCount(5).build(); a.setId(10L);
        SemanticNode b = SemanticNode.builder().userId(1L).label("beta").fragmentCount(5).build(); b.setId(20L);
        when(nodes.findAllByUserId(1L)).thenReturn(List.of(a, b));
        edge = SemanticEdge.builder().sourceNode(a).targetNode(b).cooccurrenceCount(5L).build(); edge.setId(30L);
        when(edges.findAllBySourceNode_UserId(1L)).thenReturn(List.of(edge));
        var first = new SemanticFragment(); first.setId(1L);
        var second = new SemanticFragment(); second.setId(2L);
        when(fragments.findAllByUserId(1L)).thenReturn(List.of(first, second));
    }

    UUID ready(Long fragmentId) throws Exception {
        UUID id = lifecycle.begin(1L, List.of(fragmentId));
        when(counters.seal(1L, id)).thenReturn(Map.of(fragmentId, List.of(
                new PhraseToNodeDTO(1L, "alpha", "a"), new PhraseToNodeDTO(1L, "beta", "b"))));
        lifecycle.seal(1L, id);
        return id;
    }

    @Test void incrementsOnceAndCleansOnlyAfterCommittedAppliedMarker() throws Exception {
        UUID id = ready(1L);
        doAnswer(call -> {
            assertThat(runs.findById(id).orElseThrow().getState()).isEqualTo(GraphCountRun.State.APPLIED);
            assertThat(counted.existsById(1L)).isTrue();
            return null;
        }).when(counters).cleanup(1L, id);
        graph.initiateGraphFormation(1L);
        assertThat(edge.getCooccurrenceCount()).isEqualTo(6L);
        assertThat(runs.findById(id).orElseThrow().isCleanupPending()).isFalse();
        graph.initiateGraphFormation(1L);
        assertThat(edge.getCooccurrenceCount()).isEqualTo(6L);
        verify(counters, times(1)).cleanup(1L, id);
    }

    @Test void rollbackRetainsRunAndDoesNotCleanRedis() throws Exception {
        UUID id = ready(1L);
        doThrow(new IllegalStateException("database write failed")).when(edges).saveAll(any());
        assertThatThrownBy(() -> graph.initiateGraphFormation(1L)).hasMessageContaining("database write failed");
        assertThat(runs.findById(id).orElseThrow().getState()).isEqualTo(GraphCountRun.State.READY);
        assertThat(counted.existsById(1L)).isFalse();
        verify(counters, never()).cleanup(any(), any());
    }

    @Test void failedCleanupCanRetryWithoutReapplyingDelta() throws Exception {
        UUID id = ready(1L);
        doThrow(new IllegalStateException("Redis unavailable")).when(counters).cleanup(1L, id);
        graph.initiateGraphFormation(1L);
        assertThat(runs.findById(id).orElseThrow().getState()).isEqualTo(GraphCountRun.State.APPLIED);
        assertThat(runs.findById(id).orElseThrow().isCleanupPending()).isTrue();
        graph.initiateGraphFormation(1L);
        assertThat(edge.getCooccurrenceCount()).isEqualTo(6L);
        doNothing().when(counters).cleanup(1L, id);
        lifecycle.cleanup(1L, id);
        assertThat(runs.findById(id).orElseThrow().isCleanupPending()).isFalse();
        assertThat(edge.getCooccurrenceCount()).isEqualTo(6L);
    }

    @Test void overlappingRunsDeduplicateFragmentsButKeepNewContributions() throws Exception {
        UUID first = ready(1L), duplicate = ready(1L), second = ready(2L);
        graph.initiateGraphFormation(1L);
        assertThat(edge.getCooccurrenceCount()).isEqualTo(7L);
        assertThat(counted.count()).isEqualTo(2L);
        for (UUID id : List.of(first, duplicate, second)) verify(counters).cleanup(1L, id);
    }

    @Test void missingRedisEvidenceNeverBecomesAnAppliedRun() throws Exception {
        UUID id = lifecycle.begin(1L, List.of(1L));
        when(counters.seal(1L, id)).thenReturn(Map.of());
        assertThatThrownBy(() -> lifecycle.seal(1L, id)).hasMessageContaining("Incomplete graph run");
        assertThat(runs.findById(id).orElseThrow().getState()).isEqualTo(GraphCountRun.State.COLLECTING);
        graph.initiateGraphFormation(1L);
        assertThat(edge.getCooccurrenceCount()).isEqualTo(5L);
        verify(counters, never()).cleanup(any(), any());
    }

    @Test void cleanupCannotRemoveUnappliedRun() throws Exception {
        UUID id = ready(1L);
        lifecycle.cleanup(1L, id);
        verify(counters, never()).cleanup(any(), any());
    }

    @Configuration @EnableTransactionManagement(proxyTargetClass = true)
    static class Config {
        @Bean DataSource dataSource() {
            return new DriverManagerDataSource("jdbc:h2:mem:graphcounts;DB_CLOSE_DELAY=-1", "sa", "");
        }
        @Bean LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource ds) {
            var factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(ds);
            factory.setPackagesToScan("com.NeuroIndex.parser.persistence");
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "create-drop"));
            return factory;
        }
        @Bean PlatformTransactionManager transactionManager(EntityManagerFactory emf) { return new JpaTransactionManager(emf); }
        @Bean JpaRepositoryFactoryBean<GraphCountRunRepo, GraphCountRun, UUID> runs(EntityManagerFactory emf) {
            var factory = new JpaRepositoryFactoryBean<GraphCountRunRepo, GraphCountRun, UUID>(GraphCountRunRepo.class);
            factory.setEntityManager(SharedEntityManagerCreator.createSharedEntityManager(emf)); return factory;
        }
        @Bean JpaRepositoryFactoryBean<GraphCountedFragmentRepo, com.NeuroIndex.parser.persistence.GraphCountedFragment, Long> counted(EntityManagerFactory emf) {
            var factory = new JpaRepositoryFactoryBean<GraphCountedFragmentRepo, com.NeuroIndex.parser.persistence.GraphCountedFragment, Long>(GraphCountedFragmentRepo.class);
            factory.setEntityManager(SharedEntityManagerCreator.createSharedEntityManager(emf)); return factory;
        }
        @Bean ObjectMapper mapper() { return new ObjectMapper(); }
        @Bean GraphRunCounterStore counters() { return mock(GraphRunCounterStore.class); }
        @Bean UnifiedJedis jedis() { return mock(UnifiedJedis.class); }
        @Bean SemanticFragmentRepo fragments() { return mock(SemanticFragmentRepo.class); }
        @Bean SemanticNodeRepo nodes() { return mock(SemanticNodeRepo.class); }
        @Bean SemanticFragmentNodeRepo mappings() { return mock(SemanticFragmentNodeRepo.class); }
        @Bean SemanticEdgeRepo edges() { return mock(SemanticEdgeRepo.class); }
        @Bean UserRepo users() { return mock(UserRepo.class); }
        @Bean GraphCountRunService lifecycle(GraphCountRunRepo runs, GraphRunCounterStore counters, ObjectMapper mapper) {
            return new GraphCountRunService(runs, counters, mapper);
        }
        @Bean GraphCountsCleanupListener listener(GraphCountRunService lifecycle) { return new GraphCountsCleanupListener(lifecycle); }
        @Bean GraphFormationService graph(UnifiedJedis jedis, SemanticFragmentRepo fragments, SemanticNodeRepo nodes,
                SemanticFragmentNodeRepo mappings, SemanticEdgeRepo edges, ObjectMapper mapper, GraphRunCounterStore counters,
                GraphCountRunRepo runs, GraphCountedFragmentRepo counted, UserRepo users, ApplicationEventPublisher publisher) {
            return new GraphFormationServiceImpl(jedis, fragments, nodes, mappings, edges, mapper,
                    mock(HashingSHA256Service.class), counters, runs, counted, users, publisher);
        }
    }
}
