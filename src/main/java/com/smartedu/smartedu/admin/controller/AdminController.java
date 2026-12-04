package com.smartedu.smartedu.admin.controller;

import com.smartedu.smartedu.auth.entity.Role;
import com.smartedu.smartedu.auth.entity.User;
import com.smartedu.smartedu.auth.repository.RoleRepository;
import com.smartedu.smartedu.auth.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.lang.reflect.Method;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Controller
public class AdminController {

    private static final int DEFAULT_TOAST_SECONDS = 4;

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;

    @PersistenceContext
    private EntityManager entityManager;

    private volatile boolean systemLogsTableEnsured = false;
    private volatile boolean avatarColumnEnsured = false;

    public AdminController(UserRepository userRepository,
                           RoleRepository roleRepository,
                           PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.passwordEncoder = passwordEncoder;
    }

    public record AlertItem(String type, String message) {
    }

    public record ActivityItem(String timestamp, String action) {
    }

    public record UserRoleOption(Long id,
                                 String username,
                                 String fullName,
                                 String email,
                                 String phone,
                                 String currentRole,
                                 int status) {
    }

    private String resolvePrimaryRole(Authentication authentication) {
        if (authentication != null && authentication.getAuthorities() != null) {
            for (GrantedAuthority auth : authentication.getAuthorities()) {
                String r = auth.getAuthority().replace("ROLE_", "").trim().toUpperCase();
                if (!r.isEmpty()) {
                    return r;
                }
            }
        }
        return "ADMIN";
    }

    private String resolveRoleLabel(String roleCode) {
        return switch (roleCode.toUpperCase()) {
            case "ADMIN" -> "Quản trị viên";
            case "ACADEMIC_STAFF", "ACADEMIC" -> "Cán bộ đào tạo";
            case "TEACHER" -> "Giáo viên";
            case "STUDENT" -> "Học viên";
            default -> roleCode;
        };
    }

    private String resolveHomeUrlByRole(String roleCode) {
        return switch (roleCode.toUpperCase()) {
            case "ACADEMIC_STAFF", "ACADEMIC" -> "/academic/dashboard";
            case "TEACHER" -> "/teacher/dashboard";
            case "STUDENT" -> "/student/dashboard";
            default -> "/admin/dashboard";
        };
    }

    private String resolveProfileUrlByRole(String roleCode) {
        return switch (roleCode.toUpperCase()) {
            case "ADMIN" -> "/admin/profile";
            case "ACADEMIC_STAFF", "ACADEMIC" -> "/academic/profile";
            case "TEACHER" -> "/teacher/profile";
            case "STUDENT" -> "/student/profile";
            default -> "/admin/profile";
        };
    }

    private void populateCurrentUserProfileModel(Authentication authentication, Model model) {
        String username = (authentication != null && authentication.getName() != null)
                ? authentication.getName()
                : "admin";
        String roleCode = resolvePrimaryRole(authentication);
        String roleLabel = resolveRoleLabel(roleCode);
        String homeUrl = resolveHomeUrlByRole(roleCode);

        Long userId = null;
        String fullName = username;
        String email = "";
        String phone = "";
        String gender = "Nam";
        String avatar = "";

        List<Object[]> rows = safeNativeQueryList(
                "SELECT id_user, COALESCE(full_name, username), COALESCE(email, ''), COALESCE(phone, ''), " +
                        "COALESCE(gender, 'Nam'), COALESCE(avatar, '') " +
                        "FROM users WHERE username = '" + username.replace("'", "''") + "' LIMIT 1"
        );
        if (!rows.isEmpty()) {
            Object[] r = rows.get(0);
            if (r[0] != null) userId = ((Number) r[0]).longValue();
            if (r.length > 1 && r[1] != null && !r[1].toString().isBlank()) fullName = r[1].toString();
            if (r.length > 2 && r[2] != null) email = r[2].toString();
            if (r.length > 3 && r[3] != null) phone = r[3].toString();
            if (r.length > 4 && r[4] != null && !r[4].toString().isBlank()) gender = r[4].toString();
            if (r.length > 5 && r[5] != null) avatar = r[5].toString();
        }

        model.addAttribute("currentUserId", userId);
        model.addAttribute("currentUser", username);
        model.addAttribute("currentUserFullName", fullName);
        model.addAttribute("currentUserRole", roleCode);
        model.addAttribute("currentUserRoleLabel", roleLabel);
        model.addAttribute("currentUserEmail", email);
        model.addAttribute("currentUserPhone", phone);
        model.addAttribute("currentUserGender", gender);
        model.addAttribute("currentUserAvatar", avatar);
        model.addAttribute("homeUrl", homeUrl);
    }

    private void populateCommonAdminModel(Authentication authentication, Model model, String activeMenu) {
        populateCurrentUserProfileModel(authentication, model);
        model.addAttribute("activeMenu", activeMenu);
        if (!model.containsAttribute("toastAutoHideSeconds")) {
            model.addAttribute("toastAutoHideSeconds", DEFAULT_TOAST_SECONDS);
        }
    }

    @GetMapping("/admin/profile")
    public String adminProfilePage(Authentication authentication, Model model) {
        populateCommonAdminModel(authentication, model, "profile");
        return "admin/profile";
    }

