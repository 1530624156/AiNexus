package com.ainexus.gateway.controller;

import com.ainexus.gateway.service.ActivityService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequiredArgsConstructor
public class ActivityController {
    private final ActivityService service;
    public record DrawRequest(List<Long> userIds) {}
    @GetMapping("/api/console/activities")
    public List<ActivityService.ActivityView> list() { return service.list(); }
    @GetMapping("/api/admin/activities")
    public List<ActivityService.ActivityView> adminList(@RequestParam(defaultValue = "false") boolean archived) { return service.listAdmin(archived); }
    @GetMapping("/api/console/activities/{id}")
    public ActivityService.ActivityView get(@PathVariable long id) { return service.get(id); }
    @GetMapping("/api/admin/activities/{id}")
    public ActivityService.ActivityView adminGet(@PathVariable long id) { return service.getAdmin(id); }
    @PostMapping("/api/admin/activities/{id}/archive")
    public ActivityService.ActivityView archive(@PathVariable long id) { return service.setArchived(id, true); }
    @PostMapping("/api/admin/activities/{id}/restore")
    public ActivityService.ActivityView restore(@PathVariable long id) { return service.setArchived(id, false); }
    @PostMapping("/api/admin/activities")
    public ActivityService.ActivityView create(@RequestBody ActivityService.CreateRequest request) { return service.create(request); }
    @GetMapping("/api/admin/activities/{id}/participants")
    public List<ActivityService.Person> participants(@PathVariable long id) { return service.participants(id); }
    @PostMapping("/api/admin/activities/{id}/draw")
    public ActivityService.ActivityView draw(@PathVariable long id, @RequestBody DrawRequest request) { return service.manualDraw(id,request.userIds()); }
}
