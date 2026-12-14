package com.NeuroIndex.parser.aspects;

import com.NeuroIndex.parser.helperClasses.SearchJobStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class TimeMonitorAspectTest {
    @TempDir Path directory;
    private final ObjectMapper mapper = new ObjectMapper();

    private ProceedingJoinPoint invocation(String name, Object... args) throws Exception {
        var method = java.util.Arrays.stream(Endpoints.class.getDeclaredMethods())
                .filter(candidate -> candidate.getName().equals(name)).findFirst().orElseThrow();
        var signature = mock(MethodSignature.class);
        when(signature.getMethod()).thenReturn(method);
        when(signature.getName()).thenReturn(name);
        when(signature.toShortString()).thenReturn("SearchController." + name + "(..)");
        var joinPoint = mock(ProceedingJoinPoint.class);
        when(joinPoint.getSignature()).thenReturn(signature);
        when(joinPoint.getArgs()).thenReturn(args);
        return joinPoint;
    }

    @Test
    void logsQueryAsOneEscapedLineWithDurationAndRequestIdentity() throws Throwable {
        Path file = directory.resolve("timings.txt");
        var aspect = new TimeMonitorAspect(mapper, file);
        String query = "mysql \"join\"\nsecond line\r\n";
        UUID searchId = UUID.randomUUID();
        var response = ResponseEntity.ok(new SearchJobStore.SearchTicket(
                searchId, SearchJobStore.Status.RUNNING, List.of(), null));
        var call = invocation("fastSearch", 1L, query);
        when(call.proceed()).thenReturn(response);

        assertThat(aspect.monitor(call, null)).isSameAs(response);
        var lines = Files.readAllLines(file);
        assertThat(lines).hasSize(1);
        assertThat(lines.getFirst()).contains("SearchController.fastSearch(..)",
                "query=" + mapper.writeValueAsString(query), "userId=1", "searchId=" + searchId,
                "outcome=SUCCESS", "httpStatus=200", "searchStatus=RUNNING", "scope=request")
                .containsPattern("duration_ms=\\d+\\.\\d{3}");
    }

    @Test
    void refinementIncludesOriginalQueryButLabelsTimeAsPolling() throws Throwable {
        Path file = directory.resolve("timings.txt");
        var aspect = new TimeMonitorAspect(mapper, file);
        UUID searchId = UUID.randomUUID();
        var response = ResponseEntity.ok(new SearchJobStore.SearchTicket(
                searchId, SearchJobStore.Status.COMPLETED, List.of(), null));
        var initial = invocation("fastSearch", 1L, "redis indexing");
        when(initial.proceed()).thenReturn(response);
        aspect.monitor(initial, null);
        var poll = invocation("refinement", 1L, searchId);
        when(poll.proceed()).thenReturn(response);
        aspect.monitor(poll, null);
        assertThat(Files.readAllLines(file).getLast()).contains("query=\"redis indexing\"",
                "searchId=" + searchId, "scope=refinement_poll_request", "searchStatus=COMPLETED");

        var otherUser = invocation("refinement", 2L, searchId);
        when(otherUser.proceed()).thenReturn(ResponseEntity.notFound().build());
        aspect.monitor(otherUser, null);
        assertThat(Files.readAllLines(file).getLast()).contains("query=null", "httpStatus=404")
                .doesNotContain("redis indexing");
    }

    @Test
    void semanticSearchIncludesQueryWithoutSearchTicket() throws Throwable {
        Path file = directory.resolve("timings.txt");
        var aspect = new TimeMonitorAspect(mapper, file);
        var call = invocation("semanticSearch", 1L, "cache invalidation");
        when(call.proceed()).thenReturn(ResponseEntity.ok(List.of()));
        aspect.monitor(call, null);
        assertThat(Files.readString(file)).contains("SearchController.semanticSearch(..)",
                "query=\"cache invalidation\"", "searchId=null", "outcome=SUCCESS");
    }

    @Test
    void recordsFailureAndPreservesOriginalException() throws Throwable {
        Path file = directory.resolve("timings.txt");
        var aspect = new TimeMonitorAspect(mapper, file);
        var call = invocation("fastSearch", 1L, "failed search");
        var failure = new IllegalStateException("original failure");
        when(call.proceed()).thenThrow(failure);
        assertThatThrownBy(() -> aspect.monitor(call, null)).isSameAs(failure);
        assertThat(Files.readString(file)).contains("query=\"failed search\"",
                "outcome=ERROR", "error=IllegalStateException");
    }

    @Test
    void fileWriteFailureDoesNotReplaceResponseOrSearchException() throws Throwable {
        // A directory cannot be opened as an append-only text file.
        var aspect = new TimeMonitorAspect(mapper, directory);
        var call = invocation("fastSearch", 1L, "mysql");
        var response = ResponseEntity.ok(List.of());
        when(call.proceed()).thenReturn(response);
        assertThat(aspect.monitor(call, null)).isSameAs(response);

        var failure = new IllegalArgumentException("search failed");
        when(call.proceed()).thenThrow(failure);
        assertThatThrownBy(() -> aspect.monitor(call, null)).isSameAs(failure);
    }

    @Test
    void rejectedHttpResponseIsNotLoggedAsSuccessfulSearch() throws Throwable {
        Path file = directory.resolve("timings.txt");
        var aspect = new TimeMonitorAspect(mapper, file);
        var call = invocation("semanticSearch", 1L, "mysql");
        when(call.proceed()).thenReturn(ResponseEntity.status(401).build());
        aspect.monitor(call, null);
        assertThat(Files.readString(file)).contains("outcome=ERROR", "httpStatus=401");
    }

    private static class Endpoints {
        public void fastSearch(@PathVariable("userId") Long user,
                               @RequestParam("query") String text) { }
        public void refinement(@PathVariable("userId") Long user,
                               @PathVariable("searchId") UUID id) { }
        public void semanticSearch(@PathVariable("userId") Long user,
                                   @RequestParam(name = "query") String text) { }
    }
}