    @PostMapping("/profile/update")
    @Transactional
    public String updateProfile(Authentication authentication,
                                @RequestParam(required = false, defaultValue = "") String fullName,
                                @RequestParam(required = false, defaultValue = "") String email,
                                @RequestParam(required = false, defaultValue = "") String phone,
                                @RequestParam(required = false, defaultValue = "Nam") String gender,
                                @RequestParam(required = false, defaultValue = "") String avatarUrl,
                                RedirectAttributes redirectAttributes) {
        String profileRedirect = "redirect:" + resolveProfileUrlByRole(resolvePrimaryRole(authentication));
        String username = (authentication != null && authentication.getName() != null)
                ? authentication.getName()
                : "";
        if (username.isBlank()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không xác định được tài khoản đang đăng nhập.");
            redirectAttributes.addFlashAttribute("toastAutoHideSeconds", DEFAULT_TOAST_SECONDS);
            return profileRedirect;
        }

        String cleanFullName = fullName.trim();
        String cleanEmail = email.trim().toLowerCase();
        String cleanPhone = phone.trim();
        String cleanGender = gender.trim().isEmpty() ? "Nam" : gender.trim();
        String cleanAvatar = avatarUrl != null ? avatarUrl.trim() : "";

        if (cleanFullName.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Họ và tên không được để trống.");
            redirectAttributes.addFlashAttribute("toastAutoHideSeconds", DEFAULT_TOAST_SECONDS);
            return profileRedirect;
        }

        if (!cleanEmail.isEmpty() && !cleanEmail.matches("^[A-Za-z0-9._%+-]+@gmail\\.com$")) {
            redirectAttributes.addFlashAttribute("errorMessage", "Email phải có định dạng @gmail.com.");
            redirectAttributes.addFlashAttribute("toastAutoHideSeconds", DEFAULT_TOAST_SECONDS);
            return profileRedirect;
        }

        if (!cleanPhone.isEmpty() && !cleanPhone.matches("^0\\d{9,11}$")) {
            redirectAttributes.addFlashAttribute("errorMessage", "Số điện thoại phải là chữ số, bắt đầu từ 0 và dài từ 10 đến 12 ký tự.");
            redirectAttributes.addFlashAttribute("toastAutoHideSeconds", DEFAULT_TOAST_SECONDS);
            return profileRedirect;
        }

        try {
            ensureAvatarColumnLongText();
            entityManager.createNativeQuery(
                            "UPDATE users SET full_name = :fullName, email = :email, phone = :phone, gender = :gender, avatar = :avatar " +
                                    "WHERE username = :username"
                    )
                    .setParameter("fullName", cleanFullName)
                    .setParameter("email", cleanEmail)
                    .setParameter("phone", cleanPhone)
                    .setParameter("gender", cleanGender)
                    .setParameter("avatar", cleanAvatar)
                    .setParameter("username", username)
                    .executeUpdate();

            recordSystemLog("Tài khoản " + username + " cập nhật thông tin cá nhân");
            redirectAttributes.addFlashAttribute("successMessage", "Đã cập nhật thông tin cá nhân thành công.");
            redirectAttributes.addFlashAttribute("toastAutoHideSeconds", DEFAULT_TOAST_SECONDS);
        } catch (Exception ex) {
            Throwable root = ex;
            while (root.getCause() != null && root.getCause() != root) {
                root = root.getCause();
            }
            String errMsg = root.getMessage() != null ? root.getMessage() : String.valueOf(ex.getMessage());
            redirectAttributes.addFlashAttribute("errorMessage", "Không thể lưu thông tin cá nhân: " + errMsg);
            redirectAttributes.addFlashAttribute("toastAutoHideSeconds", DEFAULT_TOAST_SECONDS);
        }
        return profileRedirect;
    }

    private boolean isStoredPasswordValid(String rawCurrentPassword, String storedPassword) {
        if (rawCurrentPassword == null || storedPassword == null || storedPassword.isBlank()) {
            return false;
        }
        try {
            if (passwordEncoder.matches(rawCurrentPassword, storedPassword)) {
                return true;
            }
        } catch (Exception ignored) {
        }

        String trimmedStored = storedPassword.trim();
        boolean looksLikeBcrypt = trimmedStored.startsWith("$2a$")
                || trimmedStored.startsWith("$2b$")
                || trimmedStored.startsWith("$2y$");
        if (!looksLikeBcrypt && storedPassword.equals(rawCurrentPassword)) {
            return true;
        }
        if (trimmedStored.startsWith("{noop}") && trimmedStored.substring(6).equals(rawCurrentPassword)) {
            return true;
        }
        return false;
    }

