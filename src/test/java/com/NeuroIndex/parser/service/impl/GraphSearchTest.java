package com.NeuroIndex.parser.service.impl;

import com.NeuroIndex.entity.domainObjects.SemanticUnit;
import com.NeuroIndex.entity.models.SemanticEdge;
import com.NeuroIndex.entity.models.SemanticFragment;
import com.NeuroIndex.entity.models.SemanticFragmentNode;
import com.NeuroIndex.entity.models.SemanticNode;
import com.NeuroIndex.parser.helperClasses.SearchJobStore;
import com.NeuroIndex.parser.repositories.SemanticEdgeRepo;
import com.NeuroIndex.parser.repositories.SemanticFragmentNodeRepo;
import com.NeuroIndex.parser.repositories.SemanticFragmentRepo;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.LongPoint;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.search.SearcherManager;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.Collection;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.NeuroIndex.parser.service.impl.SearchServiceImpl.edgeWeight;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class GraphSearchTest {
    private final SemanticNode root = node(1, "redis caching");
    private final SemanticNode other = node(2, "redis locks");

    @Test
    void eitherSignalCanWinWithoutTheOther() {
        double strongDirect = edgeWeight(edge(root, other, 10, null), 100);
        double weakDirect = edgeWeight(edge(root, other, 2, null), 100);
        double indirect = edgeWeight(edge(root, other, 0, 0.75f), 100);

        assertThat(weakDirect).isPositive().isLessThan(indirect);
        assertThat(indirect).isEqualTo(0.75).isLessThan(strongDirect);
        assertThat(edgeWeight(edge(root, other, 2, 0.75f), 100)).isEqualTo(indirect);
        assertThat(edgeWeight(edge(root, other, 10, 0.75f), 100)).isEqualTo(strongDirect);
    }

    @Test
    void overlapSurvivesNegativeOrUndefinedNpmi() {
        root.setFragmentCount(20);
        other.setFragmentCount(20);
        assertThat(edgeWeight(edge(root, other, 1, null), 100)).isZero();
        assertThat(edgeWeight(edge(root, other, 1, 0.5f), 100)).isEqualTo(0.5);
        assertThat(edgeWeight(edge(root, other, 20, 0.5f), 20)).isEqualTo(0.5);
    }

    @Test
    void unusableOverlapCannotCreateAnEdgeOrSuppressValidDirectEvidence() {
        for (Float overlap : new Float[]{null, 0f, -0.1f, 1.1f, Float.NaN, Float.POSITIVE_INFINITY}) {
            assertThat(edgeWeight(edge(root, other, 0, overlap), 100)).isZero();
            assertThat(edgeWeight(edge(root, other, 2, overlap), 100)).isPositive();
        }
        var unsupported = edge(root, other, 0, 1f);
        unsupported.setSharedKeywordCount(0);
        assertThat(edgeWeight(unsupported, 100)).isZero();
        assertThatThrownBy(() -> edgeWeight(edge(root, other, 11, 1f), 100))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Invalid NPMI counts");
    }

    @Test
    void indirectNeighborDisplacesWeakDirectHitAndReachesFinalMessages() throws Exception {
        var strong = node(3, "cache expiry");
        var weak = node(4, "unrelated");
        var bridge = node(5, "redis server");
        var foreign = node(6, "other user");
        foreign.setUserId(2L);
        var results = refine(List.of(
                edge(root, weak, 2, null),
                edge(root, strong, 10, null),
                edge(root, other, 4, null),
                edge(bridge, root, 0, 0.75f),
                edge(root, foreign, 0, 1f)));
        // Only the seed matched Lucene. The other messages came through the
        // shared top-three neighbor list, with the indirect link in the middle.
        assertThat(results).containsExactly(1L, 3L, 5L, 2L);
    }

    @Test
    void equalOverlapPrefersQueryTermsAndFullOverlapCyclesTerminate() throws Exception {
        var results = refine(List.of(
                edge(root, node(2, "cache server"), 0, 1f),
                edge(root, node(3, "cache clients"), 0, 1f),
                edge(root, node(4, "cache protocol"), 0, 1f),
                edge(root, node(5, "redis locks"), 0, 1f)));
        assertThat(results).containsExactly(1L, 2L, 3L, 5L);
    }

    private List<Long> refine(List<SemanticEdge> graph) throws Exception {
        var fragments = mock(SemanticFragmentRepo.class);
        var mappings = mock(SemanticFragmentNodeRepo.class);
        var edges = mock(SemanticEdgeRepo.class);
        var tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        var seed = new SemanticFragment();
        seed.setId(1L);
        when(fragments.countByUserId(1L)).thenReturn(100L);
        when(mappings.findSeedMappings(eq(1L), anyCollection())).thenReturn(List.of(
                SemanticFragmentNode.builder().node(root).fragment(seed).build()));
        when(edges.findAllConnectedToNodes(eq(1L), anyCollection())).thenAnswer(call -> {
            Collection<Long> ids = call.getArgument(1);
            return graph.stream().filter(edge -> ids.contains(edge.getSourceNode().getId())
                    || ids.contains(edge.getTargetNode().getId())).toList();
        });
        // The fixture has one fragment and one message per node, with matching IDs.
        when(mappings.findGraphPostings(eq(1L), anyCollection())).thenAnswer(call ->
                call.<Collection<Long>>getArgument(1).stream().map(Posting::new).toList());
        when(fragments.findSearchMessageLinks(eq(1L), anyCollection())).thenAnswer(call ->
                call.<Collection<Long>>getArgument(1).stream().map(Posting::new).toList());
        when(fragments.findSearchMessageContents(eq(1L), anyCollection())).thenAnswer(call ->
                call.<Collection<Long>>getArgument(1).stream().map(Posting::new).toList());

        try (var directory = new ByteBuffersDirectory();
             var analyzer = new StandardAnalyzer();
             var writer = new IndexWriter(directory, new IndexWriterConfig(analyzer));
             var manager = new SearcherManager(writer, null);
             var executor = Executors.newSingleThreadExecutor()) {
            Document document = new Document();
            document.add(new LongPoint("userId", 1L));
            document.add(new StoredField("semanticFragmentId_store", 1L));
            document.add(new TextField("body", "redis caching", Field.Store.NO));
            writer.addDocument(document);
            writer.commit();
            var search = new SearchServiceImpl(manager, analyzer, fragments, new SearchJobStore(executor),
                    mappings, edges, tx);
            var initial = search.fastSearch("Redis", 1L);
            assertThat(initial.results()).extracting(SearchServiceImpl.MessageSearchResponse::messageId)
                    .containsExactly(1L);
            executor.submit(() -> {}).get(5, TimeUnit.SECONDS);
            var refined = search.getRefinement(1L, initial.searchId());
            assertThat(refined.status()).isEqualTo(SearchJobStore.Status.COMPLETED);
            return refined.results().stream().map(SearchServiceImpl.MessageSearchResponse::messageId).toList();
        }
    }

    private record Posting(Long id) implements SemanticFragmentNodeRepo.GraphPosting,
            SemanticFragmentRepo.FragmentMessageLink, SemanticFragmentRepo.SearchMessageContent {
        public Long getFragmentId() { return id; }
        public Long getMappingId() { return id; }
        public Long getNodeId() { return id; }
        public Long getMessageId() { return id; }
        public List<SemanticUnit> getMessageContent() { return List.of(); }
    }

    private static SemanticNode node(long id, String label) {
        var node = SemanticNode.builder().label(label).fragmentCount(10).userId(1L).build();
        node.setId(id);
        return node;
    }

    private static SemanticEdge edge(SemanticNode from, SemanticNode to, long count, Float overlap) {
        return SemanticEdge.builder().sourceNode(from).targetNode(to).cooccurrenceCount(count)
                .sharedKeywordCount(overlap == null ? 0 : 3).overlapScore(overlap).build();
    }
}
