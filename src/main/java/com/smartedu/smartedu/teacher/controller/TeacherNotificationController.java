package com.smartedu.smartedu.teacher.controller;

import com.smartedu.smartedu.notification.service.AppNotificationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

import java.security.Principal;

/** Nhấn vào 1 thông báo trên chuông: đánh dấu đã đọc rồi chuyển tới bài thi tương ứng. */
@Controller
@RequestMapping("/teacher/notifications")
public class TeacherNotificationController {

    @Autowired
    private AppNotificationService notificationService;

    @GetMapping("/{id}/open")
    public String open(@PathVariable("id") Long id, Principal principal) {
        Integer userId = principal != null ? notificationService.findUserId(principal.getName()) : null;
        String[] n = notificationService.openForUser(id, userId);
        if (n == null) return "redirect:/teacher/dashboard";
        String link = AppNotificationService.linkOf(n[1], "/teacher/");
        if (link != null) return "redirect:" + link;
        Long examId = AppNotificationService.examIdOf(n[1]);
        if (examId == null) {
            String t = n[0];
            int colon = t.indexOf(':');
            examId = notificationService.findExamIdByTitle(colon >= 0 ? t.substring(colon + 1) : t);
        }
        Object[] route = notificationService.examRoute(examId);
        if (route == null || route[0] == null) return "redirect:/teacher/dashboard";
        StringBuilder sb = new StringBuilder("redirect:/teacher/class-detail?classId=").append(route[0]);
        if (route[1] != null) sb.append("&subjectId=").append(route[1]);
        sb.append("&view=lessons");
        return sb.toString();
    }
}