    @PostMapping("/profile/change-password")
    @Transactional
    public Object changePassword(Authentication authentication,
                                 @RequestHeader(value = "X-Requested-With", required = false) String requestedWith,
                                 @RequestHeader(value = "Accept", required = false) String acceptHeader,
                                 @RequestParam(required = false, defaultValue = "") String currentPassword,
                                 @RequestParam(required = false, defaultValue = "") String newPassword,
                                 @RequestParam(required = false, defaultValue = "") String confirmPassword,
                                 RedirectAttributes redirectAttributes) {
        boolean isAjax = "XMLHttpRequest".equalsIgnoreCase(requestedWith)
                || (acceptHeader != null && acceptHeader.contains("application/json"));

        String profileRedirect = "redirect:" + resolveProfileUrlByRole(resolvePrimaryRole(authentication));
        String username = (authentication != null && authentication.getName() != null)
                ? authentication.getName()
                : "";
        if (username.isBlank()) {
            String msg = "Không xác định được tài khoản đang đăng nhập.";
            if (isAjax) {
                return ResponseEntity.badRequest().body(Map.of("success", false, "field", "currentPassword", "message", msg));
            }
            redirectAttributes.addFlashAttribute("errorMessage", msg);
            return profileRedirect;
        }

        if (currentPassword.isBlank()) {
            String msg = "Vui lòng nhập mật khẩu hiện tại";
            if (isAjax) {
                return ResponseEntity.badRequest().body(Map.of("success", false, "field", "currentPassword", "message", msg));
            }
            redirectAttributes.addFlashAttribute("errorMessage", msg);
            return profileRedirect;
        }

        if (newPassword.isBlank()) {
            String msg = "Vui lòng nhập mật khẩu mới";
            if (isAjax) {
                return ResponseEntity.badRequest().body(Map.of("success", false, "field", "newPassword", "message", msg));
            }
            redirectAttributes.addFlashAttribute("errorMessage", msg);
            return profileRedirect;
        }

        if (newPassword.length() < 6) {
            String msg = "Mật khẩu mới phải có ít nhất 6 ký tự";
            if (isAjax) {
                return ResponseEntity.badRequest().body(Map.of("success", false, "field", "newPassword", "message", msg));
            }
            redirectAttributes.addFlashAttribute("errorMessage", msg);
            return profileRedirect;
        }

        if (!newPassword.matches(".*[A-Z].*")) {
            String msg = "Mật khẩu mới phải có ít nhất 1 chữ hoa (A-Z)";
            if (isAjax) {
                return ResponseEntity.badRequest().body(Map.of("success", false, "field", "newPassword", "message", msg));
            }
            redirectAttributes.addFlashAttribute("errorMessage", msg);
            return profileRedirect;
        }

        if (!newPassword.matches(".*[^A-Za-z0-9].*")) {
            String msg = "Mật khẩu mới phải có ít nhất 1 ký tự đặc biệt";
            if (isAjax) {
                return ResponseEntity.badRequest().body(Map.of("success", false, "field", "newPassword", "message", msg));
            }
            redirectAttributes.addFlashAttribute("errorMessage", msg);
            return profileRedirect;
        }

        if (confirmPassword.isBlank()) {
            String msg = "Vui lòng nhập lại mật khẩu mới";
            if (isAjax) {
                return ResponseEntity.badRequest().body(Map.of("success", false, "field", "confirmPassword", "message", msg));
            }
            redirectAttributes.addFlashAttribute("errorMessage", msg);
            return profileRedirect;
        }

        if (!newPassword.equals(confirmPassword)) {
            String msg = "Mật khẩu mới và xác nhận mật khẩu không khớp";
            if (isAjax) {
                return ResponseEntity.badRequest().body(Map.of("success", false, "field", "confirmPassword", "message", msg));
            }
            redirectAttributes.addFlashAttribute("errorMessage", msg);
            return profileRedirect;
        }

        User user = userRepository.findByUsername(username).orElse(null);
        if (user == null) {
            String msg = "Không tìm thấy tài khoản trong cơ sở dữ liệu";
            if (isAjax) {
                return ResponseEntity.badRequest().body(Map.of("success", false, "field", "currentPassword", "message", msg));
            }
            redirectAttributes.addFlashAttribute("errorMessage", msg);
            return profileRedirect;
        }

        if (!isStoredPasswordValid(currentPassword, user.getPassword())) {
            String msg = "Mật khẩu hiện tại không đúng";
            if (isAjax) {
                return ResponseEntity.badRequest().body(Map.of("success", false, "field", "currentPassword", "message", msg));
            }
            redirectAttributes.addFlashAttribute("errorMessage", msg);
            return profileRedirect;
        }

        user.setPassword(passwordEncoder.encode(newPassword));
        userRepository.saveAndFlush(user);

        recordSystemLog("Tài khoản " + username + " đã đổi mật khẩu");
        String successMsg = "Đổi mật khẩu thành công.";
        if (isAjax) {
            return ResponseEntity.ok(Map.of("success", true, "message", successMsg));
        }
        redirectAttributes.addFlashAttribute("successMessage", successMsg);
        redirectAttributes.addFlashAttribute("toastAutoHideSeconds", DEFAULT_TOAST_SECONDS);
        return profileRedirect;
    }

    @GetMapping({"/admin", "/admin/", "/admin/dashboard"})
    public String dashboard(Authentication authentication, Model model) {
        populateCommonAdminModel(authentication, model, "dashboard");

        long totalUsers = userRepository.count();

        Map<String, Long> roleCounts = new HashMap<>();
        roleCounts.put("ADMIN", 0L);
        roleCounts.put("TEACHER", 0L);
        roleCounts.put("ACADEMIC_STAFF", 0L);
        roleCounts.put("STUDENT", 0L);

        List<Object[]> roleRows = safeNativeQueryList(
                "SELECT UPPER(r.role_name), COUNT(DISTINCT ur.users_id_user) " +
                        "FROM roles r " +
                        "LEFT JOIN user_roles ur ON ur.roles_id_roles = r.id_roles " +
                        "GROUP BY UPPER(r.role_name)"
        );

        for (Object[] row : roleRows) {
            if (row[0] != null && row[1] != null) {
                roleCounts.put(row[0].toString().trim().toUpperCase(), ((Number) row[1]).longValue());
            }
        }

        long adminCount = roleCounts.getOrDefault("ADMIN", 0L);
        long teacherCount = roleCounts.getOrDefault("TEACHER", 0L);
        long staffCount = roleCounts.getOrDefault("ACADEMIC_STAFF", 0L);
        long studentCount = roleCounts.getOrDefault("STUDENT", 0L);

        long activeUsersCount = countActiveUsersFromDb();
        List<AlertItem> systemAlerts = loadSystemAlertsFromDb();

        List<String> trafficLabels = new ArrayList<>();
        List<Long> userTrafficValues = new ArrayList<>();
        List<Long> userRegisteredValues = new ArrayList<>();
        load7DayUserTrafficSeriesFromDb(trafficLabels, userTrafficValues, userRegisteredValues);

        List<ActivityItem> recentActivities = loadSystemLogsFromDb(15);
        List<UserRoleOption> userRoleOptions = loadUserRoleOptionsFromDb();

        model.addAttribute("totalUsersDisplay", String.format("%,d", totalUsers));
        model.addAttribute("adminCount", adminCount);
        model.addAttribute("teacherCount", teacherCount);
        model.addAttribute("staffCount", staffCount);
        model.addAttribute("studentCount", studentCount);
        model.addAttribute("activeUsersCount", activeUsersCount);
        model.addAttribute("studentsDisplay", studentCount);
        model.addAttribute("teachersDisplay", teacherCount);
        model.addAttribute("systemAlerts", systemAlerts);
        model.addAttribute("trafficLabels", trafficLabels);
        model.addAttribute("userTrafficValues", userTrafficValues);
        model.addAttribute("userRegisteredValues", userRegisteredValues);
        model.addAttribute("recentActivities", recentActivities);
        model.addAttribute("userRoleOptions", userRoleOptions);
        return "admin/dashboard";
    }

