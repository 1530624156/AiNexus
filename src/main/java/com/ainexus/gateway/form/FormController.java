package com.ainexus.gateway.form;

import com.ainexus.gateway.auth.ConsoleAuthInterceptor;
import com.ainexus.gateway.auth.ConsoleSessionService.SessionAccount;
import com.ainexus.gateway.common.BizException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static com.ainexus.gateway.form.FormModels.*;

@RestController
@RequiredArgsConstructor
public class FormController {
    @ModelAttribute
    void noCache(jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    }

    @ExceptionHandler({org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
            org.springframework.web.bind.MissingServletRequestParameterException.class})
    ResponseEntity<java.util.Map<String, Object>> invalidParameter(Exception exception) {
        return ResponseEntity.badRequest().body(java.util.Map.of("error", java.util.Map.of(
                "type", "invalid_request_error", "code", "invalid_form_parameter", "message", "Invalid form path or query parameter")));
    }

    private final FormService service;
    private final ObjectMapper json;

    /** Defense in depth: static admin credentials never satisfy this attribute gate. */
    private SessionAccount account(HttpServletRequest request, boolean admin) {
        if (!(request.getAttribute(ConsoleAuthInterceptor.ATTRIBUTE) instanceof SessionAccount account) || account.id() == null)
            throw BizException.unauthorized("console_login_required", "Console session is required");
        if (admin && !"ADMIN".equals(account.role())) throw BizException.forbidden("admin_role_required", "Administrator role is required");
        return account;
    }

    private <T> T input(JsonNode body, Class<T> type) {
        if (body == null || !body.isObject()) throw FormValidation.invalid("JSON object body is required");
        if (type == FormInput.class) {
            FormValidation.require(body.path("title").isTextual() && body.path("description").isTextual()
                    && body.path("onePerUser").isBoolean() && body.path("fields").isArray(), "Incorrect form property types");
            FormValidation.require(body.path("fields").size() <= 100, "Too many fields");
            for (JsonNode field : body.path("fields")) {
                FormValidation.require(field.isObject() && field.path("id").isTextual() && field.path("type").isTextual()
                        && field.path("label").isTextual() && field.path("required").isBoolean() && field.path("options").isArray(), "Incorrect field property types");
                FormValidation.require(field.path("options").size() <= 100, "Too many options");
                for (JsonNode option : field.path("options")) FormValidation.require(option.isTextual(), "Options must be strings");
                for (String bound : List.of("min", "max")) FormValidation.require(!field.hasNonNull(bound) || field.get(bound).isNumber(), "Bounds must be numbers");
            }
        } else if (type == SubmissionInput.class) {
            FormValidation.require(body.path("version").isIntegralNumber() && body.path("version").canConvertToInt()
                    && body.path("answers").isObject(), "Version must be an integer and answers an object");
        }
        try {
            return json.readerFor(type).with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                    .with(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                    .readValue(body);
        } catch (Exception e) { throw FormValidation.invalid("Invalid form payload, unknown property or incorrect value type"); }
    }

    @GetMapping("/api/admin/forms")
    public List<FormSummary> adminList(HttpServletRequest request) { account(request, true); return service.adminList(); }
    @GetMapping("/api/admin/forms/{id}")
    public AdminForm adminDetail(@PathVariable long id, HttpServletRequest request) { account(request, true); return service.adminDetail(id); }
    @PostMapping("/api/admin/forms")
    public AdminForm create(@RequestBody JsonNode body, HttpServletRequest request) { account(request, true); return service.create(input(body, FormInput.class)); }
    @PutMapping("/api/admin/forms/{id}")
    public AdminForm update(@PathVariable long id, @RequestBody JsonNode body, HttpServletRequest request) { account(request, true); return service.update(id, input(body, FormInput.class)); }
    @PostMapping("/api/admin/forms/{id}/publish")
    public AdminForm publish(@PathVariable long id, HttpServletRequest request) { account(request, true); return service.publish(id); }
    @PostMapping("/api/admin/forms/{id}/close")
    public AdminForm close(@PathVariable long id, HttpServletRequest request) { account(request, true); return service.close(id); }
    @GetMapping("/api/admin/forms/{id}/submissions")
    public SubmissionPage submissions(@PathVariable long id, @RequestParam(required=false) String from, @RequestParam(required=false) String to,
                                      @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int size, HttpServletRequest request) {
        account(request, true); return service.submissions(id, from, to, page, size);
    }
    @GetMapping("/api/admin/forms/{id}/submissions/{submissionId}")
    public SubmissionDetail submission(@PathVariable long id, @PathVariable long submissionId, HttpServletRequest request) {
        account(request, true); return service.submission(id, submissionId);
    }
    @GetMapping("/api/admin/forms/{id}/submissions/export")
    public ResponseEntity<byte[]> export(@PathVariable long id, @RequestParam(required=false) String from, @RequestParam(required=false) String to, HttpServletRequest request) {
        account(request, true);
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"form-" + id + "-submissions.csv\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(service.export(id, from, to));
    }
    @GetMapping("/api/console/forms")
    public List<FormSummary> list(HttpServletRequest request) { account(request, false); return service.list(); }
    @GetMapping("/api/console/forms/{id}")
    public PublishedForm detail(@PathVariable long id, HttpServletRequest request) { return service.detail(id, account(request, false)); }
    @PostMapping("/api/console/forms/{id}/submissions")
    public SubmissionSummary submit(@PathVariable long id, @RequestBody JsonNode body, HttpServletRequest request) {
        SessionAccount account = account(request, false);
        return service.submit(id, account, input(body, SubmissionInput.class));
    }
}
