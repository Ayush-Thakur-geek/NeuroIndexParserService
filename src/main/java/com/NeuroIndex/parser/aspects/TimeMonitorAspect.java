package com.NeuroIndex.parser.aspects;

import com.NeuroIndex.parser.annotations.TimeMonitor;
import com.NeuroIndex.parser.helperClasses.SearchJobStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.log4j.Log4j2;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.TimeUnit;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

@Aspect
@Component
@Log4j2
public class TimeMonitorAspect {

    private static final int MAX_QUERY_REFERENCES = 200;
    private static final long QUERY_RETENTION_NANOS = TimeUnit.MINUTES.toNanos(5);
    private final ObjectMapper objectMapper;
    private final Path timingFile;
    private final Map<SearchKey, QueryReference> queries = new LinkedHashMap<>();

    @Autowired
    public TimeMonitorAspect(ObjectMapper objectMapper) {
        this(objectMapper, Paths.get("Time_Monitoring.txt"));
    }

    TimeMonitorAspect(ObjectMapper objectMapper, Path timingFile) {
        this.objectMapper = objectMapper;
        this.timingFile = timingFile;
    }

    @Around(
            value = "@annotation(timeMonitor)",
            argNames = "joinPoint,timeMonitor"
    )
    public Object monitor(
            ProceedingJoinPoint joinPoint,
            TimeMonitor timeMonitor
    ) throws Throwable {

        long started = System.nanoTime();
        Object result = null;
        Throwable failure = null;
        try {
            result = joinPoint.proceed();
            return result;
        } catch (Throwable exception) {
            failure = exception;
            throw exception;
        } finally {
            long elapsedNanos = System.nanoTime() - started;
            try {
                writeTiming(joinPoint, result, failure, elapsedNanos);
            } catch (Exception loggingFailure) {
                // Observability must not replace a search response or its error.
                log.warn("Could not record search timing", loggingFailure);
            }
        }
    }

    private synchronized void writeTiming(ProceedingJoinPoint joinPoint, Object result,
                                          Throwable failure, long elapsedNanos) throws Exception {
        String query = null;
        String userId = null;
        String searchId = null;
        if (joinPoint.getSignature() instanceof MethodSignature signature) {
            var parameters = signature.getMethod().getParameters();
            var args = joinPoint.getArgs();
            for (int i = 0; i < parameters.length; i++) {
                var parameter = parameters[i];
                String name = parameter.getName();
                RequestParam requestParam = parameter.getAnnotation(RequestParam.class);
                PathVariable pathVariable = parameter.getAnnotation(PathVariable.class);
                if (requestParam != null) {
                    name = !requestParam.name().isEmpty() ? requestParam.name() : requestParam.value();
                } else if (pathVariable != null) {
                    name = !pathVariable.name().isEmpty() ? pathVariable.name() : pathVariable.value();
                }
                if (args[i] == null) continue;
                switch (name) {
                    case "query" -> query = args[i].toString();
                    case "userId" -> userId = args[i].toString();
                    case "searchId" -> searchId = args[i].toString();
                    default -> { }
                }
            }
        }

        Object body = result;
        Integer httpStatus = null;
        if (result instanceof ResponseEntity<?> response) {
            body = response.getBody();
            httpStatus = response.getStatusCode().value();
        }
        String searchStatus = null;
        if (body instanceof SearchJobStore.SearchTicket ticket) {
            searchId = ticket.searchId().toString();
            searchStatus = ticket.status().name();
        }
        long now = System.nanoTime();
        queries.entrySet().removeIf(entry -> now - entry.getValue().createdNanos() >= QUERY_RETENTION_NANOS);
        if (searchId != null && userId != null) {
            SearchKey key = new SearchKey(userId, searchId);
            if (query != null && failure == null && (httpStatus == null || httpStatus < 400)) {
                queries.put(key, new QueryReference(query, now));
                while (queries.size() > MAX_QUERY_REFERENCES) {
                    queries.remove(queries.keySet().iterator().next());
                }
            } else if (query == null) {
                QueryReference reference = queries.get(key);
                if (reference != null) query = reference.query();
            }
        }

        String outcome = failure != null || (httpStatus != null && httpStatus >= 400) ? "ERROR" : "SUCCESS";
        String scope = joinPoint.getSignature().getName().equals("refinement")
                ? "refinement_poll_request" : "request";
        String logText = String.format(Locale.ROOT,
                "%s | method=%s | query=%s | userId=%s | searchId=%s | duration_ms=%.3f | scope=%s | outcome=%s | httpStatus=%s | searchStatus=%s%s",
                Instant.now(), joinPoint.getSignature().toShortString(), objectMapper.writeValueAsString(query),
                userId, searchId, elapsedNanos / 1_000_000.0, scope, outcome, httpStatus, searchStatus,
                failure == null ? "" : " | error=" + failure.getClass().getSimpleName());
        log.info("{}", logText);
        Files.writeString(timingFile, logText + System.lineSeparator(),
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private record SearchKey(String userId, String searchId) { }
    private record QueryReference(String query, long createdNanos) { }
}