    @GetMapping("/admin/users")
    public String usersPage(Authentication authentication, Model model) {
        populateCommonAdminModel(authentication, model, "users");
        model.addAttribute("userRoleOptions", loadUserRoleOptionsFromDb());
        return "admin/users";
    }

    @GetMapping("/admin/logs")
    public String logsPage(Authentication authentication, Model model) {
        populateCommonAdminModel(authentication, model, "logs");
        model.addAttribute("systemLogs", loadSystemLogsFromDb(100));
        return "admin/logs";
    }

    @GetMapping("/admin/statistics")
    public String statisticsPage(Authentication authentication, Model model) {
        populateCommonAdminModel(authentication, model, "statistics");

        long totalUsers = userRepository.count();
        Map<String, Long> roleCounts = new HashMap<>();
        roleCounts.put("ADMIN", 0L);
        roleCounts.put("TEACHER", 0L);
        roleCounts.put("ACADEMIC_STAFF", 0L);
        roleCounts.put("STUDENT", 0L);

        List<Object[]> roleRows = safeNativeQueryList(
                "SELECT UPPER(r.role_name), COUNT(DISTINCT ur.users_id_user) " +
                        "FROM roles r " +
                        "LEFT JOIN user_roles ur ON ur.roles_id_roles = r.id_roles " +
                        "GROUP BY UPPER(r.role_name)"
        );
        for (Object[] row : roleRows) {
            if (row[0] != null && row[1] != null) {
                roleCounts.put(row[0].toString().trim().toUpperCase(), ((Number) row[1]).longValue());
            }
        }

        List<String> trafficLabels = new ArrayList<>();
        List<Long> trafficValues = new ArrayList<>();
        load7DayRegistrationsFromDb(trafficLabels, trafficValues);

        LocalDate today = LocalDate.now();
        String monthRegMonthTitle = "Số lượng đăng ký tháng " + today.getMonthValue() + "/" + today.getYear();
        List<String> monthRegLabels = new ArrayList<>();
        List<Long> monthStudentRegValues = new ArrayList<>();
        List<Long> monthTeacherRegValues = new ArrayList<>();
        loadCurrentMonthStudentAndTeacherRegistrationsFromDb(today, monthRegLabels, monthStudentRegValues, monthTeacherRegValues);

        model.addAttribute("totalUsers", totalUsers);
        model.addAttribute("adminCount", roleCounts.getOrDefault("ADMIN", 0L));
        model.addAttribute("staffCount", roleCounts.getOrDefault("ACADEMIC_STAFF", 0L));
        model.addAttribute("teacherCount", roleCounts.getOrDefault("TEACHER", 0L));
        model.addAttribute("studentCount", roleCounts.getOrDefault("STUDENT", 0L));
        model.addAttribute("activeUsersCount", countActiveUsersFromDb());
        model.addAttribute("trafficLabels", trafficLabels);
        model.addAttribute("trafficValues", trafficValues);
        model.addAttribute("monthRegMonthTitle", monthRegMonthTitle);
        model.addAttribute("monthRegLabels", monthRegLabels);
        model.addAttribute("monthStudentRegValues", monthStudentRegValues);
        model.addAttribute("monthTeacherRegValues", monthTeacherRegValues);
        model.addAttribute("userRoleOptions", loadUserRoleOptionsFromDb());
        return "admin/statistics";
    }

    private void loadCurrentMonthStudentAndTeacherRegistrationsFromDb(LocalDate referenceDate,
                                                                      List<String> labels,
                                                                      List<Long> studentSeries,
                                                                      List<Long> teacherSeries) {
        LocalDate firstDayOfMonth = referenceDate.withDayOfMonth(1);
        int daysInMonth = referenceDate.lengthOfMonth();
        LocalDate lastDayOfMonth = referenceDate.withDayOfMonth(daysInMonth);

        Map<LocalDate, Long> studentByDay = new LinkedHashMap<>();
        Map<LocalDate, Long> teacherByDay = new LinkedHashMap<>();

        for (int dayNum = 1; dayNum <= daysInMonth; dayNum++) {
            LocalDate d = referenceDate.withDayOfMonth(dayNum);
            labels.add(String.format("%02d", dayNum));
            studentByDay.put(d, 0L);
            teacherByDay.put(d, 0L);
        }

        if (columnExistsInCurrentDb("users", "created_at")) {
            List<Object[]> rows = safeNativeQueryList(
                    "SELECT DATE(u.created_at), UPPER(r.role_name), COUNT(DISTINCT u.id_user) " +
                            "FROM users u " +
                            "JOIN user_roles ur ON ur.users_id_user = u.id_user " +
                            "JOIN roles r ON r.id_roles = ur.roles_id_roles " +
                            "WHERE u.created_at IS NOT NULL " +
                            "  AND DATE(u.created_at) >= '" + firstDayOfMonth + "' " +
                            "  AND DATE(u.created_at) <= '" + lastDayOfMonth + "' " +
                            "  AND UPPER(r.role_name) IN ('STUDENT', 'TEACHER') " +
                            "GROUP BY DATE(u.created_at), UPPER(r.role_name)"
            );
            for (Object[] r : rows) {
                LocalDate day = toLocalDateSafe(r[0]);
                String role = r.length > 1 && r[1] != null ? r[1].toString().trim().toUpperCase() : "";
                long cnt = r.length > 2 && r[2] != null ? ((Number) r[2]).longValue() : 0L;
                if (day != null) {
                    if ("STUDENT".equals(role) && studentByDay.containsKey(day)) {
                        studentByDay.put(day, cnt);
                    } else if ("TEACHER".equals(role) && teacherByDay.containsKey(day)) {
                        teacherByDay.put(day, cnt);
                    }
                }
            }
        }

        studentSeries.addAll(studentByDay.values());
        teacherSeries.addAll(teacherByDay.values());
    }

