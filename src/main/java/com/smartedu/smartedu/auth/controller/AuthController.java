package com.smartedu.smartedu.auth.controller;

import com.smartedu.smartedu.auth.service.AuthService;
import com.smartedu.smartedu.auth.service.PasswordResetService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Collection;

@Controller
public class AuthController {

    private final AuthService authService;
    private final PasswordResetService passwordResetService;

    public AuthController(AuthService authService, PasswordResetService passwordResetService) {
        this.authService = authService;
        this.passwordResetService = passwordResetService;
    }

    @GetMapping("/login")
    public String loginPage(@RequestParam(value = "error", required = false) String error,
                            @RequestParam(value = "logout", required = false) String logout,
                            @RequestParam(value = "registered", required = false) String registered,
                            @RequestParam(value = "resetSuccess", required = false) String resetSuccess,
                            Model model) {
        if (error != null) {
            model.addAttribute("errorMsg", "Sai tên đăng nhập hoặc mật khẩu!");
        }
        if (registered != null) {
            model.addAttribute("successMsg", "Đăng ký tài khoản thành công! Vui lòng đăng nhập.");
        }
        if (resetSuccess != null) {
            model.addAttribute("successMsg", "Đổi mật khẩu thành công! Vui lòng đăng nhập bằng mật khẩu mới.");
        }
        return "auth/login";
    }

    @GetMapping("/register")
    public String registerPage() {
        return "auth/register";
    }

    @PostMapping("/register")
    public String processRegister(@RequestParam("username") String username,
                                  @RequestParam("password") String password,
                                  @RequestParam(value = "fullName", required = false) String fullName,
                                  @RequestParam(value = "email", required = false) String email,
                                  @RequestParam(value = "phone", required = false) String phone,
                                  @RequestParam(value = "gender", required = false) String gender,
                                  @RequestParam(value = "roleType", required = false) String roleType,
                                  Model model) {
        try {
            authService.register(username, password, fullName, email, phone, gender, roleType);
            return "redirect:/login?registered";
        } catch (IllegalArgumentException ex) {
            String msg = ex.getMessage();
            if (msg != null && msg.toLowerCase().contains("email")) {
                model.addAttribute("emailError", msg);
            } else if (msg != null && (msg.toLowerCase().contains("tên đăng nhập") || msg.toLowerCase().contains("username"))) {
                model.addAttribute("usernameError", msg);
            } else if (msg != null && (msg.toLowerCase().contains("mật khẩu") || msg.toLowerCase().contains("password"))) {
                model.addAttribute("passwordError", msg);
            } else {
                model.addAttribute("errorMsg", msg);
            }
            model.addAttribute("username", username);
            model.addAttribute("fullName", fullName);
            model.addAttribute("email", email);
            model.addAttribute("phone", phone);
            model.addAttribute("gender", gender);
            model.addAttribute("roleType", roleType);
            return "auth/register";
        }
    }

    @GetMapping("/forgot-password")
    public String forgotPasswordPage() {
        return "auth/forgot-password";
    }

    @PostMapping("/forgot-password")
    public String processForgotPassword(@RequestParam("email") String email, Model model) {
        try {
            passwordResetService.requestPasswordReset(email);
            model.addAttribute("email", email != null ? email.trim() : "");
            model.addAttribute("successMsg",
                    "Nếu email tồn tại trong hệ thống, liên kết đặt lại mật khẩu đã được gửi tới hộp thư của bạn.");
        } catch (IllegalArgumentException ex) {
            model.addAttribute("errorMsg", ex.getMessage());
        } catch (Exception ex) {
            ex.printStackTrace();
            model.addAttribute("errorMsg", "Không thể gửi email lúc này. Vui lòng kiểm tra cấu hình SMTP và thử lại.");
        }
        return "auth/forgot-password";
    }

    @GetMapping("/reset-password")
    public String resetPasswordPage(@RequestParam(value = "token", required = false) String token,
                                    Model model) {
        if (!passwordResetService.isValidToken(token)) {
            model.addAttribute("tokenInvalid", true);
            model.addAttribute("errorMsg", "Liên kết đặt lại mật khẩu không hợp lệ hoặc đã hết hạn.");
            return "auth/reset-password";
        }
        model.addAttribute("token", token.trim());
        model.addAttribute("tokenInvalid", false);
        return "auth/reset-password";
    }

