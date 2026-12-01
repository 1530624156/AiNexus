package com.ainexus.gateway.form;

import com.ainexus.gateway.common.BizException;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

import static com.ainexus.gateway.form.FormModels.*;

/** All constraints are enforced on the server, including when publishing an existing draft. */
@Component
public class FormValidation {
    static final int MAX_TEXT = 4000;
    public FormInput schema(FormInput input) {
        require(input != null, "Form body is required");
        require(input.title() != null && !input.title().isBlank() && input.title().trim().length() <= 160, "Title must contain 1 to 160 characters");
        require(input.description() != null && input.description().length() <= 10000, "Description must not exceed 10000 characters");
        require(input.fields() != null && !input.fields().isEmpty() && input.fields().size() <= 100, "A form must contain 1 to 100 fields");
        Set<String> ids = new HashSet<>();
        List<Field> fields = new ArrayList<>();
        for (Field f : input.fields()) {
            require(f != null && f.type() != null, "Field and type are required");
            require(f.id() != null && f.id().matches("[A-Za-z0-9_-]{1,64}") && ids.add(f.id()), "Field IDs must be unique, 1 to 64 letters, digits, hyphens or underscores");
            require(f.label() != null && f.label().length() <= 500 && (f.type() == FieldType.DIVIDER || !f.label().isBlank()), "Field labels must contain 1 to 500 characters");
            require(!f.type().layout() || !f.required(), "Layout fields cannot be required");
            require(f.options() != null, "Field options must be an array");
            if (f.type().choice()) {
                require(!f.options().isEmpty() && f.options().size() <= 100, "Choice fields must contain 1 to 100 options");
                Set<String> options = new HashSet<>();
                for (String option : f.options()) require(option != null && !option.isBlank() && option.length() <= 200 && options.add(option), "Options must be unique nonblank strings of at most 200 characters");
            } else require(f.options().isEmpty(), "Only choice fields accept options");
            if (f.min() != null && f.max() != null) require(f.min().compareTo(f.max()) <= 0, "Minimum cannot exceed maximum");
            for (BigDecimal bound : new BigDecimal[]{f.min(), f.max()}) {
                if (bound == null) continue;
                if (f.type() == FieldType.NUMBER) require(bound.precision() <= 30 && bound.abs().compareTo(new BigDecimal("1e15")) <= 0 && bound.scale() <= 20, "Numeric bounds exceed supported precision/range");
                else if (f.type() == FieldType.TEXT || f.type() == FieldType.TEXTAREA) require(bound.stripTrailingZeros().scale() <= 0 && bound.signum() >= 0 && bound.compareTo(BigDecimal.valueOf(MAX_TEXT)) <= 0, "Text bounds must be integers from 0 to 4000");
                else require(false, "This field type does not accept bounds");
            }
            fields.add(f);
        }
        return new FormInput(input.title().trim(), input.description(), input.onePerUser(), List.copyOf(fields));
    }

    public Map<String, JsonNode> answers(List<Field> fields, Map<String, JsonNode> answers) {
        require(answers != null && answers.size() <= 100, "Answers must be an object with at most 100 fields");
        Map<String, Field> allowed = new HashMap<>();
        for (Field f : fields) if (!f.type().layout()) allowed.put(f.id(), f);
        for (String key : answers.keySet()) require(allowed.containsKey(key), "Unknown or layout answer field: " + key);
        Map<String, JsonNode> result = new LinkedHashMap<>();
        for (Field f : fields) {
            if (f.type().layout()) continue;
            JsonNode value = answers.get(f.id());
            boolean missing = value == null || value.isNull();
            require(value == null || !value.isNull(), "Null answers are not supported: " + f.id());
            if (missing) { require(!f.required(), "Required answer: " + f.label()); continue; }
            switch (f.type()) {
                case TEXT, TEXTAREA -> {
                    require(value.isTextual(), "Text answer required: " + f.label());
                    String text = value.textValue();
                    require(!f.required() || !text.isBlank(), "Required answer: " + f.label());
                    require(text.length() <= MAX_TEXT, "Text exceeds 4000 characters: " + f.label());
                    // Optional empty answers may be omitted or sent as an empty string.
                    if (!text.isEmpty()) bounds(f, BigDecimal.valueOf(text.length()));
                }
                case NUMBER -> {
                    require(value.isNumber(), "Numeric answer required: " + f.label());
                    BigDecimal number;
                    try { number = value.decimalValue(); } catch (RuntimeException e) { throw invalid("Invalid number"); }
                    require(number != null && number.precision() <= 30 && number.scale() <= 20 && number.abs().compareTo(new BigDecimal("1e15")) <= 0, "Number exceeds supported precision/range");
                    bounds(f, number);
                }
                case DATE -> {
                    require(value.isTextual(), "Date string required: " + f.label());
                    if (value.textValue().isEmpty() && !f.required()) break;
                    date(value.textValue());
                }
                case RADIO, SELECT -> {
                    require(value.isTextual(), "Choice must be a string: " + f.label());
                    require((value.textValue().isEmpty() && !f.required()) || f.options().contains(value.textValue()), "Unknown option: " + f.label());
                }
                case CHECKBOX -> {
                    require(value.isArray() && value.size() <= f.options().size(), "Choices must be an array: " + f.label());
                    require(!f.required() || !value.isEmpty(), "Required answer: " + f.label());
                    Set<String> seen = new HashSet<>();
                    for (JsonNode option : value) require(option.isTextual() && f.options().contains(option.textValue()) && seen.add(option.textValue()), "Unknown or duplicate choice: " + f.label());
                }
                default -> throw invalid("Layout answers are not supported");
            }
            result.put(f.id(), value.deepCopy());
        }
        return result;
    }

    private void bounds(Field f, BigDecimal value) {
        require(f.min() == null || value.compareTo(f.min()) >= 0, "Answer below minimum: " + f.label());
        require(f.max() == null || value.compareTo(f.max()) <= 0, "Answer exceeds maximum: " + f.label());
    }

    static LocalDate date(String value) {
        require(value != null && value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"), "Date must use yyyy-MM-dd");
        try {
            LocalDate date = LocalDate.parse(value);
            require(date.getYear() >= 1 && date.getYear() <= 9999, "Date year must be from 0001 to 9999");
            return date;
        } catch (DateTimeParseException e) { throw invalid("Invalid calendar date"); }
    }

    static void require(boolean condition, String message) { if (!condition) throw invalid(message); }
    static BizException invalid(String message) { return BizException.badRequest("invalid_form", message); }
}
