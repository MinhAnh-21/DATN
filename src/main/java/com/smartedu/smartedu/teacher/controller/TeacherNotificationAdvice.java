package com.smartedu.smartedu.teacher.controller;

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
 * Đưa thông báo của giáo viên đang đăng nhập vào chuông thông báo trên các trang giáo viên.
 * Thông báo chưa đọc được đếm trên chuông; chỉ thành đã đọc khi giáo viên nhấn vào thông báo.
 */
@ControllerAdvice(basePackages = "com.smartedu.smartedu.teacher.controller")
public class TeacherNotificationAdvice {

    @Autowired
    private AppNotificationService notificationService;

    @ModelAttribute
    public void addTeacherNotifications(Model model, Principal principal, HttpServletRequest request) {
        if (principal == null || !"GET".equalsIgnoreCase(request.getMethod())) return;
        Integer userId = notificationService.findUserId(principal.getName());
        List<Map<String, Object>> items = notificationService.latestFor(userId);
        long unread = items.stream().filter(m -> Boolean.TRUE.equals(m.get("unread"))).count();
        model.addAttribute("headerNotifications", items);
        model.addAttribute("unreadNotificationsCount", unread);
    }
}