    @PostMapping("/reset-password")
    public String processResetPassword(@RequestParam("token") String token,
                                       @RequestParam("password") String password,
                                       @RequestParam("confirmPassword") String confirmPassword,
                                       Model model) {
        try {
            passwordResetService.resetPassword(token, password, confirmPassword);
            return "redirect:/login?resetSuccess";
        } catch (IllegalArgumentException ex) {
            model.addAttribute("token", token);
            model.addAttribute("tokenInvalid", !passwordResetService.isValidToken(token));
            model.addAttribute("errorMsg", ex.getMessage());
            return "auth/reset-password";
        }
    }

    @GetMapping("/")
    public String homePage(Authentication authentication, Model model) {
        if (authentication != null && authentication.isAuthenticated()) {
            String targetUrl = resolveRedirectUrlByAuthorities(authentication.getAuthorities());
            if (targetUrl != null) {
                return "redirect:" + targetUrl;
            }
            model.addAttribute("username", authentication.getName());
            model.addAttribute("authorities", authentication.getAuthorities());
        }
        return "index";
    }

    @GetMapping("/dashboard")
    public String dashboardRedirect(Authentication authentication) {
        if (authentication != null && authentication.isAuthenticated()) {
            String targetUrl = resolveRedirectUrlByAuthorities(authentication.getAuthorities());
            if (targetUrl != null) {
                return "redirect:" + targetUrl;
            }
        }
        return "redirect:/login";
    }

    private String resolveRedirectUrlByAuthorities(Collection<? extends GrantedAuthority> authorities) {
        if (authorities == null) {
            return null;
        }
        boolean isAdmin = false;
        boolean isAcademic = false;
        boolean isTeacher = false;
        boolean isStudent = false;

        for (GrantedAuthority authority : authorities) {
            if (authority == null || authority.getAuthority() == null) {
                continue;
            }
            String role = authority.getAuthority().trim().toUpperCase();
            if ("ROLE_ADMIN".equals(role) || "ADMIN".equals(role)) {
                isAdmin = true;
            } else if ("ROLE_ACADEMIC".equals(role) || "ACADEMIC".equals(role)) {
                isAcademic = true;
            } else if ("ROLE_TEACHER".equals(role) || "TEACHER".equals(role)) {
                isTeacher = true;
            } else if ("ROLE_STUDENT".equals(role) || "STUDENT".equals(role)) {
                isStudent = true;
            }
        }

        if (isAdmin) {
            return "/admin/dashboard";
        }
        if (isAcademic) {
            return "/academic/dashboard";
        }
        if (isTeacher) {
            return "/teacher/dashboard";
        }
        if (isStudent) {
            return "/student/dashboard";
        }
        return null;
    }

    @Component
    public static class LoginSuccessLogListener {

        @PersistenceContext
        private EntityManager entityManager;

        @EventListener
        @Transactional
        public void onAuthenticationSuccess(AuthenticationSuccessEvent event) {
            Authentication auth = event.getAuthentication();
            if (auth == null || auth.getName() == null || auth.getName().isBlank()) {
                return;
            }
            String username = auth.getName().trim();
            try {
                entityManager.createNativeQuery(
                                "CREATE TABLE IF NOT EXISTS system_logs (" +
                                        "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                                        "action VARCHAR(500) NOT NULL, " +
                                        "created_at DATETIME NOT NULL" +
                                        ")"
                        )
                        .executeUpdate();

                entityManager.createNativeQuery(
                                "INSERT INTO system_logs (action, created_at) VALUES (:action, :createdAt)"
                        )
                        .setParameter("action", "Tài khoản " + username + " đăng nhập hệ thống")
                        .setParameter("createdAt", Timestamp.valueOf(LocalDateTime.now()))
                        .executeUpdate();
            } catch (Exception ignored) {
            }
        }
    }
}