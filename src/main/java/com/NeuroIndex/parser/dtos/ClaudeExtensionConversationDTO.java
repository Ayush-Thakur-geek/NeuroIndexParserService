package com.NeuroIndex.parser.dtos;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.*;

import java.time.Instant;
import java.util.List;

/** A conversation record exported from Claude's browser conversation store. */
@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
@Builder
@JsonIgnoreProperties(ignoreUnknown = true)
public class ClaudeExtensionConversationDTO {
    private String conversationUuid;
    private String accountUuid;
    private String orgUuid;
    private Long messageCount;

    // Export metadata uses epoch milliseconds; message timestamps use ISO-8601.
    private Long conversationUpdatedAt;
    private Long fetchedAt;
    private Long writtenAt;
    private Long approxBytes;
    private String product;
    private String v;
    private String sessionMarker;
    private Tree tree;

    @Getter
    @Setter
    @AllArgsConstructor
    @NoArgsConstructor
    @Builder
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Tree {
        private String kind;
        private Integer v;
        private String conversationUuid;
        private List<Message> messages;
    }

    @Getter
    @Setter
    @AllArgsConstructor
    @NoArgsConstructor
    @Builder
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Message {
        private String uuid;
        private String sender;
        private Integer index;

        @JsonProperty("parent_message_uuid")
        private String parentMessageUuid;

        private List<Content> content;

        @JsonProperty("created_at")
        private Instant createdAt;

        @JsonProperty("updated_at")
        private Instant updatedAt;

        @JsonProperty("stop_reason")
        private String stopReason;

        // These arrays are empty in the sample. Preserve their JSON without
        // imposing an unverified attachment or external-source schema.
        private List<JsonNode> attachments;
        private List<JsonNode> files;

        @JsonProperty("files_v2")
        private List<JsonNode> filesV2;

        @JsonProperty("sync_sources")
        private List<JsonNode> syncSources;

        @JsonProperty("nOptions")
        private Integer nOptions;

        private Integer selectedOption;
        private List<String> siblingUuids;
        private String rowKey;
    }

    @Getter
    @Setter
    @AllArgsConstructor
    @NoArgsConstructor
    @Builder
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Content {
        private String type;
        private String text;
        private Boolean stopped;

        @JsonProperty("narration_fold")
        private String narrationFold;

        private String thinking;
        private List<ThinkingSummary> summaries;
        private String signature;
        private String title;

        @JsonProperty("start_timestamp")
        private Instant startTimestamp;

        @JsonProperty("stop_timestamp")
        private Instant stopTimestamp;
    }

    @Getter
    @Setter
    @AllArgsConstructor
    @NoArgsConstructor
    @Builder
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ThinkingSummary {
        private String summary;
    }
}
