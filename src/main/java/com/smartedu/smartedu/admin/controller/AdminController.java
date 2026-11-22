package com.smartedu.smartedu.admin.controller;

import com.smartedu.smartedu.auth.entity.Role;
import com.smartedu.smartedu.auth.entity.User;
import com.smartedu.smartedu.auth.repository.RoleRepository;
import com.smartedu.smartedu.auth.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.lang.reflect.Method;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/admin")
public class AdminController {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;

    @PersistenceContext
    private EntityManager entityManager;

    private volatile boolean systemLogsTableEnsured = false;
    private volatile boolean systemSettingsTableEnsured = false;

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

    public record UserRoleOption(Long id, String username, String fullName, String email, String currentRole, int status) {
    }

    private void populateCommonAdminModel(Authentication authentication, Model model, String activeMenu) {
        model.addAttribute("currentUser", authentication != null ? authentication.getName() : "admin");
        model.addAttribute("activeMenu", activeMenu);
        int configuredToastSeconds = getConfiguredToastSeconds();
        if (!model.containsAttribute("toastAutoHideSeconds")) {
            model.addAttribute("toastAutoHideSeconds", configuredToastSeconds);
        }
    }

    @GetMapping({"", "/", "/dashboard"})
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

        long activeExams = countActiveExamsFromDb();
        List<AlertItem> systemAlerts = loadSystemAlertsFromDb();

        List<String> trafficLabels = new ArrayList<>();
        List<Long> trafficValues = new ArrayList<>();
        load7DayTrafficFromDb(trafficLabels, trafficValues);

        List<ActivityItem> recentActivities = loadSystemLogsFromDb(15);
        List<UserRoleOption> userRoleOptions = loadUserRoleOptionsFromDb();

