package com.smartedu.smartedu.student.controller;

import com.smartedu.smartedu.notification.service.AppNotificationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;

import java.security.Principal;

/** Nhấn vào 1 thông báo trên chuông: đánh dấu đã đọc rồi mở bài học / môn học tương ứng. */
@Controller
@RequestMapping("/student/notifications")
public class StudentNotificationController {

    @Autowired
    private AppNotificationService notificationService;

    @GetMapping("/{id}/open")
    public String open(@PathVariable("id") Long id, Principal principal) {
        Integer userId = principal != null ? notificationService.findUserId(principal.getName()) : null;
        String[] n = notificationService.openForUser(id, userId);
        if (n == null) return "redirect:/student/dashboard";
        String link = AppNotificationService.linkOf(n[1], "/student/");
        return link != null ? "redirect:" + link : "redirect:/student/dashboard";
    }
}
