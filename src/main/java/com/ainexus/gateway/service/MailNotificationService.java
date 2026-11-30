package com.ainexus.gateway.service;

import com.ainexus.gateway.entity.Account;
import com.ainexus.gateway.entity.MailSetting;
import com.ainexus.gateway.entity.ReleaseNote;
import com.ainexus.gateway.mapper.AccountMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Release-note notification fan-out: publishes an HTML update email to every enabled account
 * that bound a real mailbox. Sending runs on a bounded virtual-thread pool so publishing never
 * blocks on SMTP round trips; each attempt is recorded in mail_log for administrators.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MailNotificationService {
    /** Migration/bootstrap placeholders are not deliverable mailboxes. */
    private static final Set<String> PLACEHOLDER_EMAILS = Set.of("admin@localhost", "unknown@localhost");
    private static final int MAX_CONCURRENT_SENDS = 4;

    private final MailSettingsService mailSettingsService;
    private final AccountMapper accountMapper;
    private final ExecutorService sender = Executors.newFixedThreadPool(MAX_CONCURRENT_SENDS,
            Thread.ofVirtual().factory());

    /** Dispatches the notification and returns immediately; results land in mail_log. */
    public NotificationSummary notifyReleaseNote(ReleaseNote note) {
        if (!"PUBLISHED".equals(note.getStatus())) {
            return new NotificationSummary(0, false, false);
        }
        MailSetting setting = mailSettingsService.settingsEntity();
        if (setting.getEnabled() == null || setting.getEnabled() != 1) {
            return new NotificationSummary(0, false, false);
        }
        List<String> recipients = deliveryRecipients();
        if (recipients.isEmpty()) {
            return new NotificationSummary(0, true, false);
        }
        String subject = "AiNexus " + note.getVersion() + "：" + note.getTitle();
        String html = renderReleaseNoteHtml(note);
        long releaseNoteId = note.getId();
        for (String recipient : recipients) {
            String to = recipient;
            sender.execute(() -> {
                try {
                    mailSettingsService.sendHtml(setting, to, subject, html);
                    mailSettingsService.recordMail(MailSettingsService.SCENARIO_RELEASE_NOTE, to, subject,
                            MailSettingsService.STATUS_SUCCESS, null, releaseNoteId);
                } catch (Exception e) {
                    String reason = StringUtils.hasText(e.getMessage()) ? e.getMessage() : e.getClass().getSimpleName();
                    log.warn("Release-note notification failed for {}: {}", to, reason);
                    mailSettingsService.recordMail(MailSettingsService.SCENARIO_RELEASE_NOTE, to, subject,
                            MailSettingsService.STATUS_FAILED, reason, releaseNoteId);
                }
            });
        }
        return new NotificationSummary(recipients.size(), true, true);
    }

    /** Enabled accounts with a syntactically valid, non-placeholder mailbox; deduped. */
    private List<String> deliveryRecipients() {
        List<Account> accounts = accountMapper.selectList(new LambdaQueryWrapper<Account>()
                .eq(Account::getStatus, 1)
                .isNotNull(Account::getEmail));
        Set<String> recipients = new LinkedHashSet<>();
        for (Account account : accounts) {
            String email = account.getEmail().trim();
            if (email.isEmpty() || PLACEHOLDER_EMAILS.contains(email.toLowerCase(Locale.ROOT))) continue;
            recipients.add(email);
        }
        return new ArrayList<>(recipients);
    }

    /** Inline-styled HTML email: table layout and inline CSS survive restrictive mail clients. */
    private String renderReleaseNoteHtml(ReleaseNote note) {
        return "<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"></head>"
                + "<body style=\"margin:0;padding:0;background:#eef2f7;\">"
                + "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" style=\"background:#eef2f7;\">"
                + "<tr><td align=\"center\" style=\"padding:28px 12px;\">"
                + "<table role=\"presentation\" width=\"600\" cellpadding=\"0\" cellspacing=\"0\" style=\"width:600px;max-width:600px;background:#ffffff;border-radius:14px;overflow:hidden;box-shadow:0 8px 28px rgba(23,43,67,.10);\">"
                + "<tr><td style=\"background:linear-gradient(135deg,#173b6b 0%,#1f6f8b 58%,#2e9e8f 100%);padding:30px 36px;\">"
                + "<div style=\"font:700 20px/1.2 'Segoe UI',Arial,sans-serif;color:#ffffff;\">AiNexus</div>"
                + "<div style=\"margin-top:6px;font:600 12px/1.4 'Segoe UI',Arial,sans-serif;color:#cfe6e6;letter-spacing:2px;\">版本更新通知</div>"
                + "</td></tr>"
                + "<tr><td style=\"padding:30px 36px 10px;\">"
                + "<div style=\"display:inline-block;padding:4px 12px;border-radius:999px;background:#e5f0e8;border:1px solid #c9dece;color:#245645;font:600 12px 'Segoe UI',Arial,sans-serif;\">"
                + escape(note.getVersion()) + "</div>"
                + "<h1 style=\"margin:14px 0 0;font:700 22px/1.4 'Segoe UI',Arial,sans-serif;color:#1d3557;\">"
                + escape(note.getTitle()) + "</h1>"
                + "</td></tr>"
                + "<tr><td style=\"padding:16px 36px 30px;color:#3d5a80;font:14px/1.9 'Segoe UI',Arial,sans-serif;\">"
                + escape(note.getContent()).replace("\r\n", "\n").replace("\n", "<br>")
                + "</td></tr>"
                + "<tr><td style=\"padding:18px 36px;background:#f6f9fb;border-top:1px solid #e3ecf3;\">"
                + "<p style=\"margin:0;font:12px/1.7 'Segoe UI',Arial,sans-serif;color:#7b8ba0;\">本邮件由 AiNexus 系统自动发送，请勿直接回复。登录控制台「更新日志」可查看完整内容。</p>"
                + "</td></tr>"
                + "</table></td></tr></table></body></html>";
    }

    private String escape(String value) {
        if (!StringUtils.hasText(value)) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    @PreDestroy
    void shutdown() throws InterruptedException {
        sender.shutdown();
        if (!sender.awaitTermination(15, TimeUnit.SECONDS)) sender.shutdownNow();
    }

    /** Result of one dispatch attempt; dispatched=false means nothing was sent. */
    public record NotificationSummary(int recipients, boolean mailEnabled, boolean dispatched) { }
}