    @PostMapping("/admin/users/create")
    @Transactional
    public String createUserByAdmin(@RequestParam String username,
                                    @RequestParam String password,
                                    @RequestParam String fullName,
                                    @RequestParam String email,
                                    @RequestParam(required = false, defaultValue = "") String phone,
                                    @RequestParam(required = false, defaultValue = "Nam") String gender,
                                    @RequestParam(required = false, defaultValue = "STUDENT") String roleName,
                                    @RequestParam(required = false, defaultValue = "/admin/dashboard") String redirectTo,
                                    RedirectAttributes redirectAttributes) {
        String safeRedirect = normalizeAdminRedirect(redirectTo);
        String cleanUsername = username.trim();
        String cleanEmail = email.trim();
        String cleanFullName = fullName.trim();
        String normalizedRole = roleName.trim().toUpperCase();

        if (cleanUsername.isEmpty() || password.isBlank() || cleanFullName.isEmpty() || cleanEmail.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Vui lòng nhập đầy đủ tên đăng nhập, mật khẩu, họ tên và email.");
            redirectAttributes.addFlashAttribute("toastAutoHideSeconds", DEFAULT_TOAST_SECONDS);
            return safeRedirect;
        }

        Object existsUsername = safeSingleResult(
                "SELECT COUNT(*) FROM users WHERE username = '" + cleanUsername.replace("'", "''") + "'"
        );
        if (existsUsername != null && ((Number) existsUsername).longValue() > 0) {
            redirectAttributes.addFlashAttribute("errorMessage", "Tên đăng nhập '" + cleanUsername + "' đã tồn tại.");
            redirectAttributes.addFlashAttribute("toastAutoHideSeconds", DEFAULT_TOAST_SECONDS);
            return safeRedirect;
        }

        Object existsEmail = safeSingleResult(
                "SELECT COUNT(*) FROM users WHERE email = '" + cleanEmail.replace("'", "''") + "'"
        );
        if (existsEmail != null && ((Number) existsEmail).longValue() > 0) {
            redirectAttributes.addFlashAttribute("errorMessage", "Email '" + cleanEmail + "' đã được sử dụng.");
            redirectAttributes.addFlashAttribute("toastAutoHideSeconds", DEFAULT_TOAST_SECONDS);
            return safeRedirect;
        }

        Role role = roleRepository.findByRoleName(normalizedRole)
                .orElseGet(() -> roleRepository.findByRoleName("STUDENT").orElse(null));
        if (role == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy vai trò " + normalizedRole + " trong cơ sở dữ liệu.");
            redirectAttributes.addFlashAttribute("toastAutoHideSeconds", DEFAULT_TOAST_SECONDS);
            return safeRedirect;
        }

        User newUser = new User();
        newUser.setUsername(cleanUsername);
        newUser.setPassword(passwordEncoder.encode(password));
        newUser.setFullName(cleanFullName);
        newUser.setEmail(cleanEmail);
        newUser.setPhone(phone.trim());
        newUser.setGender(gender.trim());
        newUser.setAvatar("");
        newUser.setStatus((byte) 1);
        populateCreatedAtIfPresent(newUser);

        userRepository.saveAndFlush(newUser);

        Object userIdObj = safeSingleResult(
                "SELECT id_user FROM users WHERE username = '" + cleanUsername.replace("'", "''") + "' LIMIT 1"
        );
        if (userIdObj != null) {
            long newUserId = ((Number) userIdObj).longValue();
            entityManager.createNativeQuery(
                            "INSERT IGNORE INTO user_roles (users_id_user, roles_id_roles) VALUES (:userId, :roleId)"
                    )
                    .setParameter("userId", newUserId)
                    .setParameter("roleId", role.getIdRoles())
                    .executeUpdate();
        }

        recordSystemLog("Tài khoản " + cleanUsername + " được tạo với vai trò " + normalizedRole);

        redirectAttributes.addFlashAttribute("successMessage",
                "Đã tạo tài khoản '" + cleanUsername + "' với vai trò " + normalizedRole + ".");
        redirectAttributes.addFlashAttribute("toastAutoHideSeconds", DEFAULT_TOAST_SECONDS);
        return safeRedirect;
    }

