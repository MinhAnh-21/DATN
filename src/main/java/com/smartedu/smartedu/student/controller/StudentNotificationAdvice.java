package com.smartedu.smartedu.student.controller;

import com.smartedu.smartedu.notification.service.AppNotificationService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import java.security.Principal;
import java.util.List;
import java.util.Map;

/**
 * Đưa thông báo của học sinh đang đăng nhập vào chuông thông báo trên mọi trang học sinh.
 * Thông báo chỉ thành đã đọc khi học sinh nhấn vào.
 */
@ControllerAdvice(basePackages = "com.smartedu.smartedu.student.controller")
public class StudentNotificationAdvice {

    @Autowired
    private AppNotificationService notificationService;

    @ModelAttribute
    public void addStudentNotifications(Model model, Principal principal, HttpServletRequest request) {
        if (principal == null || !"GET".equalsIgnoreCase(request.getMethod())) return;
        Integer userId = notificationService.findUserId(principal.getName());
        List<Map<String, Object>> items = notificationService.latestFor(userId);
        long unread = items.stream().filter(m -> Boolean.TRUE.equals(m.get("unread"))).count();
        model.addAttribute("headerNotifications", items);
        model.addAttribute("unreadNotificationsCount", unread);
    }
}
