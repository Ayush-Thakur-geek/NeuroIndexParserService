package com.NeuroIndex.parser.helperClasses;

import com.NeuroIndex.parser.dtos.PhraseToNodeDTO;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import redis.clients.jedis.UnifiedJedis;
import java.util.*;

/** Redis contains only the working copy. A sealed snapshot is persisted before graph application. */
@Component
@RequiredArgsConstructor
public class GraphRunCounterStore {
    private final UnifiedJedis jedis;
    private final ObjectMapper mapper;
    private static final String RECORD = """
            if redis.call('GET', KEYS[3]) ~= 'OPEN' then
                return redis.error_reply('Graph count run is sealed or no longer active')
            end
            if redis.call('HEXISTS', KEYS[2], ARGV[1]) == 1 then return 0 end
            for i = 3, #ARGV do redis.call('HINCRBY', KEYS[1], ARGV[i], 1) end
            redis.call('HSET', KEYS[2], ARGV[1], ARGV[2])
            return 1
            """;
    private static final String SEAL = """
            if redis.call('EXISTS', KEYS[3]) == 0 then
                return redis.error_reply('Graph count run working state is missing')
            end
            local fragments = redis.call('HGETALL', KEYS[2])
            redis.call('SET', KEYS[3], 'SEALED')
            return fragments
            """;

    public void open(Long userId, UUID runId) {
        if (jedis.setnx(keys(userId, runId).get(2), "OPEN") != 1L) {
            throw new IllegalStateException("Graph count run already exists");
        }
    }

    public void record(Long userId, UUID runId, Long fragmentId, List<PhraseToNodeDTO> phrases) {
        Objects.requireNonNull(runId, "Graph count run ID is required");
        try {
            var ordered = phrases.stream().sorted(Comparator.comparing(PhraseToNodeDTO::getHash)).toList();
            var args = new ArrayList<String>();
            args.add(fragmentId.toString());
            args.add(mapper.writeValueAsString(ordered));
            for (int i = 0; i < ordered.size(); i++) {
                for (int j = i + 1; j < ordered.size(); j++) {
                    args.add(ordered.get(i).getHash() + "|" + ordered.get(j).getHash());
                }
            }
            jedis.eval(RECORD, keys(userId, runId), args);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize fragment contributions", e);
        }
    }

    public Map<Long, List<PhraseToNodeDTO>> seal(Long userId, UUID runId) throws JsonProcessingException {
        List<?> values = (List<?>) jedis.eval(SEAL, keys(userId, runId), List.of());
        Map<Long, List<PhraseToNodeDTO>> fragments = new LinkedHashMap<>();
        for (int i = 0; i < values.size(); i += 2) {
            fragments.put(Long.valueOf(values.get(i).toString()), mapper.readValue(
                    values.get(i + 1).toString(), new TypeReference<List<PhraseToNodeDTO>>() {}));
        }
        return fragments;
    }

    public boolean isSealed(Long userId, UUID runId) {
        return "SEALED".equals(jedis.get(keys(userId, runId).get(2)));
    }

    public void cleanup(Long userId, UUID runId) {
        jedis.del(keys(userId, runId).toArray(String[]::new));
    }

    public static List<String> keys(Long userId, UUID runId) {
        String prefix = "graph:direct:run:{" + userId + ":" + runId + "}:";
        return List.of(prefix + "counts", prefix + "fragments", prefix + "state");
    }
}