    @PostMapping("/admin/users/manage")
    @Transactional
    public String manageUserByAdmin(@RequestParam Long userId,
                                    @RequestParam String roleName,
                                    @RequestParam(required = false, defaultValue = "1") int status,
                                    @RequestParam(required = false, defaultValue = "/admin/users") String redirectTo,
                                    RedirectAttributes redirectAttributes) {
        String safeRedirect = normalizeAdminRedirect(redirectTo);
        String normalizedRole = roleName != null ? roleName.trim().toUpperCase() : "";
        int normalizedStatus = (status == 0) ? 0 : 1;

        Object usernameObj = safeSingleResult(
                "SELECT username FROM users WHERE id_user = " + userId + " LIMIT 1"
        );
        if (usernameObj == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy tài khoản với ID " + userId + ".");
            redirectAttributes.addFlashAttribute("toastAutoHideSeconds", DEFAULT_TOAST_SECONDS);
            return safeRedirect;
        }

        Role role = roleRepository.findByRoleName(normalizedRole).orElse(null);
        if (role == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Vai trò " + normalizedRole + " không tồn tại.");
            redirectAttributes.addFlashAttribute("toastAutoHideSeconds", DEFAULT_TOAST_SECONDS);
            return safeRedirect;
        }

        entityManager.createNativeQuery("UPDATE users SET status = :status WHERE id_user = :userId")
                .setParameter("status", normalizedStatus)
                .setParameter("userId", userId)
                .executeUpdate();

        entityManager.createNativeQuery("DELETE FROM user_roles WHERE users_id_user = :userId")
                .setParameter("userId", userId)
                .executeUpdate();

        entityManager.createNativeQuery(
                        "INSERT IGNORE INTO user_roles (users_id_user, roles_id_roles) VALUES (:userId, :roleId)"
                )
                .setParameter("userId", userId)
                .setParameter("roleId", role.getIdRoles())
                .executeUpdate();

        String statusLabel = normalizedStatus == 1 ? "Hoạt động" : "Tạm khóa";
        recordSystemLog("Cập nhật vai trò tài khoản " + usernameObj + " thành " + normalizedRole + " (trạng thái: " + statusLabel + ")");

        redirectAttributes.addFlashAttribute("successMessage",
                "Đã cập nhật tài khoản '" + usernameObj + "' -> vai trò " + normalizedRole + ", trạng thái: " + statusLabel + ".");
        redirectAttributes.addFlashAttribute("toastAutoHideSeconds", DEFAULT_TOAST_SECONDS);
        return safeRedirect;
    }

    private void ensureAvatarColumnLongText() {
        if (avatarColumnEnsured) {
            return;
        }
        try {
            if (columnExistsInCurrentDb("users", "avatar")) {
                entityManager.createNativeQuery("ALTER TABLE users MODIFY COLUMN avatar LONGTEXT").executeUpdate();
            }
            avatarColumnEnsured = true;
        } catch (Exception ignored) {
        }
    }

