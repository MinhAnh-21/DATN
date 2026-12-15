package com.smartedu.smartedu.academic.controller;

import com.smartedu.smartedu.notification.service.AppNotificationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

import java.security.Principal;

/** Nhấn vào 1 thông báo trên chuông Academic: đánh dấu đã đọc rồi chuyển tới danh sách duyệt kỳ thi. */
@Controller
@RequestMapping("/academic/notifications")
public class AcademicNotificationController {

    @Autowired
    private AppNotificationService notificationService;

    @GetMapping("/{id}/open")
    public String open(@PathVariable("id") Long id, Principal principal) {
        Integer userId = principal != null ? notificationService.findUserId(principal.getName()) : null;
        String[] n = notificationService.openForUser(id, userId);
        if (n == null) return "redirect:/academic/dashboard";
        if (!n[0].startsWith("Yêu cầu xét duyệt")) return "redirect:/academic/dashboard";
        Long examId = AppNotificationService.examIdOf(n[1]);
        if (examId == null) examId = notificationService.findExamIdByTitle(n[0].substring(n[0].indexOf(':') + 1));
        Object[] route = notificationService.examRoute(examId);
        String status = route != null && route[3] != null ? route[3].toString().trim().toUpperCase() : "";
        if (status.startsWith("PENDING") || examId == null) return "redirect:/academic/exams?view=pending";
        return "redirect:/academic/exams?view=approved";
    }
}