        model.addAttribute("totalUsersDisplay", String.format("%,d", totalUsers));
        model.addAttribute("adminCount", adminCount);
        model.addAttribute("teacherCount", teacherCount);
        model.addAttribute("staffCount", staffCount);
        model.addAttribute("studentCount", studentCount);
        model.addAttribute("activeExams", activeExams);
        model.addAttribute("studentsDisplay", studentCount);
        model.addAttribute("systemAlerts", systemAlerts);
        model.addAttribute("trafficLabels", trafficLabels);
        model.addAttribute("trafficValues", trafficValues);
        model.addAttribute("recentActivities", recentActivities);
        model.addAttribute("userRoleOptions", userRoleOptions);
        return "admin/dashboard";
    }

    @GetMapping("/users")
    public String usersPage(Authentication authentication, Model model) {
        populateCommonAdminModel(authentication, model, "users");
        model.addAttribute("userRoleOptions", loadUserRoleOptionsFromDb());
        return "admin/users";
    }

    @GetMapping("/logs")
    public String logsPage(Authentication authentication, Model model) {
        populateCommonAdminModel(authentication, model, "logs");
        model.addAttribute("systemLogs", loadSystemLogsFromDb(100));
        return "admin/logs";
    }

    @GetMapping("/permissions")
    public String permissionsPage(Authentication authentication, Model model) {
        populateCommonAdminModel(authentication, model, "permissions");
        model.addAttribute("userRoleOptions", loadUserRoleOptionsFromDb());

        Map<String, String> roleDescriptions = new HashMap<>();
        if (columnExistsInCurrentDb("roles", "description")) {
            List<Object[]> descRows = safeNativeQueryList(
                    "SELECT UPPER(role_name), COALESCE(description, '') FROM roles"
            );
            for (Object[] r : descRows) {
                if (r[0] != null) {
                    roleDescriptions.put(
                            r[0].toString().trim().toUpperCase(),
                            r[1] != null ? r[1].toString() : ""
                    );
                }
            }
        }
        model.addAttribute("roleDescriptions", roleDescriptions);
        return "admin/permissions";
    }

    @GetMapping("/settings")
    public String settingsPage(Authentication authentication, Model model) {
        populateCommonAdminModel(authentication, model, "settings");
        Map<String, String> settingsMap = loadSystemSettingsMap();

        int configuredToast = getConfiguredToastSeconds();
        int logsCount = loadSystemLogsFromDb(100).size();

        model.addAttribute("systemName", settingsMap.getOrDefault("system_name", "SmartEdu"));
        model.addAttribute("toastAutoHideSeconds", configuredToast);
        model.addAttribute("toastSecondsSetting", configuredToast);
        model.addAttribute("maintenanceMode", settingsMap.getOrDefault("maintenance_mode", "OFF"));
        model.addAttribute("timezone", "Asia/Ho_Chi_Minh (UTC+7)");
        model.addAttribute("totalUsers", userRepository.count());
        model.addAttribute("totalLogs", logsCount);
        model.addAttribute("systemLogsCount", logsCount);
        return "admin/settings";
    }

    @PostMapping("/settings/save")
    @Transactional
    public String saveSettingsByAdmin(@RequestParam(required = false, defaultValue = "SmartEdu") String systemName,
                                      @RequestParam(name = "toastAutoHideSeconds", required = false) Integer toastAutoHideSeconds,
                                      @RequestParam(name = "toastSeconds", required = false) Integer toastSecondsFallback,
                                      @RequestParam(required = false, defaultValue = "OFF") String maintenanceMode,
                                      RedirectAttributes redirectAttributes) {
        ensureSystemSettingsTable();
        String cleanName = systemName.trim().isEmpty() ? "SmartEdu" : systemName.trim();
        Integer rawToast = toastAutoHideSeconds != null ? toastAutoHideSeconds : toastSecondsFallback;
        int safeToast = Math.max(2, Math.min(15, rawToast != null ? rawToast : 4));
        String safeMaintenance = "ON".equalsIgnoreCase(maintenanceMode.trim()) ? "ON" : "OFF";

        upsertSystemSetting("system_name", cleanName);
        upsertSystemSetting("toast_auto_hide_seconds", String.valueOf(safeToast));
        upsertSystemSetting("maintenance_mode", safeMaintenance);

        recordSystemLog("Cập nhật cấu hình hệ thống (tên: " + cleanName + ", thông báo: " + safeToast + "s, bảo trì: " + safeMaintenance + ")");

        redirectAttributes.addFlashAttribute(
                "successMessage",
                "Đã lưu cấu hình hệ thống thành công (tự ẩn thông báo: " + safeToast + "s, bảo trì: " + safeMaintenance + ")."
        );
        redirectAttributes.addFlashAttribute("toastAutoHideSeconds", safeToast);
        return "redirect:/admin/settings";
    }

    @GetMapping("/statistics")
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

        model.addAttribute("totalUsers", totalUsers);
        model.addAttribute("adminCount", roleCounts.getOrDefault("ADMIN", 0L));
        model.addAttribute("staffCount", roleCounts.getOrDefault("ACADEMIC_STAFF", 0L));
        model.addAttribute("teacherCount", roleCounts.getOrDefault("TEACHER", 0L));
        model.addAttribute("studentCount", roleCounts.getOrDefault("STUDENT", 0L));
        model.addAttribute("activeExams", countActiveExamsFromDb());
        model.addAttribute("trafficLabels", trafficLabels);
        model.addAttribute("trafficValues", trafficValues);
        return "admin/statistics";
    }

    @GetMapping("/academic")
    public String academicPage(Authentication authentication, Model model) {
        populateCommonAdminModel(authentication, model, "academic");

        long staffCount = 0L;
        long teacherCount = 0L;
        long studentCount = 0L;

        List<Object[]> roleRows = safeNativeQueryList(
                "SELECT UPPER(r.role_name), COUNT(DISTINCT ur.users_id_user) " +
                        "FROM roles r " +
                        "LEFT JOIN user_roles ur ON ur.roles_id_roles = r.id_roles " +
                        "GROUP BY UPPER(r.role_name)"
        );
        for (Object[] row : roleRows) {
            if (row[0] != null && row[1] != null) {
                String key = row[0].toString().trim().toUpperCase();
                long val = ((Number) row[1]).longValue();
                if ("ACADEMIC_STAFF".equals(key)) staffCount = val;
                else if ("TEACHER".equals(key)) teacherCount = val;
                else if ("STUDENT".equals(key)) studentCount = val;
            }
        }

        Object allExamsObj = safeSingleResult("SELECT COUNT(*) FROM exams");
        long totalExams = allExamsObj != null ? ((Number) allExamsObj).longValue() : 0L;

        Object allCoursesObj = safeSingleResult("SELECT COUNT(*) FROM courses");
        long totalCourses = allCoursesObj != null ? ((Number) allCoursesObj).longValue() : 0L;

        List<Object[]> courseRows = safeNativeQueryList("SELECT * FROM courses LIMIT 50");
        List<Object[]> examRows = safeNativeQueryList("SELECT * FROM exams LIMIT 50");

        model.addAttribute("staffCount", staffCount);
        model.addAttribute("teacherCount", teacherCount);
        model.addAttribute("studentCount", studentCount);
        model.addAttribute("courseCount", totalCourses);
        model.addAttribute("examCount", totalExams);
        model.addAttribute("activeExams", countActiveExamsFromDb());
        model.addAttribute("courseRows", courseRows);
        model.addAttribute("examRows", examRows);
        return "admin/academic";
    }

    @PostMapping("/users/create")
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
            redirectAttributes.addFlashAttribute("toastAutoHideSeconds", getConfiguredToastSeconds());
            return safeRedirect;
        }

        Object existsUsername = safeSingleResult(
                "SELECT COUNT(*) FROM users WHERE username = '" + cleanUsername.replace("'", "''") + "'"
        );
        if (existsUsername != null && ((Number) existsUsername).longValue() > 0) {
            redirectAttributes.addFlashAttribute("errorMessage", "Tên đăng nhập '" + cleanUsername + "' đã tồn tại.");
            redirectAttributes.addFlashAttribute("toastAutoHideSeconds", getConfiguredToastSeconds());
            return safeRedirect;
        }

        Object existsEmail = safeSingleResult(
                "SELECT COUNT(*) FROM users WHERE email = '" + cleanEmail.replace("'", "''") + "'"
        );
        if (existsEmail != null && ((Number) existsEmail).longValue() > 0) {
            redirectAttributes.addFlashAttribute("errorMessage", "Email '" + cleanEmail + "' đã được sử dụng.");
            redirectAttributes.addFlashAttribute("toastAutoHideSeconds", getConfiguredToastSeconds());
            return safeRedirect;
        }

        Role role = roleRepository.findByRoleName(normalizedRole)
                .orElseGet(() -> roleRepository.findByRoleName("STUDENT").orElse(null));
        if (role == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy vai trò " + normalizedRole + " trong cơ sở dữ liệu.");
            redirectAttributes.addFlashAttribute("toastAutoHideSeconds", getConfiguredToastSeconds());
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
        redirectAttributes.addFlashAttribute("toastAutoHideSeconds", getConfiguredToastSeconds());
        return safeRedirect;
    }

    @PostMapping("/users/manage")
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
            redirectAttributes.addFlashAttribute("toastAutoHideSeconds", getConfiguredToastSeconds());
            return safeRedirect;
        }

        Role role = roleRepository.findByRoleName(normalizedRole).orElse(null);
        if (role == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Vai trò " + normalizedRole + " không tồn tại.");
            redirectAttributes.addFlashAttribute("toastAutoHideSeconds", getConfiguredToastSeconds());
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
        redirectAttributes.addFlashAttribute("toastAutoHideSeconds", getConfiguredToastSeconds());
        return safeRedirect;
    }

    @PostMapping("/permissions/update")
    @Transactional
    public String updatePermissionsByAdmin(@RequestParam Long userId,
                                           @RequestParam String roleName,
                                           @RequestParam(required = false, defaultValue = "") String roleDescription,
                                           @RequestParam(required = false, defaultValue = "/admin/permissions") String redirectTo,
                                           RedirectAttributes redirectAttributes) {
        String safeRedirect = normalizeAdminRedirect(redirectTo);
        String normalizedRole = roleName != null ? roleName.trim().toUpperCase() : "";
        if (userId == null || normalizedRole.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Vui lòng chọn tài khoản và vai trò cần phân quyền.");
            redirectAttributes.addFlashAttribute("toastAutoHideSeconds", getConfiguredToastSeconds());
            return safeRedirect;
        }

        Object userExists = safeSingleResult(
                "SELECT username FROM users WHERE id_user = " + userId + " LIMIT 1"
        );
        if (userExists == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy tài khoản người dùng với ID " + userId + ".");
            redirectAttributes.addFlashAttribute("toastAutoHideSeconds", getConfiguredToastSeconds());
            return safeRedirect;
        }

        Role role = roleRepository.findByRoleName(normalizedRole).orElse(null);
        if (role == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Vai trò " + normalizedRole + " không tồn tại trong hệ thống.");
            redirectAttributes.addFlashAttribute("toastAutoHideSeconds", getConfiguredToastSeconds());
            return safeRedirect;
        }

        entityManager.createNativeQuery("DELETE FROM user_roles WHERE users_id_user = :userId")
                .setParameter("userId", userId)
                .executeUpdate();

        entityManager.createNativeQuery(
                        "INSERT IGNORE INTO user_roles (users_id_user, roles_id_roles) VALUES (:userId, :roleId)"
                )
                .setParameter("userId", userId)
                .setParameter("roleId", role.getIdRoles())
                .executeUpdate();

        if (!roleDescription.isBlank() && columnExistsInCurrentDb("roles", "description")) {
            entityManager.createNativeQuery("UPDATE roles SET description = :desc WHERE id_roles = :roleId")
                    .setParameter("desc", roleDescription.trim())
                    .setParameter("roleId", role.getIdRoles())
                    .executeUpdate();
        }

        recordSystemLog("Phân quyền tài khoản " + userExists + " thành vai trò " + normalizedRole);

        redirectAttributes.addFlashAttribute("successMessage",
                "Đã cập nhật phân quyền cho tài khoản '" + userExists + "' thành " + normalizedRole + ".");
        redirectAttributes.addFlashAttribute("toastAutoHideSeconds", getConfiguredToastSeconds());
        return safeRedirect;
    }

    private void ensureSystemSettingsTable() {
        if (systemSettingsTableEnsured) {
            return;
        }
        try {
            entityManager.createNativeQuery(
                    "CREATE TABLE IF NOT EXISTS system_settings (" +
                            "setting_key VARCHAR(100) PRIMARY KEY, " +
                            "setting_value VARCHAR(500) NOT NULL" +
                            ")"
            ).executeUpdate();
            systemSettingsTableEnsured = true;
        } catch (Exception ignored) {
        }
    }

    private void upsertSystemSetting(String key, String value) {
        try {
            ensureSystemSettingsTable();
            entityManager.createNativeQuery(
                            "INSERT INTO system_settings (setting_key, setting_value) VALUES (:k, :v) " +
                                    "ON DUPLICATE KEY UPDATE setting_value = VALUES(setting_value)"
                    )
                    .setParameter("k", key)
                    .setParameter("v", value)
                    .executeUpdate();
        } catch (Exception ignored) {
        }
    }

    private Map<String, String> loadSystemSettingsMap() {
        Map<String, String> map = new HashMap<>();
        if (!columnExistsInCurrentDb("system_settings", "setting_key") || !columnExistsInCurrentDb("system_settings", "setting_value")) {
            return map;
        }
        List<Object[]> rows = safeNativeQueryList("SELECT setting_key, setting_value FROM system_settings");
        for (Object[] r : rows) {
            if (r[0] != null) {
                map.put(r[0].toString(), r[1] != null ? r[1].toString() : "");
            }
        }
        return map;
    }

    private int getConfiguredToastSeconds() {
        Map<String, String> map = loadSystemSettingsMap();
        String raw = map.get("toast_auto_hide_seconds");
        if (raw != null) {
            try {
                int v = Integer.parseInt(raw.trim());
                if (v >= 2 && v <= 15) {
                    return v;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return 4;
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

    private void recordSystemLog(String action) {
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
                        "COALESCE(UPPER(r.role_name), 'CHƯA GÁN'), COALESCE(u.status, 1) " +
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
                        r[4] != null ? r[4].toString() : "CHƯA GÁN",
                        r[5] != null ? ((Number) r[5]).intValue() : 1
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

    private long countActiveExamsFromDb() {
        Object cntExams = safeSingleResult(
                "SELECT COUNT(*) FROM exams " +
                        "WHERE LOWER(COALESCE(status, '')) IN ('active', 'ongoing', 'open', 'running', '1', 'dang dien ra', 'đang diễn ra')"
        );
        if (cntExams != null) {
            return ((Number) cntExams).longValue();
        }

        Object cntAllExams = safeSingleResult("SELECT COUNT(*) FROM exams");
        if (cntAllExams != null) {
            return ((Number) cntAllExams).longValue();
        }

        Object cntCourses = safeSingleResult("SELECT COUNT(*) FROM courses");
        return cntCourses != null ? ((Number) cntCourses).longValue() : 0L;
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
                if (r[0] != null && r[1] != null) {
                    LocalDate day = LocalDate.parse(r[0].toString());
                    if (countsByDay.containsKey(day)) {
                        countsByDay.put(day, ((Number) r[1]).longValue());
                    }
                }
            }
        }

        values.addAll(countsByDay.values());
    }

    private void load7DayTrafficFromDb(List<String> labels, List<Long> values) {
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("dd/MM");
        LocalDate today = LocalDate.now();
        Map<LocalDate, Long> countsByDay = new LinkedHashMap<>();
        for (int i = 6; i >= 0; i--) {
            LocalDate d = today.minusDays(i);
            countsByDay.put(d, 0L);
            labels.add(d.format(fmt));
        }

        String[] candidateTables = {
                "student_submissions",
                "exam_submissions",
                "exam_attempts",
                "submissions",
                "exams"
        };
        String[] candidateDateCols = {
                "submitted_at",
                "created_at",
                "start_time",
                "started_at",
                "updated_at"
        };

        String targetTable = null;
        String targetCol = null;

        for (String tbl : candidateTables) {
            for (String col : candidateDateCols) {
                if (columnExistsInCurrentDb(tbl, col)) {
                    targetTable = tbl;
                    targetCol = col;
                    break;
                }
            }
            if (targetTable != null) {
                break;
            }
        }

        if (targetTable != null && targetCol != null) {
            List<Object[]> examRows = safeNativeQueryList(
                    "SELECT DATE(" + targetCol + "), COUNT(*) " +
                            "FROM " + targetTable + " " +
                            "WHERE " + targetCol + " IS NOT NULL " +
                            "  AND " + targetCol + " >= DATE_SUB(CURDATE(), INTERVAL 6 DAY) " +
                            "GROUP BY DATE(" + targetCol + ")"
            );

            for (Object[] r : examRows) {
                if (r[0] != null && r[1] != null) {
                    LocalDate day = LocalDate.parse(r[0].toString());
                    if (countsByDay.containsKey(day)) {
                        countsByDay.put(day, ((Number) r[1]).longValue());
                    }
                }
            }
        }

        values.addAll(countsByDay.values());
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

        if (columnExistsInCurrentDb("users", "created_at")) {
            List<Object[]> userRows = safeNativeQueryList(
                    "SELECT created_at, CONCAT('Tài khoản ', username, ' được tạo') " +
                            "FROM users " +
                            "WHERE created_at IS NOT NULL " +
                            "ORDER BY created_at DESC " +
                            "LIMIT " + limit
            );
            for (Object[] r : userRows) {
                list.add(new ActivityItem(
                        formatTimestamp(r[0], outFmt),
                        r[1] != null ? r[1].toString() : "Tạo tài khoản"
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