    private void ensureSystemLogsTable() {
        if (systemLogsTableEnsured) {
            return;
        }
        try {
            entityManager.createNativeQuery(
                    "CREATE TABLE IF NOT EXISTS system_logs (" +
                            "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                            "action VARCHAR(500) NOT NULL, " +
                            "created_at DATETIME NOT NULL" +
                            ")"
            ).executeUpdate();
            systemLogsTableEnsured = true;
        } catch (Exception ignored) {
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    protected void recordSystemLog(String action) {
        if (action == null || action.isBlank()) {
            return;
        }
        try {
            ensureSystemLogsTable();
            entityManager.createNativeQuery(
                            "INSERT INTO system_logs (action, created_at) VALUES (:action, :createdAt)"
                    )
                    .setParameter("action", action.trim())
                    .setParameter("createdAt", Timestamp.valueOf(LocalDateTime.now()))
                    .executeUpdate();
        } catch (Exception ignored) {
        }
    }

    private String normalizeAdminRedirect(String target) {
        if (target == null || !target.startsWith("/admin/")) {
            return "redirect:/admin/dashboard";
        }
        return "redirect:" + target;
    }

    private List<UserRoleOption> loadUserRoleOptionsFromDb() {
        List<UserRoleOption> options = new ArrayList<>();
        List<Object[]> rows = safeNativeQueryList(
                "SELECT u.id_user, u.username, COALESCE(u.full_name, u.username), COALESCE(u.email, ''), " +
                        "COALESCE(u.phone, ''), COALESCE(UPPER(r.role_name), 'CHƯA GÁN'), COALESCE(u.status, 1) " +
                        "FROM users u " +
                        "LEFT JOIN user_roles ur ON ur.users_id_user = u.id_user " +
                        "LEFT JOIN roles r ON r.id_roles = ur.roles_id_roles " +
                        "ORDER BY u.id_user ASC"
        );
        for (Object[] r : rows) {
            if (r[0] != null && r[1] != null) {
                options.add(new UserRoleOption(
                        ((Number) r[0]).longValue(),
                        r[1].toString(),
                        r[2] != null ? r[2].toString() : r[1].toString(),
                        r[3] != null ? r[3].toString() : "",
                        r[4] != null ? r[4].toString() : "",
                        r[5] != null ? r[5].toString() : "CHƯA GÁN",
                        r[6] != null ? ((Number) r[6]).intValue() : 1
                ));
            }
        }
        return options;
    }

    private void populateCreatedAtIfPresent(User user) {
        for (Method method : user.getClass().getMethods()) {
            if (method.getName().equals("setCreatedAt") && method.getParameterCount() == 1) {
                Class<?> paramType = method.getParameterTypes()[0];
                try {
                    if (paramType == LocalDateTime.class) {
                        method.invoke(user, LocalDateTime.now());
                        return;
                    }
                    if (paramType == Timestamp.class) {
                        method.invoke(user, Timestamp.valueOf(LocalDateTime.now()));
                        return;
                    }
                    if (paramType == Date.class) {
                        method.invoke(user, new Date());
                        return;
                    }
                    if (paramType == Instant.class) {
                        method.invoke(user, Instant.now());
                        return;
                    }
                } catch (Exception ignored) {
                }
            }
        }
    }

    private long countActiveUsersFromDb() {
        Object activeObj = safeSingleResult("SELECT COUNT(*) FROM users WHERE status = 1");
        if (activeObj != null) {
            return ((Number) activeObj).longValue();
        }
        return userRepository.count();
    }

    private List<AlertItem> loadSystemAlertsFromDb() {
        List<AlertItem> alerts = new ArrayList<>();

        Object pendingUsersObj = safeSingleResult("SELECT COUNT(*) FROM users WHERE status = 0");
        long pendingUsers = pendingUsersObj != null ? ((Number) pendingUsersObj).longValue() : 0L;
        if (pendingUsers > 0) {
            alerts.add(new AlertItem("warn", pendingUsers + " tài khoản người dùng đang chờ phê duyệt"));
        }

        if (alerts.isEmpty()) {
            alerts.add(new AlertItem("danger", "Không có cảnh báo hệ thống mới trong cơ sở dữ liệu"));
        }
        return alerts;
    }

    private LocalDate toLocalDateSafe(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof LocalDate ld) {
            return ld;
        }
        if (raw instanceof LocalDateTime ldt) {
            return ldt.toLocalDate();
        }
        if (raw instanceof Timestamp ts) {
            return ts.toLocalDateTime().toLocalDate();
        }
        if (raw instanceof java.sql.Date sqlDate) {
            return sqlDate.toLocalDate();
        }
        if (raw instanceof Date d) {
            return d.toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
        }
        String s = raw.toString().trim();
        if (s.length() >= 10) {
            s = s.substring(0, 10);
        }
        try {
            return LocalDate.parse(s);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void load7DayRegistrationsFromDb(List<String> labels, List<Long> values) {
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("dd/MM");
        LocalDate today = LocalDate.now();
        Map<LocalDate, Long> countsByDay = new LinkedHashMap<>();
        for (int i = 6; i >= 0; i--) {
            LocalDate d = today.minusDays(i);
            countsByDay.put(d, 0L);
            labels.add(d.format(fmt));
        }

        if (columnExistsInCurrentDb("users", "created_at")) {
            List<Object[]> regRows = safeNativeQueryList(
                    "SELECT DATE(created_at), COUNT(*) " +
                            "FROM users " +
                            "WHERE created_at IS NOT NULL " +
                            "  AND DATE(created_at) >= DATE_SUB(CURDATE(), INTERVAL 6 DAY) " +
                            "GROUP BY DATE(created_at)"
            );

            for (Object[] r : regRows) {
                LocalDate day = toLocalDateSafe(r[0]);
                if (day != null && r[1] != null && countsByDay.containsKey(day)) {
                    countsByDay.put(day, ((Number) r[1]).longValue());
                }
            }
        }

        values.addAll(countsByDay.values());
    }

    private void load7DayUserTrafficSeriesFromDb(List<String> labels,
                                                 List<Long> allUsersSeries,
                                                 List<Long> registeredUsersSeries) {
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("dd/MM");
        LocalDate today = LocalDate.now();

        Map<LocalDate, Long> registeredAdminOrStudentByDay = new LinkedHashMap<>();
        Map<LocalDate, Set<String>> loggedInNonAdminUsersByDay = new LinkedHashMap<>();

        for (int i = 6; i >= 0; i--) {
            LocalDate d = today.minusDays(i);
            labels.add(d.format(fmt));
            registeredAdminOrStudentByDay.put(d, 0L);
            loggedInNonAdminUsersByDay.put(d, new HashSet<>());
        }

        Set<String> adminUsernames = new HashSet<>();
        Set<String> nonAdminUsernames = new HashSet<>();
        List<Object[]> userRoleRows = safeNativeQueryList(
                "SELECT LOWER(u.username), UPPER(COALESCE(r.role_name, '')) " +
                        "FROM users u " +
                        "LEFT JOIN user_roles ur ON ur.users_id_user = u.id_user " +
                        "LEFT JOIN roles r ON r.id_roles = ur.roles_id_roles " +
                        "WHERE u.username IS NOT NULL"
        );
        for (Object[] r : userRoleRows) {
            if (r[0] != null && !r[0].toString().isBlank()) {
                String uname = r[0].toString().trim().toLowerCase();
                String role = r.length > 1 && r[1] != null ? r[1].toString().trim().toUpperCase() : "";
                if ("ADMIN".equals(role)) {
                    adminUsernames.add(uname);
                } else {
                    nonAdminUsernames.add(uname);
                }
            }
        }

        if (columnExistsInCurrentDb("users", "created_at")) {
            List<Object[]> regRows = safeNativeQueryList(
                    "SELECT DATE(u.created_at), COUNT(DISTINCT u.id_user) " +
                            "FROM users u " +
                            "JOIN user_roles ur ON ur.users_id_user = u.id_user " +
                            "JOIN roles r ON r.id_roles = ur.roles_id_roles " +
                            "WHERE u.created_at IS NOT NULL " +
                            "  AND DATE(u.created_at) >= DATE_SUB(CURDATE(), INTERVAL 6 DAY) " +
                            "  AND UPPER(r.role_name) IN ('ADMIN', 'STUDENT') " +
                            "GROUP BY DATE(u.created_at)"
            );
            for (Object[] r : regRows) {
                LocalDate day = toLocalDateSafe(r[0]);
                if (day != null && r[1] != null && registeredAdminOrStudentByDay.containsKey(day)) {
                    registeredAdminOrStudentByDay.put(day, ((Number) r[1]).longValue());
                }
            }
        }

        if (columnExistsInCurrentDb("users", "last_login_at")) {
            List<Object[]> loginColRows = safeNativeQueryList(
                    "SELECT DATE(u.last_login_at), LOWER(u.username), UPPER(COALESCE(r.role_name, '')) " +
                            "FROM users u " +
                            "LEFT JOIN user_roles ur ON ur.users_id_user = u.id_user " +
                            "LEFT JOIN roles r ON r.id_roles = ur.roles_id_roles " +
                            "WHERE u.last_login_at IS NOT NULL " +
                            "  AND DATE(u.last_login_at) >= DATE_SUB(CURDATE(), INTERVAL 6 DAY)"
            );
            for (Object[] r : loginColRows) {
                LocalDate day = toLocalDateSafe(r[0]);
                if (day != null && r[1] != null && loggedInNonAdminUsersByDay.containsKey(day)) {
                    String uname = r[1].toString().trim().toLowerCase();
                    String role = r.length > 2 && r[2] != null ? r[2].toString().trim().toUpperCase() : "";
                    if (!"ADMIN".equals(role) && !adminUsernames.contains(uname) && !uname.isBlank()) {
                        loggedInNonAdminUsersByDay.get(day).add(uname);
                    }
                }
            }
        }

        if (columnExistsInCurrentDb("system_logs", "action") && columnExistsInCurrentDb("system_logs", "created_at")) {
            List<Object[]> logRows = safeNativeQueryList(
                    "SELECT DATE(created_at), action " +
                            "FROM system_logs " +
                            "WHERE created_at IS NOT NULL " +
                            "  AND DATE(created_at) >= DATE_SUB(CURDATE(), INTERVAL 6 DAY)"
            );
            for (Object[] r : logRows) {
                LocalDate day = toLocalDateSafe(r[0]);
                if (day != null && r.length > 1 && r[1] != null && loggedInNonAdminUsersByDay.containsKey(day)) {
                    String actionLower = r[1].toString().toLowerCase();
                    boolean isLoginAction = actionLower.contains("đăng nhập") || actionLower.contains("login");
                    if (!isLoginAction) {
                        continue;
                    }
                    for (String uname : nonAdminUsernames) {
                        if (!adminUsernames.contains(uname) && matchesUsernameInAction(actionLower, uname)) {
                            loggedInNonAdminUsersByDay.get(day).add(uname);
                        }
                    }
                }
            }
        }

        for (LocalDate d : registeredAdminOrStudentByDay.keySet()) {
            long regCount = registeredAdminOrStudentByDay.get(d);
            long loginNonAdminCount = loggedInNonAdminUsersByDay.get(d).size();

            registeredUsersSeries.add(regCount);
            allUsersSeries.add(loginNonAdminCount);
        }
    }

    private boolean matchesUsernameInAction(String actionLower, String usernameLower) {
        if (actionLower == null || usernameLower == null || usernameLower.isBlank()) {
            return false;
        }
        int idx = actionLower.indexOf(usernameLower);
        while (idx >= 0) {
            boolean leftOk = (idx == 0) || !isWordChar(actionLower.charAt(idx - 1));
            int endIdx = idx + usernameLower.length();
            boolean rightOk = (endIdx >= actionLower.length()) || !isWordChar(actionLower.charAt(endIdx));
            if (leftOk && rightOk) {
                return true;
            }
            idx = actionLower.indexOf(usernameLower, idx + 1);
        }
        return false;
    }

    private boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    private boolean columnExistsInCurrentDb(String tableName, String columnName) {
        Object cnt = safeSingleResult(
                "SELECT COUNT(*) FROM information_schema.COLUMNS " +
                        "WHERE TABLE_SCHEMA = DATABASE() " +
                        "  AND TABLE_NAME = '" + tableName.replace("'", "''") + "' " +
                        "  AND COLUMN_NAME = '" + columnName.replace("'", "''") + "'"
        );
        return cnt != null && ((Number) cnt).longValue() > 0;
    }

    private List<ActivityItem> loadSystemLogsFromDb(int limit) {
        List<ActivityItem> list = new ArrayList<>();
        DateTimeFormatter outFmt = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");

        if (columnExistsInCurrentDb("system_logs", "action") && columnExistsInCurrentDb("system_logs", "created_at")) {
            List<Object[]> sysLogRows = safeNativeQueryList(
                    "SELECT created_at, action " +
                            "FROM system_logs " +
                            "ORDER BY created_at DESC, id DESC " +
                            "LIMIT " + limit
            );
            for (Object[] r : sysLogRows) {
                list.add(new ActivityItem(
                        formatTimestamp(r[0], outFmt),
                        r[1] != null ? r[1].toString() : "Hoạt động hệ thống"
                ));
            }
        }

        return list.size() > limit ? list.subList(0, limit) : list;
    }

    private String formatTimestamp(Object raw, DateTimeFormatter fmt) {
        if (raw == null) {
            return "-";
        }
        if (raw instanceof Timestamp ts) {
            return ts.toLocalDateTime().format(fmt);
        }
        return raw.toString();
    }

    @SuppressWarnings("unchecked")
    private List<Object[]> safeNativeQueryList(String sql) {
        try {
            return entityManager.createNativeQuery(sql).getResultList();
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private Object safeSingleResult(String sql) {
        try {
            List<?> res = entityManager.createNativeQuery(sql).getResultList();
            return res.isEmpty() ? null : res.get(0);
        } catch (Exception ignored) {
            return null;
        }
    }
}