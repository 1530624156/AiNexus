package com.ainexus.gateway.admin;

import com.ainexus.gateway.service.LoginSettingsService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/login-settings")
@RequiredArgsConstructor
public class AdminLoginSettingsController {
    private final LoginSettingsService settings;

    @GetMapping
    public LoginSettingsService.Settings get() {
        return settings.get();
    }

    @PutMapping
    public LoginSettingsService.Settings update(@Valid @RequestBody LoginSettingsService.Update request) {
        return settings.update(request);
    }
}
