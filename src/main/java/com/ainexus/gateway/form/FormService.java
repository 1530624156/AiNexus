package com.ainexus.gateway.form;

import com.ainexus.gateway.auth.ConsoleSessionService.SessionAccount;
import com.ainexus.gateway.common.BizException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.*;
import java.util.*;

import static com.ainexus.gateway.form.FormModels.*;
import static com.ainexus.gateway.form.FormValidation.require;

@Service
@RequiredArgsConstructor
public class FormService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final FormValidation validation;
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final TypeReference<List<Field>> FIELDS = new TypeReference<>() { };
    private static final TypeReference<Map<String, JsonNode>> ANSWERS = new TypeReference<>() { };

    public List<FormSummary> adminList() {
        return jdbc.query("SELECT id,title,description,status,published_version FROM dynamic_form ORDER BY id DESC", (rs, row) -> new FormSummary(rs.getLong("id"), rs.getString("title"), rs.getString("description"), Status.valueOf(rs.getString("status")), (Integer) rs.getObject("published_version")));
    }

    public AdminForm adminDetail(long id) { return draft(id, false); }

    @Transactional
    public AdminForm create(FormInput input) {
        FormInput form = validation.schema(input);
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("INSERT INTO dynamic_form(title,description,one_per_user,fields,status) VALUES (?,?,?,?,'DRAFT')", Statement.RETURN_GENERATED_KEYS);
            statement.setString(1, form.title()); statement.setString(2, form.description()); statement.setBoolean(3, form.onePerUser()); statement.setString(4, encode(form.fields()));
            return statement;
        }, key);
        return adminDetail(Objects.requireNonNull(key.getKey()).longValue());
    }

    /** Every mutation takes the SAME parent lock, including submissions across all versions. */
    @Transactional
    public AdminForm update(long id, FormInput input) {
        draft(id, true);
        FormInput form = validation.schema(input);
        jdbc.update("UPDATE dynamic_form SET title=?,description=?,one_per_user=?,fields=? WHERE id=?", form.title(), form.description(), form.onePerUser(), encode(form.fields()), id);
        return adminDetail(id);
    }

    @Transactional
    public AdminForm publish(long id) {
        AdminForm draft = draft(id, true);
        validation.schema(new FormInput(draft.title(), draft.description(), draft.onePerUser(), draft.fields()));
        require(draft.fields().stream().anyMatch(field -> !field.type().layout()), "A published form must contain at least one answer field");
        if (draft.publishedVersion() != null && draft.publishedVersion() == Integer.MAX_VALUE) throw BizException.conflict("form_version_exhausted", "Form version limit reached");
        int version = draft.publishedVersion() == null ? 1 : draft.publishedVersion() + 1;
        jdbc.update("INSERT INTO dynamic_form_version(form_id,version,title,description,one_per_user,fields) VALUES (?,?,?,?,?,?)", id, version, draft.title(), draft.description(), draft.onePerUser(), encode(draft.fields()));
        jdbc.update("UPDATE dynamic_form SET published_version=?,status='PUBLISHED' WHERE id=?", version, id);
        return adminDetail(id);
    }

    @Transactional
    public AdminForm close(long id) {
        AdminForm form = draft(id, true);
        if (form.publishedVersion() == null) throw BizException.conflict("form_not_published", "Only published forms can be closed");
        jdbc.update("UPDATE dynamic_form SET status='CLOSED' WHERE id=?", id);
        return adminDetail(id);
    }

    /** Never expose editable draft title/description on the portal. */
    public List<FormSummary> list() {
        return jdbc.query("SELECT f.id,v.title,v.description,f.status,f.published_version FROM dynamic_form f JOIN dynamic_form_version v ON v.form_id=f.id AND v.version=f.published_version WHERE f.status='PUBLISHED' ORDER BY f.id DESC", (rs, row) -> new FormSummary(rs.getLong("id"), rs.getString("title"), rs.getString("description"), Status.valueOf(rs.getString("status")), rs.getInt("published_version")));
    }

    public PublishedForm detail(long id, SessionAccount account) {
        AdminForm form = published(id);
        return new PublishedForm(id, form.title(), form.description(), form.status(), form.publishedVersion(), form.onePerUser(), form.fields(), hasSubmitted(id, account.id()));
    }

    @Transactional
    public SubmissionSummary submit(long id, SessionAccount account, SubmissionInput input) {
        AdminForm parent = draft(id, true);
        if (parent.status() != Status.PUBLISHED) throw BizException.conflict("form_closed", "Form is not accepting submissions");
        if (input == null || parent.publishedVersion() == null || input.version() != parent.publishedVersion()) throw BizException.conflict("form_version_changed", "Form version changed; reload before submitting");
        AdminForm form = published(id);
        if (form.onePerUser() && hasSubmitted(id, account.id())) throw BizException.conflict("form_already_submitted", "Only one submission per account is allowed across all versions");
        String answers = encode(validation.answers(form.fields(), input.answers()));
        require(answers.getBytes(StandardCharsets.UTF_8).length <= 262144, "Answers exceed 256 KiB");
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("INSERT INTO dynamic_form_submission(form_id,version,account_id,username,submitted_at,answers) VALUES (?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, id); statement.setInt(2, input.version()); statement.setLong(3, account.id()); statement.setString(4, account.username());
            statement.setObject(5, LocalDateTime.ofInstant(now, ZoneOffset.UTC)); statement.setString(6, answers);
            return statement;
        }, key);
        return new SubmissionSummary(Objects.requireNonNull(key.getKey()).longValue(), account.username(), input.version(), now);
    }

    public SubmissionPage submissions(long id, String from, String to, int page, int size) {
        adminDetail(id);
        require(page >= 1 && size >= 1 && size <= 100, "Page must be >= 1 and size from 1 to 100");
        Filter filter = filter(id, from, to);
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM dynamic_form_submission s" + filter.sql(), Long.class, filter.args().toArray());
        List<Object> params = new ArrayList<>(filter.args()); params.add(size); params.add(((long) page - 1) * size);
        List<SubmissionSummary> items = jdbc.query("SELECT s.id,s.username,s.version,s.submitted_at FROM dynamic_form_submission s" + filter.sql() + " ORDER BY s.submitted_at DESC,s.id DESC LIMIT ? OFFSET ?", (rs, row) -> summary(rs), params.toArray());
        return new SubmissionPage(items, total == null ? 0 : total);
    }

    public SubmissionDetail submission(long id, long submissionId) {
        List<SubmissionDetail> rows = jdbc.query("SELECT s.id,s.username,s.version,s.submitted_at,s.answers,v.fields FROM dynamic_form_submission s JOIN dynamic_form_version v ON v.form_id=s.form_id AND v.version=s.version WHERE s.form_id=? AND s.id=?", (rs, row) -> detailRow(rs), id, submissionId);
        if (rows.isEmpty()) throw BizException.notFound("submission_not_found", "Submission not found");
        return rows.getFirst();
    }

    /** Long-format CSV retains each historical schema label/option without conflating reused IDs. */
    @Transactional(readOnly = true)
    public byte[] export(long id, String from, String to) {
        adminDetail(id);
        Filter filter = filter(id, from, to);
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM dynamic_form_submission s" + filter.sql(), Long.class, filter.args().toArray());
        require(count != null && count <= 10000, "CSV export is limited to 10000 submissions; narrow the date range");
        StringBuilder csv = new StringBuilder("\uFEFFsubmission_id,username,version,submitted_at,field_id,field_label,answer\r\n");
        // Small result batches also bound Connector/J's default buffered result memory.
        for (int offset = 0; offset <= 10000; offset += 100) {
            List<Object> params = new ArrayList<>(filter.args()); params.add(offset);
            int[] processed = {0};
            final int batchOffset = offset;
            jdbc.query("SELECT s.id,s.username,s.version,s.submitted_at,s.answers,v.fields FROM dynamic_form_submission s JOIN dynamic_form_version v ON v.form_id=s.form_id AND v.version=s.version" + filter.sql() + " ORDER BY s.submitted_at,s.id LIMIT 100 OFFSET ?", (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                require(batchOffset + ++processed[0] <= 10000, "CSV export is limited to 10000 submissions; narrow the date range");
                SubmissionDetail detail = detailRow(rs);
                for (Field field : detail.fields()) {
                    if (field.type().layout()) continue;
                    JsonNode answer = detail.answers().get(field.id());
                    String text = answer == null ? "" : answer.isTextual() ? answer.textValue() : answer.toString();
                    ensureCsvCapacity(csv.length(), 2 * (text.length() + field.label().length() + field.id().length() + detail.username().length()) + 256);
                    csv.append(csvCell(Long.toString(detail.id()))).append(',').append(csvCell(detail.username())).append(',').append(detail.version()).append(',').append(csvCell(detail.submittedAt().atZone(SHANGHAI).toOffsetDateTime().toString())).append(',').append(csvCell(field.id())).append(',').append(csvCell(field.label())).append(',').append(csvCell(text)).append("\r\n");
                }
            }, params.toArray());
            if (processed[0] < 100) break;
        }
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** Conservative UTF-16 character cap keeps the encoded UTF-8 export below 16 MiB. */
    static void ensureCsvCapacity(int currentChars, int nextChars) {
        require((long) currentChars + nextChars <= 5_000_000, "CSV export exceeds 16 MiB; narrow the date range");
    }

    static String csvCell(String text) {
        if (text == null) text = "";
        // Spreadsheet parsers may discard leading whitespace before interpreting a formula.
        String stripped = text.stripLeading();
        if ((!stripped.isEmpty() && "=+-@".indexOf(stripped.charAt(0)) >= 0) || text.startsWith("\t") || text.startsWith("\r") || text.startsWith("\n")) text = "'" + text;
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }

    record Filter(String sql, List<Object> args) { }
    static Filter filter(long id, String from, String to) {
        LocalDate start = from == null || from.isBlank() ? null : FormValidation.date(from);
        LocalDate end = to == null || to.isBlank() ? null : FormValidation.date(to);
        require(start == null || end == null || !start.isAfter(end), "From date cannot be after to date");
        String sql = " WHERE s.form_id=?"; List<Object> args = new ArrayList<>(); args.add(id);
        if (start != null) { sql += " AND s.submitted_at>=?"; args.add(LocalDateTime.ofInstant(start.atStartOfDay(SHANGHAI).toInstant(), ZoneOffset.UTC)); }
        if (end != null) { sql += " AND s.submitted_at<?"; args.add(LocalDateTime.ofInstant(end.plusDays(1).atStartOfDay(SHANGHAI).toInstant(), ZoneOffset.UTC)); }
        return new Filter(sql, args);
    }

    private boolean hasSubmitted(long id, long accountId) {
        return !jdbc.queryForList("SELECT id FROM dynamic_form_submission WHERE form_id=? AND account_id=? LIMIT 1", Long.class, id, accountId).isEmpty();
    }
    private AdminForm draft(long id, boolean lock) {
        return one(jdbc.query("SELECT id,title,description,status,published_version,one_per_user,fields FROM dynamic_form WHERE id=?" + (lock ? " FOR UPDATE" : ""), formMapper(), id));
    }
    private AdminForm published(long id) {
        return one(jdbc.query("SELECT f.id,v.title,v.description,f.status,f.published_version,v.one_per_user,v.fields FROM dynamic_form f JOIN dynamic_form_version v ON v.form_id=f.id AND v.version=f.published_version WHERE f.id=? AND f.status='PUBLISHED'", formMapper(), id));
    }
    private AdminForm one(List<AdminForm> rows) {
        if (rows.isEmpty()) throw BizException.notFound("form_not_found", "Form not found");
        return rows.getFirst();
    }
    private RowMapper<AdminForm> formMapper() {
        return (rs, row) -> new AdminForm(rs.getLong("id"), rs.getString("title"), rs.getString("description"), Status.valueOf(rs.getString("status")), (Integer) rs.getObject("published_version"), rs.getBoolean("one_per_user"), decode(rs.getString("fields"), FIELDS));
    }
    private SubmissionSummary summary(ResultSet rs) throws SQLException {
        return new SubmissionSummary(rs.getLong("id"), rs.getString("username"), rs.getInt("version"), rs.getObject("submitted_at", LocalDateTime.class).toInstant(ZoneOffset.UTC));
    }
    private SubmissionDetail detailRow(ResultSet rs) throws SQLException {
        SubmissionSummary s = summary(rs);
        return new SubmissionDetail(s.id(), s.username(), s.version(), s.submittedAt(), decode(rs.getString("fields"), FIELDS), decode(rs.getString("answers"), ANSWERS));
    }
    private String encode(Object value) {
        try { return json.writeValueAsString(value); } catch (Exception e) { throw new IllegalStateException("Unable to encode form JSON", e); }
    }
    private <T> T decode(String value, TypeReference<T> type) {
        try { return json.readValue(value, type); } catch (Exception e) { throw new IllegalStateException("Stored form JSON is invalid", e); }
    }
}
