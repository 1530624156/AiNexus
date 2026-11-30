package com.ainexus.gateway.admin;

import com.ainexus.gateway.entity.MailLog;
import com.ainexus.gateway.mapper.MailLogMapper;
import com.ainexus.gateway.service.MailSettingsService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/mail")
@RequiredArgsConstructor
public class AdminMailController {
    private final MailSettingsService mailSettingsService;
    private final MailLogMapper mailLogMapper;

    @GetMapping("/settings")
    public MailSettingsService.MailSettings settings() { return mailSettingsService.settings(); }

    @PutMapping("/settings")
    public MailSettingsService.MailSettings update(@RequestBody MailSettingsService.Update request) {
        return mailSettingsService.update(request);
    }

    @PostMapping("/test")
    public void test(@RequestBody MailSettingsService.TestRequest request) { mailSettingsService.sendTest(request); }

    /** Paginated outbound-mail audit trail with all-time success/failure counters. */
    @GetMapping("/logs")
    public Map<String, Object> logs(@RequestParam(defaultValue = "1") long page,
                                    @RequestParam(defaultValue = "20") long size,
                                    @RequestParam(required = false) String scenario,
                                    @RequestParam(required = false) String status) {
        long safeSize = Math.min(Math.max(size, 1), 100);
        Page<MailLog> result = mailLogMapper.selectPage(new Page<>(Math.max(page, 1), safeSize),
                new LambdaQueryWrapper<MailLog>()
                        .eq(scenario != null && !scenario.isBlank(), MailLog::getScenario, scenario)
                        .eq(status != null && !status.isBlank(), MailLog::getStatus, status)
                        .orderByDesc(MailLog::getCreateTime)
                        .orderByDesc(MailLog::getId));
        long success = mailLogMapper.selectCount(new LambdaQueryWrapper<MailLog>()
                .eq(MailLog::getStatus, MailSettingsService.STATUS_SUCCESS));
        long failed = mailLogMapper.selectCount(new LambdaQueryWrapper<MailLog>()
                .eq(MailLog::getStatus, MailSettingsService.STATUS_FAILED));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("records", result.getRecords());
        body.put("total", result.getTotal());
        body.put("success", success);
        body.put("failed", failed);
        return body;
    }
}
