package com.ainexus.gateway.form;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class FormModels {
    private FormModels() { }

    public enum Status { DRAFT, PUBLISHED, CLOSED }

    public enum FieldType {
        TEXT, TEXTAREA, NUMBER, DATE, RADIO, CHECKBOX, SELECT, HEADING, NOTE, DIVIDER;

        boolean layout() {
            return this == HEADING || this == NOTE || this == DIVIDER;
        }

        boolean choice() {
            return this == RADIO || this == CHECKBOX || this == SELECT;
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Field(String id, FieldType type, String label, boolean required, List<String> options,
                        BigDecimal min, BigDecimal max) { }

    record FormInput(String title, String description, boolean onePerUser, List<Field> fields) { }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record FormSummary(long id, String title, String description, Status status, Integer publishedVersion) { }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record AdminForm(long id, String title, String description, Status status, Integer publishedVersion,
                            boolean onePerUser, List<Field> fields) { }

    public record PublishedForm(long id, String title, String description, Status status, int publishedVersion,
                                boolean onePerUser, List<Field> fields, boolean alreadySubmitted) { }

    record SubmissionInput(int version, Map<String, JsonNode> answers) { }

    public record SubmissionSummary(long id, String username, int version, Instant submittedAt) { }

    public record SubmissionDetail(long id, String username, int version, Instant submittedAt, List<Field> fields,
                                   Map<String, JsonNode> answers) { }

    public record SubmissionPage(List<SubmissionSummary> items, long total) { }
}
