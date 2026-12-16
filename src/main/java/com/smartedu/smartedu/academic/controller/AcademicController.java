package com.smartedu.smartedu.academic.controller;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.sql.Date;
import java.sql.Timestamp;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Controller
@RequestMapping("/academic")
public class AcademicController {

    private static final int DEFAULT_TOAST_SECONDS = 4;

    @PersistenceContext
    private EntityManager entityManager;

    private final TransactionTemplate transactionTemplate;

    public AcademicController(PlatformTransactionManager transactionManager) {
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public record TeacherOption(Long id, String label) {
    }

    public record StudentOption(Long id, String label) {
    }

    public record EnrolledStudentItem(Long studentId, String fullName, String username, String email, String phone) {
    }

    public record SubjectOption(Long id, String label) {
    }

    public record SubjectDeptOption(Long id, String label, Long departmentId) {
    }

    public record DepartmentOption(Long id, String label) {
    }

    public record CourseOption(Long id, String label) {
    }

    public record ClassOption(Long id, String label) {
    }

    public record ClassFilterMeta(Long id, String label, Long courseId, List<Long> subjectIds) {
    }

    public record ExamSubjectCard(Long id, String code, String name) {
    }

    public record ExamCourseCard(Long id, String code, String name, String description, List<ExamSubjectCard> subjects) {
    }

    public record ExamScheduleItem(
            Long id,
            Long courseId,
            String courseName,
            Long subjectId,
            String subjectName,
            String examType,
            int durationMinutes,
            String examDate,
            String examDateDisplay,
            String startTime,
            String endTime
    ) {
    }

    public record AssignmentItem(
            Long teacherId,
            String teacherName,
            Long courseId,
            String courseName,
            Long classId,
            String className,
            Long subjectId,
            String subjectName,
            int classCount,
            String subjectIds
    ) {
    }

    public record NotificationItem(Long id, String title, String time, boolean unread) {
    }

    private record TeacherContact(String name, String email, String phone) {
    }

    @GetMapping({"", "/"})
    public String academicRoot() {
        return "redirect:/academic/dashboard";
    }

    @GetMapping("/dashboard")
    public String academicDashboard(@RequestParam(name = "tab", required = false, defaultValue = "overview") String tab,
                                    Authentication authentication,
                                    Model model) {
        String normalized = tab != null ? tab.trim().toLowerCase() : "overview";
        if ("subjects".equals(normalized)) {
            return "redirect:/academic/subjects";
        }
        if ("departments".equals(normalized)) {
            return "redirect:/academic/departments";
        }
        if ("courses".equals(normalized)) {
            return "redirect:/academic/courses";
        }
        if ("classes".equals(normalized)) {
            return "redirect:/academic/classes";
        }
        if ("assignments".equals(normalized)) {
            return "redirect:/academic/assignments";
        }
        if ("exams".equals(normalized)) {
            return "redirect:/academic/exams";
        }

        populateCommonModel(authentication, model, "overview");
        return "academic/dashboard";
    }

    @GetMapping("/profile")
    public String academicProfilePage(Authentication authentication, Model model) {
        populateCommonModel(authentication, model, "profile");
        return "academic/profile";
    }

    @GetMapping("/subjects")
    public String subjectsPage(Authentication authentication, Model model) {
        populateCommonModel(authentication, model, "subjects");
        return "academic/subjects";
    }

    @GetMapping("/departments")
    public String departmentsPage(Authentication authentication, Model model) {
        populateCommonModel(authentication, model, "departments");
        return "academic/departments";
    }

    @GetMapping("/courses")
    public String coursesPage(Authentication authentication, Model model) {
        populateCommonModel(authentication, model, "courses");
        return "academic/courses";
    }

    @GetMapping("/classes")
    public String classesPage(Authentication authentication, Model model) {
        populateCommonModel(authentication, model, "classes");
        return "academic/classes";
    }

    @GetMapping("/assignments")
    public String assignmentsPage(Authentication authentication, Model model) {
        populateCommonModel(authentication, model, "assignments");
        return "academic/assignments";
    }

    @GetMapping("/exams")
    public String examsPage(@RequestParam(name = "courseId", required = false) Long courseId,
                            @RequestParam(name = "subjectId", required = false) Long subjectId,
                            Authentication authentication,
                            Model model) {
        populateCommonModel(authentication, model, "exams");
        if (!model.containsAttribute("selectedCourseId") && courseId != null && courseId > 0) {
            model.addAttribute("selectedCourseId", courseId);
        }
        if (!model.containsAttribute("selectedSubjectId") && subjectId != null && subjectId > 0) {
            model.addAttribute("selectedSubjectId", subjectId);
        }
        return "academic/exams";
    }

    @PostMapping("/exams/save")
    @Transactional
    public String saveExamSchedule(@RequestParam Long courseId,
                                   @RequestParam Long subjectId,
                                   @RequestParam String examType,
                                   @RequestParam String examDate,
                                   @RequestParam String startTime,
                                   RedirectAttributes redirectAttributes) {
        redirectAttributes.addFlashAttribute("selectedCourseId", courseId);
        redirectAttributes.addFlashAttribute("selectedSubjectId", subjectId);

        String normalizedType = examType != null ? examType.trim().toUpperCase() : "MIDTERM";
        if (!"MIDTERM".equals(normalizedType) && !"FINAL".equals(normalizedType)) {
            normalizedType = "MIDTERM";
        }
        int durationMinutes = "FINAL".equals(normalizedType) ? 90 : 60;
        String typeLabel = "FINAL".equals(normalizedType) ? "Thi cuối kỳ" : "Thi giữa kỳ";

        LocalDate parsedDate = parseDateOrNull(examDate);
        if (parsedDate == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Vui lòng chọn ngày bắt đầu thi hợp lệ.");
            return "redirect:/academic/exams";
        }

        LocalTime parsedStart = parseTimeOrNull(startTime);
        if (parsedStart == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Vui lòng chọn thời gian bắt đầu thi hợp lệ.");
            return "redirect:/academic/exams";
        }

        int startMins = parsedStart.getHour() * 60 + parsedStart.getMinute();
        int endMins = startMins + durationMinutes;
        if (endMins >= 24 * 60) {
            redirectAttributes.addFlashAttribute("errorMessage", "Thời gian kết thúc vượt quá 23:59 trong ngày.");
            return "redirect:/academic/exams";
        }

        LocalTime parsedEnd = LocalTime.of(endMins / 60, endMins % 60);
        String table = ensureExamSchedulesTable();
        if (table == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không thể khởi tạo bảng lưu lịch thi.");
            return "redirect:/academic/exams";
        }

        List<ExamScheduleItem> allSchedules = loadExamScheduleItems(table);
        Long selfId = null;
        for (ExamScheduleItem item : allSchedules) {
            if (item.courseId() != null && item.courseId().equals(courseId)
                    && item.subjectId() != null && item.subjectId().equals(subjectId)
                    && normalizedType.equalsIgnoreCase(item.examType())) {
                selfId = item.id();
            }
        }

        String isoDate = parsedDate.toString();
        for (ExamScheduleItem other : allSchedules) {
            if (selfId != null && selfId.equals(other.id())) {
                continue;
            }
            if (!isoDate.equals(other.examDate())) {
                continue;
            }
            LocalTime oStart = parseTimeOrNull(other.startTime());
            LocalTime oEnd = parseTimeOrNull(other.endTime());
            if (oStart == null || oEnd == null) {
                continue;
            }
            int oStartMins = oStart.getHour() * 60 + oStart.getMinute();
            int oEndMins = oEnd.getHour() * 60 + oEnd.getMinute();
            boolean validGap = (endMins + 30 <= oStartMins) || (oEndMins + 30 <= startMins);
            if (!validGap) {
                redirectAttributes.addFlashAttribute(
                        "errorMessage",
                        "Xung đột lịch thi ngày " + parsedDate.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")) +
                                " với môn '" + other.subjectName() + "' (" + other.startTime() + " - " + other.endTime() +
                                "). Các kỳ thi cùng ngày phải khác giờ và cách nhau ít nhất 30 phút."
                );
                return "redirect:/academic/exams";
            }
        }

        DateTimeFormatter hhmm = DateTimeFormatter.ofPattern("HH:mm");
        String startStr = parsedStart.format(hhmm);
        String endStr = parsedEnd.format(hhmm);

        try {
            if (selfId != null) {
                var upd = entityManager.createNativeQuery(
                        "UPDATE " + table + " SET exam_date = ?, start_time = ?, end_time = ?, duration_minutes = ?, updated_at = ? WHERE id = ?"
                );
                upd.setParameter(1, Date.valueOf(parsedDate));
                upd.setParameter(2, startStr);
                upd.setParameter(3, endStr);
                upd.setParameter(4, durationMinutes);
                upd.setParameter(5, Timestamp.valueOf(LocalDateTime.now()));
                upd.setParameter(6, selfId);
                upd.executeUpdate();
            } else {
                var ins = entityManager.createNativeQuery(
                        "INSERT INTO " + table + " (course_id, subject_id, exam_type, duration_minutes, exam_date, start_time, end_time, created_at, updated_at) " +
                                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)"
                );
                ins.setParameter(1, courseId);
                ins.setParameter(2, subjectId);
                ins.setParameter(3, normalizedType);
                ins.setParameter(4, durationMinutes);
                ins.setParameter(5, Date.valueOf(parsedDate));
                ins.setParameter(6, startStr);
                ins.setParameter(7, endStr);
                ins.setParameter(8, Timestamp.valueOf(LocalDateTime.now()));
                ins.setParameter(9, Timestamp.valueOf(LocalDateTime.now()));
                ins.executeUpdate();
            }
            redirectAttributes.addFlashAttribute("successMessage", "Đã lưu lịch " + typeLabel + " (" + startStr + " - " + endStr + ").");
        } catch (Exception ex) {
            Throwable root = NestedExceptionUtils.getMostSpecificCause(ex);
            redirectAttributes.addFlashAttribute("errorMessage", "Lỗi lưu lịch thi: " + (root.getMessage() != null ? root.getMessage() : ex.getMessage()));
        }

        return "redirect:/academic/exams";
    }

    @PostMapping("/exams/delete")
    @Transactional
    public String deleteExamSchedule(@RequestParam(required = false) Long examId,
                                     @RequestParam(required = false) Long courseId,
                                     @RequestParam(required = false) Long subjectId,
                                     RedirectAttributes redirectAttributes) {
        if (courseId != null && courseId > 0) {
            redirectAttributes.addFlashAttribute("selectedCourseId", courseId);
        }
        if (subjectId != null && subjectId > 0) {
            redirectAttributes.addFlashAttribute("selectedSubjectId", subjectId);
        }

        String table = firstExistingTable("exam_schedules");
        if (table == null || examId == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy lịch thi cần xóa.");
            return "redirect:/academic/exams";
        }

        try {
            var q = entityManager.createNativeQuery("DELETE FROM " + table + " WHERE id = ?");
            q.setParameter(1, examId);
            int deleted = q.executeUpdate();
            if (deleted > 0) {
                redirectAttributes.addFlashAttribute("successMessage", "Đã xóa lịch thi.");
            } else {
                redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy lịch thi để xóa.");
            }
        } catch (Exception ex) {
            Throwable root = NestedExceptionUtils.getMostSpecificCause(ex);
            redirectAttributes.addFlashAttribute("errorMessage", "Lỗi xóa lịch thi: " + (root.getMessage() != null ? root.getMessage() : ex.getMessage()));
        }

        return "redirect:/academic/exams";
    }

    private LocalTime parseTimeOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() == 4 && trimmed.charAt(1) == ':') {
            trimmed = "0" + trimmed;
        }
        if (trimmed.length() > 5) {
            trimmed = trimmed.substring(0, 5);
        }
        try {
            return LocalTime.parse(trimmed, DateTimeFormatter.ofPattern("HH:mm"));
        } catch (Exception ignored) {
            return null;
        }
    }

    private String ensureExamSchedulesTable() {
        String existing = firstExistingTable("exam_schedules");
        if (existing != null) {
            return existing;
        }
        try {
            runInTransaction(() -> {
                entityManager.createNativeQuery(
                        "CREATE TABLE IF NOT EXISTS exam_schedules (" +
                                "id BIGINT AUTO_INCREMENT PRIMARY KEY, " +
                                "course_id BIGINT NOT NULL, " +
                                "subject_id BIGINT NOT NULL, " +
                                "exam_type VARCHAR(20) NOT NULL, " +
                                "duration_minutes INT NOT NULL, " +
                                "exam_date DATE NOT NULL, " +
                                "start_time VARCHAR(10) NOT NULL, " +
                                "end_time VARCHAR(10) NOT NULL, " +
                                "created_at TIMESTAMP NULL, " +
                                "updated_at TIMESTAMP NULL, " +
                                "UNIQUE KEY uq_course_subject_type (course_id, subject_id, exam_type)" +
                                ")"
                ).executeUpdate();
                return 1;
            });
        } catch (Exception ignored) {
        }
        return firstExistingTable("exam_schedules");
    }

    private List<ExamCourseCard> loadExamCourseCards() {
        List<ExamCourseCard> cards = new ArrayList<>();
        if (!tableExists("courses")) {
            return cards;
        }

        String cIdCol = firstExistingColumn("courses", "id_course", "course_id", "id");
        String cCodeCol = firstExistingColumn("courses", "course_code", "code");
        String cNameCol = firstExistingColumn("courses", "course_name", "name", "title");
        String cDescCol = firstExistingColumn("courses", "description", "note", "content");
        String cSubCol = firstExistingColumn("courses", "subject_id", "subjects_id_subject", "id_subject");
        if (cIdCol == null || cNameCol == null) {
            return cards;
        }

        Map<Long, ExamSubjectCard> subjectMap = new LinkedHashMap<>();
        if (tableExists("subjects")) {
            String sIdCol = firstExistingColumn("subjects", "id_subject", "subject_id", "id");
            String sCodeCol = firstExistingColumn("subjects", "subject_code", "code");
            String sNameCol = firstExistingColumn("subjects", "subject_name", "name", "title");
            if (sIdCol != null && sNameCol != null) {
                String sSql = "SELECT " + sIdCol + ", " +
                        (sCodeCol != null ? "COALESCE(" + sCodeCol + ", '')" : "''") + ", " +
                        sNameCol + " FROM subjects ORDER BY " + sIdCol + " ASC";
                for (Object[] sr : safeNativeQueryList(sSql)) {
                    if (sr[0] instanceof Number sNum && sr[2] != null) {
                        long sid = sNum.longValue();
                        String scode = sr.length > 1 && sr[1] != null && !sr[1].toString().isBlank()
                                ? sr[1].toString().trim()
                                : ("MH-" + sid);
                        String sname = sr[2].toString().trim();
                        subjectMap.put(sid, new ExamSubjectCard(sid, scode, sname));
                    }
                }
            }
        }

        String sql = "SELECT " + cIdCol + ", " +
                (cCodeCol != null ? "COALESCE(" + cCodeCol + ", '')" : "''") + ", " +
                cNameCol + ", " +
                (cDescCol != null ? "COALESCE(" + cDescCol + ", '')" : "''") + ", " +
                (cSubCol != null ? cSubCol : "NULL") +
                " FROM courses ORDER BY " + cIdCol + " ASC";

        for (Object[] r : safeNativeQueryList(sql)) {
            if (r[0] instanceof Number cNum && r[2] != null) {
                long cid = cNum.longValue();
                String code = r.length > 1 && r[1] != null && !r[1].toString().isBlank()
                        ? r[1].toString().trim()
                        : ("KH-" + cid);
                String name = r[2].toString().trim();
                String desc = r.length > 3 && r[3] != null ? r[3].toString().trim() : "";
                Long singleSubId = (r.length > 4 && r[4] instanceof Number sNum) ? sNum.longValue() : null;

                List<Long> subIds = loadSubjectIdsOfCourse(cid, singleSubId);
                List<ExamSubjectCard> registeredSubjects = new ArrayList<>();
                for (Long sid : subIds) {
                    ExamSubjectCard card = subjectMap.get(sid);
                    if (card != null) {
                        registeredSubjects.add(card);
                    }
                }
                cards.add(new ExamCourseCard(cid, code, name, desc, registeredSubjects));
            }
        }
        return cards;
    }

    private List<ExamScheduleItem> loadExamScheduleItems(String table) {
        List<ExamScheduleItem> items = new ArrayList<>();
        if (table == null || !tableExists(table)) {
            return items;
        }

        Map<Long, String> courseNames = new LinkedHashMap<>();
        if (tableExists("courses")) {
            String cIdCol = firstExistingColumn("courses", "id_course", "course_id", "id");
            String cNameCol = firstExistingColumn("courses", "course_name", "name", "title");
            if (cIdCol != null && cNameCol != null) {
                for (Object[] r : safeNativeQueryList("SELECT " + cIdCol + ", " + cNameCol + " FROM courses")) {
                    if (r[0] instanceof Number n && r[1] != null) {
                        courseNames.put(n.longValue(), r[1].toString().trim());
                    }
                }
            }
        }

        Map<Long, String> subjectNames = new LinkedHashMap<>();
        if (tableExists("subjects")) {
            String sIdCol = firstExistingColumn("subjects", "id_subject", "subject_id", "id");
            String sNameCol = firstExistingColumn("subjects", "subject_name", "name", "title");
            if (sIdCol != null && sNameCol != null) {
                for (Object[] r : safeNativeQueryList("SELECT " + sIdCol + ", " + sNameCol + " FROM subjects")) {
                    if (r[0] instanceof Number n && r[1] != null) {
                        subjectNames.put(n.longValue(), r[1].toString().trim());
                    }
                }
            }
        }

        DateTimeFormatter dmy = DateTimeFormatter.ofPattern("dd/MM/yyyy");
        String sql = "SELECT id, course_id, subject_id, exam_type, duration_minutes, exam_date, start_time, end_time " +
                "FROM " + table + " ORDER BY exam_date ASC, start_time ASC, id ASC";

        for (Object[] r : safeNativeQueryList(sql)) {
            if (r[0] instanceof Number idNum && r[1] instanceof Number cNum && r[2] instanceof Number sNum) {
                long id = idNum.longValue();
                long cid = cNum.longValue();
                long sid = sNum.longValue();
                String eType = r[3] != null ? r[3].toString().trim().toUpperCase() : "MIDTERM";
                int dur = r[4] instanceof Number dNum ? dNum.intValue() : ("FINAL".equals(eType) ? 90 : 60);
                LocalDate ld = toLocalDateSafe(r[5]);
                String isoDate = ld != null ? ld.toString() : (r[5] != null ? r[5].toString() : "");
                String dispDate = ld != null ? ld.format(dmy) : isoDate;
                String st = r[6] != null ? r[6].toString().trim() : "";
                String et = r[7] != null ? r[7].toString().trim() : "";

                items.add(new ExamScheduleItem(
                        id,
                        cid,
                        courseNames.getOrDefault(cid, "Khóa học #" + cid),
                        sid,
                        subjectNames.getOrDefault(sid, "Môn học #" + sid),
                        eType,
                        dur,
                        isoDate,
                        dispDate,
                        st,
                        et
                ));
            }
        }
        return items;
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
        return "ACADEMIC_STAFF";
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

    private void populateCurrentUserProfileModel(Authentication authentication, Model model) {
        String username = (authentication != null && authentication.getName() != null && !authentication.getName().isBlank())
                ? authentication.getName().trim()
                : "academic";
        String roleCode = resolvePrimaryRole(authentication);
        String roleLabel = resolveRoleLabel(roleCode);

        Long userId = null;
        String fullName = username;
        String email = "";
        String phone = "";
        String gender = "Nam";
        String avatar = "";

        if (tableExists("users") && columnExistsInCurrentDb("users", "username")) {
            String idCol = firstExistingColumn("users", "id_user", "id");
            String nameCol = firstExistingColumn("users", "full_name");
            String emailCol = firstExistingColumn("users", "email");
            String phoneCol = firstExistingColumn("users", "phone", "phone_number", "sdt");
            String genderCol = firstExistingColumn("users", "gender");
            String avatarCol = firstExistingColumn("users", "avatar");

            String selectSql = "SELECT " +
                    (idCol != null ? idCol : "NULL") + ", " +
                    (nameCol != null ? "COALESCE(" + nameCol + ", username)" : "username") + ", " +
                    (emailCol != null ? "COALESCE(" + emailCol + ", '')" : "''") + ", " +
                    (phoneCol != null ? "COALESCE(" + phoneCol + ", '')" : "''") + ", " +
                    (genderCol != null ? "COALESCE(" + genderCol + ", 'Nam')" : "'Nam'") + ", " +
                    (avatarCol != null ? "COALESCE(" + avatarCol + ", '')" : "''") +
                    " FROM users WHERE username = :username LIMIT 1";

            List<Object[]> rows = safeNativeQueryList(selectSql, Map.of("username", username));
            if (!rows.isEmpty()) {
                Object[] r = rows.get(0);
                if (r[0] != null) userId = ((Number) r[0]).longValue();
                if (r.length > 1 && r[1] != null && !r[1].toString().isBlank()) fullName = r[1].toString();
                if (r.length > 2 && r[2] != null) email = r[2].toString();
                if (r.length > 3 && r[3] != null) phone = r[3].toString();
                if (r.length > 4 && r[4] != null && !r[4].toString().isBlank()) gender = r[4].toString();
                if (r.length > 5 && r[5] != null) avatar = r[5].toString();
            }
        }

        String avatarInitial = !fullName.isBlank()
                ? fullName.trim().substring(0, 1).toUpperCase()
                : username.substring(0, 1).toUpperCase();

        model.addAttribute("currentUserId", userId);
        model.addAttribute("currentUser", username);
        model.addAttribute("currentUserFullName", fullName);
        model.addAttribute("currentUserRole", roleCode);
        model.addAttribute("currentUserRoleLabel", roleLabel);
        model.addAttribute("currentUserEmail", email);
        model.addAttribute("currentUserPhone", phone);
        model.addAttribute("currentUserGender", gender);
        model.addAttribute("currentUserAvatar", avatar);
        model.addAttribute("currentUserAvatarInitial", avatarInitial);
    }

    private void populateNotificationsModel(Model model) {
        List<NotificationItem> notifications = new ArrayList<>();
        long unreadCount = 0L;

        Object currentUserIdObj = model.getAttribute("currentUserId");
        Long currentUserId = currentUserIdObj instanceof Number nUid ? nUid.longValue() : null;
        String notifTable = firstExistingTable("notifications", "notification");
        String userCol = notifTable != null ? firstExistingColumn(notifTable, "user_id", "users_id_user", "id_user") : null;
        if (notifTable != null) {
            String idCol = firstExistingColumn(notifTable, "id_notification", "notification_id", "id");
            String titleCol = firstExistingColumn(notifTable, "title", "message", "content", "description");
            String timeCol = firstExistingColumn(notifTable, "created_at", "updated_at", "time");
            String readCol = firstExistingColumn(notifTable, "is_read", "read_status", "seen");

            if (titleCol != null) {
                DateTimeFormatter fmt = DateTimeFormatter.ofPattern("dd/MM HH:mm");
                String orderBy = idCol != null ? " ORDER BY " + idCol + " DESC" : "";
                String sql = "SELECT " +
                        (idCol != null ? idCol : "0") + ", " +
                        titleCol + ", " +
                        (timeCol != null ? timeCol : "NULL") + ", " +
                        (readCol != null ? readCol : "0") +
                        " FROM " + notifTable +
                        (userCol != null ? " WHERE " + userCol + " = :uId" : "") +
                        orderBy + " LIMIT 10";

                List<Object[]> rows = userCol != null
                        ? (currentUserId != null ? safeNativeQueryList(sql, Map.of("uId", currentUserId)) : new ArrayList<>())
                        : safeNativeQueryList(sql);
                long idx = 1L;
                for (Object[] r : rows) {
                    long idVal = r[0] instanceof Number num ? num.longValue() : idx++;
                    String title = r.length > 1 && r[1] != null ? r[1].toString() : "Thông báo hệ thống";
                    String timeStr = formatShortTime(r.length > 2 ? r[2] : null, fmt);
                    boolean isRead = false;
                    if (r.length > 3 && r[3] != null) {
                        String rawRead = r[3].toString().trim().toLowerCase();
                        isRead = "1".equals(rawRead) || "true".equals(rawRead) || "read".equals(rawRead);
                    }
                    if (!isRead) {
                        unreadCount++;
                    }
                    notifications.add(new NotificationItem(idVal, title, timeStr, !isRead));
                }
            }
        }

        if (notifications.isEmpty()) {
            notifications.add(new NotificationItem(0L, "Chưa có thông báo mới cho bộ phận đào tạo.", "Hôm nay", false));
        }

        model.addAttribute("headerNotifications", notifications);
        model.addAttribute("unreadNotificationsCount", unreadCount);

    }

    private String formatShortTime(Object raw, DateTimeFormatter fmt) {
        if (raw == null) {
            return "Vừa xong";
        }
        if (raw instanceof Timestamp ts) {
            return ts.toLocalDateTime().format(fmt);
        }
        if (raw instanceof LocalDateTime ldt) {
            return ldt.format(fmt);
        }
        return raw.toString();
    }

    private String firstExistingTable(String... candidates) {
        for (String tbl : candidates) {
            if (tableExists(tbl)) {
                return tbl;
            }
        }
        return null;
    }

    private boolean columnExistsInCurrentDb(String tableName, String columnName) {
        Object cnt = safeSingleResult(
                "SELECT COUNT(*) FROM information_schema.COLUMNS " +
                        "WHERE TABLE_SCHEMA = DATABASE() " +
                        "  AND TABLE_NAME = :tableName " +
                        "  AND COLUMN_NAME = :columnName",
                Map.of("tableName", tableName, "columnName", columnName)
        );
        return cnt != null && ((Number) cnt).longValue() > 0;
    }

    private void populateCommonModel(Authentication authentication, Model model, String activeMenu) {
        populateCurrentUserProfileModel(authentication, model);
        populateNotificationsModel(model);
        model.addAttribute("activeMenu", activeMenu);
        if (!model.containsAttribute("toastAutoHideSeconds")) {
            model.addAttribute("toastAutoHideSeconds", DEFAULT_TOAST_SECONDS);
        }

        long staffCount = countByRole("ACADEMIC_STAFF");
        long teacherCount = countByRole("TEACHER");
        long studentCount = countByRole("STUDENT");

        long courseCount = countTableSafe("courses");
        long classCount = countTableSafe("classes");
        long subjectCount = countTableSafe("subjects");
        long departmentCount = countTableSafe("departments");
        long examCount = countTableSafe("exams");
        long activeExams = countActiveExamsSafe();

        List<Object[]> courseRows = loadCourseRows(200);
        List<Object[]> classRows = tableExists("classes") ? safeNativeQueryList("SELECT * FROM classes LIMIT 100") : List.of();
        List<Object[]> classDetailRows = loadClassDetailRows(200);
        List<Object[]> subjectRows = tableExists("subjects") ? safeNativeQueryList("SELECT * FROM subjects LIMIT 500") : List.of();
        List<Object[]> departmentRows = loadDepartmentRows(100);
        List<Object[]> examRows = tableExists("exams") ? safeNativeQueryList("SELECT * FROM exams LIMIT 100") : List.of();
        List<AssignmentItem> assignmentItems = loadAssignmentItems(500);
        List<Object[]> assignmentRows = assignmentItems.stream()
                .map(a -> new Object[]{
                        a.teacherName(),
                        a.subjectName(),
                        (a.className() != null && !a.className().isBlank()) ? a.className() : "-",
                        a.classId()
                })
                .toList();

        Map<Long, List<Long>> assignedClassIdsByTeacher = buildAssignedClassIdsByTeacher(assignmentItems);
        Map<Long, List<Long>> assignedSubjectIdsByClass = buildAssignedSubjectIdsByClass();

        String examTable = firstExistingTable("exam_schedules");
        List<ExamCourseCard> examCourseCards = loadExamCourseCards();
        List<ExamScheduleItem> examScheduleItems = loadExamScheduleItems(examTable);

        model.addAttribute("staffCount", staffCount);
        model.addAttribute("teacherCount", teacherCount);
        model.addAttribute("studentCount", studentCount);
        model.addAttribute("courseCount", courseCount);
        model.addAttribute("classCount", classCount);
        model.addAttribute("subjectCount", subjectCount);
        model.addAttribute("departmentCount", departmentCount);
        model.addAttribute("examCount", examCount);
        model.addAttribute("activeExams", activeExams);

        model.addAttribute("courseRows", courseRows);
        model.addAttribute("classRows", classRows);
        model.addAttribute("classDetailRows", classDetailRows);
        model.addAttribute("subjectRows", subjectRows);
        model.addAttribute("departmentRows", departmentRows);
        model.addAttribute("examRows", examRows);
        model.addAttribute("assignmentItems", assignmentItems);
        model.addAttribute("assignmentRows", assignmentRows);
        model.addAttribute("assignedClassIdsByTeacher", assignedClassIdsByTeacher);
        model.addAttribute("assignedSubjectIdsByClass", assignedSubjectIdsByClass);

        model.addAttribute("examCourseCards", examCourseCards);
        model.addAttribute("examScheduleItems", examScheduleItems);

        model.addAttribute("teacherOptions", loadTeachers());
        model.addAttribute("availableStudentOptions", loadAvailableStudents());
        model.addAttribute("classStudentsMap", loadClassStudentsMap());
        model.addAttribute("subjectOptions", loadSubjects());
        model.addAttribute("subjectOptionsWithDept", loadSubjectsWithDepartment());
        model.addAttribute("departmentOptions", loadDepartments());
        model.addAttribute("courseOptions", loadCourses());
        model.addAttribute("classOptions", loadClasses());
        model.addAttribute("classFilterMetaList", loadClassFilterMetaList());
    }

    private Map<Long, List<Long>> buildAssignedSubjectIdsByClass() {
        Map<Long, Set<Long>> temp = new LinkedHashMap<>();
        if (tableExists("class_subject_teachers")) {
            String cstClsCol = firstExistingColumn("class_subject_teachers", "class_id", "classes_id_class", "id_class");
            String cstSubCol = firstExistingColumn("class_subject_teachers", "subject_id", "subjects_id_subject", "id_subject");
            if (cstClsCol != null && cstSubCol != null) {
                for (Object[] r : safeNativeQueryList(
                        "SELECT DISTINCT " + cstClsCol + ", " + cstSubCol +
                                " FROM class_subject_teachers WHERE " + cstClsCol + " IS NOT NULL AND " + cstSubCol + " IS NOT NULL"
                )) {
                    if (r[0] instanceof Number cNum && r[1] instanceof Number sNum) {
                        temp.computeIfAbsent(cNum.longValue(), k -> new LinkedHashSet<>()).add(sNum.longValue());
                    }
                }
            }
        }
        Map<Long, List<Long>> result = new LinkedHashMap<>();
        temp.forEach((k, v) -> result.put(k, new ArrayList<>(v)));
        return result;
    }

    private Map<Long, List<Long>> buildAssignedClassIdsByTeacher(List<AssignmentItem> assignmentItems) {
        Map<Long, Set<Long>> temp = new LinkedHashMap<>();
        if (assignmentItems != null) {
            for (AssignmentItem item : assignmentItems) {
                if (item.teacherId() != null && item.teacherId() > 0 && item.classId() != null && item.classId() > 0) {
                    temp.computeIfAbsent(item.teacherId(), k -> new LinkedHashSet<>()).add(item.classId());
                }
            }
        }
        if (tableExists("class_subject_teachers")) {
            String cstClsCol = firstExistingColumn("class_subject_teachers", "class_id", "classes_id_class", "id_class");
            String cstTchCol = firstExistingColumn("class_subject_teachers", "teacher_id", "users_id_user", "id_user");
            if (cstClsCol != null && cstTchCol != null) {
                for (Object[] r : safeNativeQueryList(
                        "SELECT DISTINCT " + cstTchCol + ", " + cstClsCol +
                                " FROM class_subject_teachers WHERE " + cstTchCol + " IS NOT NULL AND " + cstClsCol + " IS NOT NULL"
                )) {
                    if (r[0] instanceof Number tNum && r[1] instanceof Number cNum) {
                        temp.computeIfAbsent(tNum.longValue(), k -> new LinkedHashSet<>()).add(cNum.longValue());
                    }
                }
            }
        }
        Map<Long, List<Long>> result = new LinkedHashMap<>();
        temp.forEach((k, v) -> result.put(k, new ArrayList<>(v)));
        return result;
    }

    private List<ClassFilterMeta> loadClassFilterMetaList() {
        List<ClassFilterMeta> result = new ArrayList<>();
        if (!tableExists("classes")) {
            return result;
        }
        String pkCol = firstExistingColumn("classes", "id_class", "class_id", "id");
        String nameCol = firstExistingColumn("classes", "class_name", "name", "title");
        if (pkCol == null || nameCol == null) {
            return result;
        }
        String courseCol = firstExistingColumn("classes", "course_id", "courses_id_course", "id_course");
        String sql = "SELECT " + pkCol + ", " + nameCol + ", " + (courseCol != null ? courseCol : "NULL") +
                " FROM classes ORDER BY " + pkCol + " ASC";
        for (Object[] r : safeNativeQueryList(sql)) {
            if (r[0] instanceof Number cNum) {
                long cid = cNum.longValue();
                String label = r.length > 1 && r[1] != null && !r[1].toString().isBlank()
                        ? r[1].toString().trim()
                        : ("Lớp học #" + cid);
                Long courseId = (r.length > 2 && r[2] instanceof Number coNum) ? coNum.longValue() : null;
                List<Long> subjectIds = loadAllSubjectIds();
                result.add(new ClassFilterMeta(cid, label, courseId, subjectIds));
            }
        }
        return result;
    }

    private String ensureClassEnrollmentsTable() {
        String tbl = firstExistingTable("class_enrollments");
        if (tbl != null) {
            return tbl;
        }
        if (!tableExists("classes") || !tableExists("users")) {
            return null;
        }
        try {
            runInTransaction(() -> {
                entityManager.createNativeQuery(
                        "CREATE TABLE IF NOT EXISTS class_enrollments (" +
                                "class_id BIGINT NOT NULL, " +
                                "student_id BIGINT NOT NULL, " +
                                "PRIMARY KEY (class_id, student_id)" +
                                ")"
                ).executeUpdate();
                return 1;
            });
        } catch (Exception ignored) {
        }
        return firstExistingTable("class_enrollments");
    }

    private List<StudentOption> loadAvailableStudents() {
        List<StudentOption> list = new ArrayList<>();
        if (!tableExists("users")) {
            return list;
        }
        String uIdCol = firstExistingColumn("users", "id_user", "id");
        String uNameCol = firstExistingColumn("users", "full_name", "username");
        String statusCol = firstExistingColumn("users", "status", "active");
        if (uIdCol == null || uNameCol == null) {
            return list;
        }

        String enrollTable = firstExistingTable("class_enrollments");
        String notInClause = "";
        if (enrollTable != null) {
            String eStudentCol = firstExistingColumn(enrollTable, "student_id", "users_id_user", "id_user");
            if (eStudentCol != null) {
                notInClause = " AND u." + uIdCol + " NOT IN (SELECT DISTINCT " + eStudentCol + " FROM " + enrollTable + " WHERE " + eStudentCol + " IS NOT NULL)";
            }
        }

        String activeClause = (statusCol != null) ? " AND COALESCE(u." + statusCol + ", 1) = 1" : "";
        String roleJoin = (tableExists("user_roles") && tableExists("roles"))
                ? " JOIN user_roles ur ON ur.users_id_user = u." + uIdCol +
                " JOIN roles r ON r.id_roles = ur.roles_id_roles AND UPPER(r.role_name) = 'STUDENT'"
                : "";

        String sql = "SELECT DISTINCT u." + uIdCol + ", " +
                "CONCAT(COALESCE(u." + uNameCol + ", u.username), ' (', u.username, ')') " +
                "FROM users u" + roleJoin +
                " WHERE 1=1" + activeClause + notInClause +
                " ORDER BY u." + uIdCol + " ASC";

        for (Object[] r : safeNativeQueryList(sql)) {
            if (r[0] instanceof Number num) {
                list.add(new StudentOption(num.longValue(), r[1] != null ? r[1].toString() : ("HV #" + num.longValue())));
            }
        }
        return list;
    }

    private Map<Long, List<EnrolledStudentItem>> loadClassStudentsMap() {
        Map<Long, List<EnrolledStudentItem>> result = new LinkedHashMap<>();
        String enrollTable = firstExistingTable("class_enrollments");
        if (enrollTable == null || !tableExists("users")) {
            return result;
        }
        String eClassCol = firstExistingColumn(enrollTable, "class_id", "classes_id_class", "id_class");
        String eStudentCol = firstExistingColumn(enrollTable, "student_id", "users_id_user", "id_user");
        String uIdCol = firstExistingColumn("users", "id_user", "id");
        String uNameCol = firstExistingColumn("users", "full_name", "username");
        String uEmailCol = firstExistingColumn("users", "email");
        String uPhoneCol = firstExistingColumn("users", "phone", "phone_number", "sdt");

        if (eClassCol == null || eStudentCol == null || uIdCol == null || uNameCol == null) {
            return result;
        }

        String sql = "SELECT ce." + eClassCol + ", " +
                "u." + uIdCol + ", " +
                "COALESCE(u." + uNameCol + ", u.username), " +
                "u.username, " +
                (uEmailCol != null ? "COALESCE(u." + uEmailCol + ", '')" : "''") + ", " +
                (uPhoneCol != null ? "COALESCE(u." + uPhoneCol + ", '')" : "''") +
                " FROM " + enrollTable + " ce " +
                "JOIN users u ON u." + uIdCol + " = ce." + eStudentCol + " " +
                "ORDER BY ce." + eClassCol + " ASC, u." + uIdCol + " ASC";

        for (Object[] r : safeNativeQueryList(sql)) {
            if (r[0] instanceof Number cNum && r[1] instanceof Number sNum) {
                long cid = cNum.longValue();
                long sid = sNum.longValue();
                String fName = r.length > 2 && r[2] != null && !r[2].toString().isBlank() ? r[2].toString().trim() : ("HV #" + sid);
                String uName = r.length > 3 && r[3] != null ? r[3].toString().trim() : "";
                String email = r.length > 4 && r[4] != null && !r[4].toString().isBlank() ? r[4].toString().trim() : "-";
                String phone = r.length > 5 && r[5] != null && !r[5].toString().isBlank() ? r[5].toString().trim() : "-";
                result.computeIfAbsent(cid, k -> new ArrayList<>())
                        .add(new EnrolledStudentItem(sid, fName, uName, email, phone));
            }
        }
        return result;
    }

    @PostMapping("/classes/students/add")
    @Transactional
    public String addStudentToClass(@RequestParam Long classId,
                                    @RequestParam(name = "studentIds", required = false) List<Long> studentIds,
                                    RedirectAttributes redirectAttributes) {
        if (classId == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Thiếu thông tin lớp học.");
            return "redirect:/academic/classes";
        }
        redirectAttributes.addFlashAttribute("selectedClassId", classId);

        List<Long> targetIds = new ArrayList<>();
        if (studentIds != null) {
            Set<Long> unique = new LinkedHashSet<>();
            for (Long sid : studentIds) {
                if (sid != null && sid > 0 && unique.add(sid)) {
                    targetIds.add(sid);
                }
            }
        }

        if (targetIds.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Vui lòng chọn ít nhất 1 học sinh cần thêm vào lớp.");
            return "redirect:/academic/classes";
        }

        String enrollTable = ensureClassEnrollmentsTable();
        if (enrollTable == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không thể khởi tạo bảng ghi danh lớp học.");
            return "redirect:/academic/classes";
        }

        String eClassCol = firstExistingColumn(enrollTable, "class_id", "classes_id_class", "id_class");
        String eStudentCol = firstExistingColumn(enrollTable, "student_id", "users_id_user", "id_user");
        if (eClassCol == null || eStudentCol == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không xác định được cấu trúc cột của bảng class_enrollments.");
            return "redirect:/academic/classes";
        }

        int addedCount = 0;
        List<String> skippedMessages = new ArrayList<>();

        for (Long sid : targetIds) {
            Object existingClassObj = safeSingleResult(
                    "SELECT " + eClassCol + " FROM " + enrollTable + " WHERE " + eStudentCol + " = :sid LIMIT 1",
                    Map.of("sid", sid)
            );
            if (existingClassObj instanceof Number existingClassNum) {
                long existingClassId = existingClassNum.longValue();
                if (existingClassId == classId) {
                    skippedMessages.add("HV #" + sid + " đã có trong lớp này");
                } else {
                    String existingClassName = findClassNameById(existingClassId);
                    skippedMessages.add("HV #" + sid + " đang thuộc lớp '" + existingClassName + "'");
                }
                continue;
            }

            List<String> cols = new ArrayList<>();
            List<String> placeholders = new ArrayList<>();
            List<Object> params = new ArrayList<>();

            cols.add(eClassCol);
            placeholders.add("?");
            params.add(classId);

            cols.add(eStudentCol);
            placeholders.add("?");
            params.add(sid);

            String enrolledAtCol = firstExistingColumn(enrollTable, "enrolled_at", "created_at");
            if (enrolledAtCol != null && isColumnNotNullWithoutDefault(enrollTable, enrolledAtCol)) {
                cols.add(enrolledAtCol);
                placeholders.add("?");
                params.add(Timestamp.valueOf(LocalDateTime.now()));
            }

            String statusCol = firstExistingColumn(enrollTable, "status", "active");
            if (statusCol != null && isColumnNotNullWithoutDefault(enrollTable, statusCol)) {
                cols.add(statusCol);
                placeholders.add("?");
                params.add(1);
            }

            String sql = "INSERT INTO " + enrollTable + " (" + String.join(", ", cols) + ") VALUES (" + String.join(", ", placeholders) + ")";
            try {
                int ins = runInTransaction(() -> {
                    var q = entityManager.createNativeQuery(sql);
                    for (int i = 0; i < params.size(); i++) {
                        q.setParameter(i + 1, params.get(i));
                    }
                    return q.executeUpdate();
                });
                if (ins > 0) {
                    addedCount++;
                }
            } catch (Exception ex) {
                Throwable root = NestedExceptionUtils.getMostSpecificCause(ex);
                skippedMessages.add("HV #" + sid + ": " + (root.getMessage() != null ? root.getMessage() : ex.getMessage()));
            }
        }

        if (addedCount > 0 && skippedMessages.isEmpty()) {
            redirectAttributes.addFlashAttribute("successMessage", "Đã thêm " + addedCount + " học sinh vào lớp học.");
        } else if (addedCount > 0) {
            redirectAttributes.addFlashAttribute(
                    "successMessage",
                    "Đã thêm " + addedCount + " học sinh. Bỏ qua: " + String.join("; ", skippedMessages) + "."
            );
        } else {
            redirectAttributes.addFlashAttribute(
                    "errorMessage",
                    skippedMessages.isEmpty() ? "Không thể thêm học sinh vào lớp học." : String.join("; ", skippedMessages)
            );
        }

        return "redirect:/academic/classes";
    }

    @GetMapping("/classes/students/export-excel")
    public void exportClassStudentsExcel(@RequestParam Long classId,
                                         jakarta.servlet.http.HttpServletResponse response) throws java.io.IOException {
        String className = (classId != null) ? findClassNameById(classId) : "LopHoc";
        List<EnrolledStudentItem> students = (classId != null)
                ? loadClassStudentsMap().getOrDefault(classId, List.of())
                : List.of();

        String safeFileSlug = Normalizer.normalize(className, Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .replaceAll("[đĐ]", "D")
                .replaceAll("[^a-zA-Z0-9_-]+", "_")
                .replaceAll("_+", "_")
                .replaceAll("^_|_$", "");
        if (safeFileSlug.isEmpty()) {
            safeFileSlug = "Lop_" + (classId != null ? classId : "DanhSach");
        }
        String fileName = "Danh_sach_hoc_sinh_" + safeFileSlug + ".xls";

        response.setContentType("application/vnd.ms-excel; charset=UTF-8");
        response.setHeader("Content-Disposition", "attachment; filename=\"" + fileName + "\"");

        StringBuilder sb = new StringBuilder();
        sb.append("<html xmlns:o=\"urn:schemas-microsoft-com:office:office\" ")
                .append("xmlns:x=\"urn:schemas-microsoft-com:office:excel\" ")
                .append("xmlns=\"http://www.w3.org/TR/REC-html40\">")
                .append("<head><meta charset=\"UTF-8\"></head><body>")
                .append("<table border=\"1\" cellspacing=\"0\" cellpadding=\"6\">")
                .append("<tr><th colspan=\"6\" style=\"font-size:15pt;font-weight:bold;text-align:center;\">")
                .append("DANH SÁCH HỌC SINH LỚP: ").append(escapeHtml(className))
                .append("</th></tr>")
                .append("<tr style=\"background-color:#e2e8f0;font-weight:bold;\">")
                .append("<th>#</th><th>ID</th><th>Họ và tên</th><th>Tài khoản</th><th>Email</th><th>Số điện thoại</th>")
                .append("</tr>");

        if (students.isEmpty()) {
            sb.append("<tr><td colspan=\"6\" style=\"text-align:center;\">Chưa có học sinh nào trong lớp học này.</td></tr>");
        } else {
            int idx = 1;
            for (EnrolledStudentItem st : students) {
                sb.append("<tr>")
                        .append("<td style=\"text-align:center;\">").append(idx++).append("</td>")
                        .append("<td style=\"text-align:center;\">").append(st.studentId() != null ? st.studentId() : "").append("</td>")
                        .append("<td>").append(escapeHtml(st.fullName())).append("</td>")
                        .append("<td>").append(escapeHtml(st.username())).append("</td>")
                        .append("<td>").append(escapeHtml(st.email())).append("</td>")
                        .append("<td>").append(escapeHtml(st.phone())).append("</td>")
                        .append("</tr>");
            }
        }

        sb.append("</table></body></html>");

        byte[] bom = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        response.getOutputStream().write(bom);
        response.getOutputStream().write(sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        response.getOutputStream().flush();
    }

    private String escapeHtml(String raw) {
        if (raw == null) return "";
        return raw.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    @PostMapping("/classes/students/remove")
    @Transactional
    public String removeStudentFromClass(@RequestParam Long classId,
                                         @RequestParam Long studentId,
                                         RedirectAttributes redirectAttributes) {
        if (classId != null) {
            redirectAttributes.addFlashAttribute("selectedClassId", classId);
        }
        if (classId == null || studentId == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Thiếu thông tin lớp hoặc học sinh cần xóa.");
            return "redirect:/academic/classes";
        }

        String enrollTable = firstExistingTable("class_enrollments");
        if (enrollTable == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy bảng class_enrollments.");
            return "redirect:/academic/classes";
        }

        String eClassCol = firstExistingColumn(enrollTable, "class_id", "classes_id_class", "id_class");
        String eStudentCol = firstExistingColumn(enrollTable, "student_id", "users_id_user", "id_user");
        if (eClassCol == null || eStudentCol == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không xác định được cột của bảng class_enrollments.");
            return "redirect:/academic/classes";
        }

        String sql = "DELETE FROM " + enrollTable + " WHERE " + eClassCol + " = ? AND " + eStudentCol + " = ?";
        try {
            int deleted = runInTransaction(() -> {
                var q = entityManager.createNativeQuery(sql);
                q.setParameter(1, classId);
                q.setParameter(2, studentId);
                return q.executeUpdate();
            });
            if (deleted > 0) {
                redirectAttributes.addFlashAttribute("successMessage", "Đã xóa học sinh khỏi lớp học.");
            } else {
                redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy học sinh trong lớp này.");
            }
        } catch (Exception ex) {
            Throwable root = NestedExceptionUtils.getMostSpecificCause(ex);
            String msg = root.getMessage() != null ? root.getMessage() : ex.getMessage();
            redirectAttributes.addFlashAttribute("errorMessage", "Lỗi xóa học sinh khỏi lớp: " + msg);
        }

        return "redirect:/academic/classes";
    }

    private String findClassNameById(Long classId) {
        if (classId == null || !tableExists("classes")) {
            return "Lớp #" + classId;
        }
        String pkCol = firstExistingColumn("classes", "id_class", "class_id", "id");
        String nameCol = firstExistingColumn("classes", "class_name", "name", "title");
        if (pkCol == null || nameCol == null) {
            return "Lớp #" + classId;
        }
        Object val = safeSingleResult(
                "SELECT " + nameCol + " FROM classes WHERE " + pkCol + " = :cid LIMIT 1",
                Map.of("cid", classId)
        );
        return (val != null && !val.toString().isBlank()) ? val.toString().trim() : ("Lớp #" + classId);
    }

    private List<Object[]> loadClassDetailRows(int limit) {
        if (!tableExists("classes")) {
            return List.of();
        }
        String pkCol = firstExistingColumn("classes", "id_class", "class_id", "id");
        String nameCol = firstExistingColumn("classes", "class_name", "name", "title");
        if (pkCol == null || nameCol == null) {
            return List.of();
        }

        String courseCol = firstExistingColumn("classes", "course_id", "courses_id_course", "id_course");
        String teacherCol = firstExistingColumn("classes", "teacher_id", "users_id_user", "id_user");
        String startCol = firstExistingColumn("classes", "start_date", "begin_date", "date_start", "from_date", "ngay_bat_dau");
        String endCol = firstExistingColumn("classes", "end_date", "finish_date", "date_end", "to_date", "ngay_ket_thuc");
        String timeCol = firstExistingColumn("classes", "schedule", "time_range", "study_time", "period");

        Map<Long, String> courseNameMap = new LinkedHashMap<>();
        if (tableExists("courses")) {
            String cIdCol = firstExistingColumn("courses", "id_course", "course_id", "id");
            String cNameCol = firstExistingColumn("courses", "course_name", "name", "title");
            if (cIdCol != null && cNameCol != null) {
                for (Object[] r : safeNativeQueryList("SELECT " + cIdCol + ", " + cNameCol + " FROM courses")) {
                    if (r[0] instanceof Number num && r[1] != null) {
                        courseNameMap.put(num.longValue(), r[1].toString());
                    }
                }
            }
        }

        Map<Long, TeacherContact> teacherContactMap = new LinkedHashMap<>();
        if (tableExists("users")) {
            String uIdCol = firstExistingColumn("users", "id_user", "id");
            String uNameCol = firstExistingColumn("users", "full_name", "username");
            String uEmailCol = firstExistingColumn("users", "email");
            String uPhoneCol = firstExistingColumn("users", "phone", "phone_number", "sdt");
            if (uIdCol != null && uNameCol != null) {
                String uSql = "SELECT " + uIdCol + ", " +
                        "COALESCE(" + uNameCol + ", username), " +
                        (uEmailCol != null ? "COALESCE(" + uEmailCol + ", '')" : "''") + ", " +
                        (uPhoneCol != null ? "COALESCE(" + uPhoneCol + ", '')" : "''") +
                        " FROM users";
                for (Object[] r : safeNativeQueryList(uSql)) {
                    if (r[0] instanceof Number num) {
                        String tName = r.length > 1 && r[1] != null ? r[1].toString().trim() : "";
                        String tEmail = r.length > 2 && r[2] != null ? r[2].toString().trim() : "";
                        String tPhone = r.length > 3 && r[3] != null ? r[3].toString().trim() : "";
                        teacherContactMap.put(num.longValue(), new TeacherContact(tName, tEmail, tPhone));
                    }
                }
            }
        }

        Map<Long, String> subjectNameMap = new LinkedHashMap<>();
        if (tableExists("subjects")) {
            String sIdCol = firstExistingColumn("subjects", "id_subject", "subject_id", "id");
            String sNameCol = firstExistingColumn("subjects", "subject_name", "name", "title");
            if (sIdCol != null && sNameCol != null) {
                for (Object[] r : safeNativeQueryList("SELECT " + sIdCol + ", " + sNameCol + " FROM subjects ORDER BY " + sIdCol + " ASC")) {
                    if (r[0] instanceof Number num && r[1] != null) {
                        subjectNameMap.put(num.longValue(), r[1].toString());
                    }
                }
            }
        }

        String sql = "SELECT " +
                pkCol + ", " +
                nameCol + ", " +
                (courseCol != null ? courseCol : "NULL") + ", " +
                (teacherCol != null ? teacherCol : "NULL") + ", " +
                (startCol != null ? startCol : "NULL") + ", " +
                (endCol != null ? endCol : "NULL") + ", " +
                (timeCol != null ? timeCol : "NULL") +
                " FROM classes ORDER BY " + pkCol + " ASC LIMIT " + limit;

        List<Object[]> rawRows = safeNativeQueryList(sql);
        List<Object[]> result = new ArrayList<>();
        DateTimeFormatter dmy = DateTimeFormatter.ofPattern("dd/MM/yyyy");

        for (Object[] r : rawRows) {
            Long classId = r[0] instanceof Number num ? num.longValue() : null;
            String className = r.length > 1 && r[1] != null ? r[1].toString() : "";
            Long courseId = (r.length > 2 && r[2] instanceof Number num) ? num.longValue() : null;
            Long teacherId = (r.length > 3 && r[3] instanceof Number num) ? num.longValue() : null;

            LocalDate startLd = toLocalDateSafe(r.length > 4 ? r[4] : null);
            LocalDate endLd = toLocalDateSafe(r.length > 5 ? r[5] : null);
            String rawTime = (r.length > 6 && r[6] != null) ? r[6].toString().trim() : "";

            String startIso = startLd != null ? startLd.toString() : "";
            String endIso = endLd != null ? endLd.toString() : "";

            String timeText;
            if (startLd != null && endLd != null) {
                timeText = startLd.format(dmy) + " - " + endLd.format(dmy);
            } else if (startLd != null) {
                timeText = "Từ " + startLd.format(dmy);
            } else if (endLd != null) {
                timeText = "Đến " + endLd.format(dmy);
            } else if (!rawTime.isEmpty()) {
                timeText = rawTime;
            } else {
                timeText = "-";
            }

            String courseName = courseId != null ? courseNameMap.getOrDefault(courseId, "Khóa học #" + courseId) : "";

            TeacherContact contact = teacherId != null ? teacherContactMap.get(teacherId) : null;
            String teacherName = teacherId != null
                    ? ((contact != null && !contact.name().isEmpty()) ? contact.name() : ("Giáo viên #" + teacherId))
                    : "";
            String teacherEmail = (contact != null && !contact.email().isEmpty()) ? contact.email() : "-";
            String teacherPhone = (contact != null && !contact.phone().isEmpty()) ? contact.phone() : "-";

            Map<Long, List<Long>> subjectTeachersMap = loadClassSubjectTeachersMap(classId);
            List<Long> subjectIds = loadSubjectIdsOfClass(classId, courseId);
            String subjectsText = subjectIds.stream()
                    .map(sid -> {
                        String subName = subjectNameMap.getOrDefault(sid, "Môn #" + sid);
                        List<Long> assignedTids = subjectTeachersMap.getOrDefault(sid, List.of());
                        if (!assignedTids.isEmpty()) {
                            String names = assignedTids.stream().map(tid -> {
                                TeacherContact subTc = teacherContactMap.get(tid);
                                return (subTc != null && !subTc.name().isEmpty()) ? subTc.name() : ("GV #" + tid);
                            }).collect(Collectors.joining(", "));
                            return subName + " (GV: " + names + ")";
                        }
                        return subName;
                    })
                    .collect(Collectors.joining("; "));

            result.add(new Object[]{
                    classId,
                    className,
                    courseId,
                    courseName,
                    teacherId,
                    teacherName,
                    startIso,
                    endIso,
                    timeText,
                    subjectsText,
                    teacherEmail,
                    teacherPhone
            });
        }
        return result;
    }

    private Map<Long, List<Long>> loadClassSubjectTeachersMap(Long classId) {
        Map<Long, List<Long>> map = new LinkedHashMap<>();
        if (classId == null || !tableExists("class_subject_teachers")) {
            return map;
        }
        String clsCol = firstExistingColumn("class_subject_teachers", "class_id", "classes_id_class", "id_class");
        String subCol = firstExistingColumn("class_subject_teachers", "subject_id", "subjects_id_subject", "id_subject");
        String tchCol = firstExistingColumn("class_subject_teachers", "teacher_id", "users_id_user", "id_user");
        if (clsCol == null || subCol == null || tchCol == null) {
            return map;
        }
        List<Object[]> rows = safeNativeQueryList(
                "SELECT " + subCol + ", " + tchCol + " FROM class_subject_teachers WHERE " + clsCol + " = :cid ORDER BY " + tchCol + " ASC",
                Map.of("cid", classId)
        );
        for (Object[] r : rows) {
            if (r[0] instanceof Number sNum && r[1] instanceof Number tNum) {
                map.computeIfAbsent(sNum.longValue(), k -> new ArrayList<>()).add(tNum.longValue());
            }
        }
        return map;
    }

    private String ensureClassSubjectTeachersTable() {
        if (!tableExists("classes") || !tableExists("subjects") || !tableExists("users")) {
            if (tableExists("class_subject_teachers")) {
                ensureCreatedAtColumnOnTable("class_subject_teachers");
                return "class_subject_teachers";
            }
            return null;
        }
        if (!tableExists("class_subject_teachers")) {
            try {
                runInTransaction(() -> {
                    entityManager.createNativeQuery(
                            "CREATE TABLE IF NOT EXISTS class_subject_teachers (" +
                                    "class_id BIGINT NOT NULL, " +
                                    "subject_id BIGINT NOT NULL, " +
                                    "teacher_id BIGINT NOT NULL, " +
                                    "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                                    "PRIMARY KEY (class_id, subject_id, teacher_id)" +
                                    ")"
                    ).executeUpdate();
                    return 1;
                });
            } catch (Exception ignored) {
            }
        } else {
            ensureCompositePrimaryKeyWithTeacher("class_subject_teachers");
            ensureCreatedAtColumnOnTable("class_subject_teachers");
        }
        return tableExists("class_subject_teachers") ? "class_subject_teachers" : null;
    }

    private void ensureCreatedAtColumnOnTable(String tableName) {
        if (!tableExists(tableName)) {
            return;
        }
        String existing = firstExistingColumn(tableName, "created_at", "assigned_at");
        if (existing != null) {
            return;
        }
        try {
            runInTransaction(() -> {
                entityManager.createNativeQuery(
                        "ALTER TABLE " + tableName + " ADD COLUMN created_at TIMESTAMP NULL DEFAULT CURRENT_TIMESTAMP"
                ).executeUpdate();
                return 1;
            });
        } catch (Exception ignored) {
        }
    }

    private void ensureCompositePrimaryKeyWithTeacher(String tableName) {
        String clsCol = firstExistingColumn(tableName, "class_id", "classes_id_class", "id_class");
        String subCol = firstExistingColumn(tableName, "subject_id", "subjects_id_subject", "id_subject");
        String tchCol = firstExistingColumn(tableName, "teacher_id", "users_id_user", "id_user");
        if (clsCol == null || subCol == null || tchCol == null) {
            return;
        }
        try {
            Object pkCountObj = safeSingleResult(
                    "SELECT COUNT(*) FROM information_schema.KEY_COLUMN_USAGE " +
                            "WHERE TABLE_SCHEMA = DATABASE() " +
                            "  AND TABLE_NAME = :tbl " +
                            "  AND CONSTRAINT_NAME = 'PRIMARY'",
                    Map.of("tbl", tableName)
            );
            long pkCount = pkCountObj instanceof Number n ? n.longValue() : 0L;
            if (pkCount == 2L) {
                runInTransaction(() -> {
                    entityManager.createNativeQuery(
                            "ALTER TABLE " + tableName + " DROP PRIMARY KEY, ADD PRIMARY KEY (" + clsCol + ", " + subCol + ", " + tchCol + ")"
                    ).executeUpdate();
                    return 1;
                });
            }
        } catch (Exception ignored) {
        }
    }

    private LocalDate toLocalDateSafe(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof LocalDate ld) {
            return ld;
        }
        if (raw instanceof Date sqlDate) {
            return sqlDate.toLocalDate();
        }
        if (raw instanceof Timestamp ts) {
            return ts.toLocalDateTime().toLocalDate();
        }
        if (raw instanceof LocalDateTime ldt) {
            return ldt.toLocalDate();
        }
        String s = raw.toString().trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return LocalDate.parse(s.length() >= 10 ? s.substring(0, 10) : s);
        } catch (Exception ignored) {
            return null;
        }
    }

    private List<Long> loadSubjectIdsOfClass(Long classId, Long courseId) {
        Set<Long> ordered = new LinkedHashSet<>();
        String classJoinTable = firstExistingTable("class_subjects", "classes_subjects");
        if (classJoinTable != null && classId != null) {
            String clsCol = firstExistingColumn(classJoinTable, "class_id", "classes_id_class", "id_class");
            String subCol = firstExistingColumn(classJoinTable, "subject_id", "subjects_id_subject", "id_subject");
            if (clsCol != null && subCol != null) {
                for (Object item : safeNativeQueryObjects(
                        "SELECT " + subCol + " FROM " + classJoinTable + " WHERE " + clsCol + " = :cid",
                        Map.of("cid", classId)
                )) {
                    Long sid = extractLongId(item);
                    if (sid != null) {
                        ordered.add(sid);
                    }
                }
            }
        }
        if (ordered.isEmpty() && courseId != null) {
            Long singleCourseSub = null;
            if (tableExists("courses")) {
                String cIdCol = firstExistingColumn("courses", "id_course", "course_id", "id");
                String cSubCol = firstExistingColumn("courses", "subject_id", "subjects_id_subject", "id_subject");
                if (cIdCol != null && cSubCol != null) {
                    Object v = safeSingleResult(
                            "SELECT " + cSubCol + " FROM courses WHERE " + cIdCol + " = :courseId",
                            Map.of("courseId", courseId)
                    );
                    if (v instanceof Number num) {
                        singleCourseSub = num.longValue();
                    }
                }
            }
            ordered.addAll(loadSubjectIdsOfCourse(courseId, singleCourseSub));
        }
        if (ordered.isEmpty()) {
            ordered.addAll(loadAllSubjectIds());
        }
        return new ArrayList<>(ordered);
    }

    private List<Long> loadAllSubjectIds() {
        List<Long> ids = new ArrayList<>();
        if (!tableExists("subjects")) {
            return ids;
        }
        String sIdCol = firstExistingColumn("subjects", "id_subject", "subject_id", "id");
        if (sIdCol == null) {
            return ids;
        }
        for (Object item : safeNativeQueryObjects("SELECT " + sIdCol + " FROM subjects ORDER BY " + sIdCol + " ASC", Map.of())) {
            Long sid = extractLongId(item);
            if (sid != null && sid > 0) {
                ids.add(sid);
            }
        }
        return ids;
    }

    private String ensureCourseDepartmentColumn() {
        String existing = firstExistingColumn("courses", "department_id", "departments_id_department", "id_department");
        if (existing != null) {
            return existing;
        }
        if (!tableExists("courses")) {
            return null;
        }
        try {
            runInTransaction(() -> {
                entityManager.createNativeQuery("ALTER TABLE courses ADD COLUMN department_id BIGINT NULL").executeUpdate();
                return 1;
            });
        } catch (Exception ignored) {
        }
        return firstExistingColumn("courses", "department_id", "departments_id_department", "id_department");
    }

    private String ensureCourseSubjectsTable() {
        String joinTable = firstExistingTable("course_subjects", "courses_subjects");
        if (joinTable != null) {
            return joinTable;
        }
        if (!tableExists("courses") || !tableExists("subjects")) {
            return null;
        }
        try {
            runInTransaction(() -> {
                entityManager.createNativeQuery(
                        "CREATE TABLE IF NOT EXISTS course_subjects (" +
                                "course_id BIGINT NOT NULL, " +
                                "subject_id BIGINT NOT NULL, " +
                                "PRIMARY KEY (course_id, subject_id)" +
                                ")"
                ).executeUpdate();
                return 1;
            });
        } catch (Exception ignored) {
        }
        return firstExistingTable("course_subjects", "courses_subjects");
    }

    private String ensureClassSubjectsTable() {
        String joinTable = firstExistingTable("class_subjects", "classes_subjects");
        if (joinTable != null) {
            return joinTable;
        }
        if (!tableExists("classes") || !tableExists("subjects")) {
            return null;
        }
        try {
            runInTransaction(() -> {
                entityManager.createNativeQuery(
                        "CREATE TABLE IF NOT EXISTS class_subjects (" +
                                "class_id BIGINT NOT NULL, " +
                                "subject_id BIGINT NOT NULL, " +
                                "PRIMARY KEY (class_id, subject_id)" +
                                ")"
                ).executeUpdate();
                return 1;
            });
        } catch (Exception ignored) {
        }
        return firstExistingTable("class_subjects", "classes_subjects");
    }

    private Long extractLongId(Object item) {
        if (item instanceof Number num) {
            return num.longValue();
        }
        if (item instanceof Object[] arr && arr.length > 0 && arr[0] instanceof Number num) {
            return num.longValue();
        }
        return null;
    }

    private List<Long> loadSubjectIdsOfCourse(Long courseId, Long fallbackSingleSubjectId) {
        Set<Long> orderedIds = new LinkedHashSet<>();
        String joinTable = firstExistingTable("course_subjects", "courses_subjects");
        if (joinTable != null && courseId != null) {
            String cCol = firstExistingColumn(joinTable, "course_id", "courses_id_course", "id_course");
            String sCol = firstExistingColumn(joinTable, "subject_id", "subjects_id_subject", "id_subject");
            if (cCol != null && sCol != null) {
                List<Object> rows = safeNativeQueryObjects(
                        "SELECT " + sCol + " FROM " + joinTable + " WHERE " + cCol + " = :courseId",
                        Map.of("courseId", courseId)
                );
                for (Object item : rows) {
                    Long sid = extractLongId(item);
                    if (sid != null) {
                        orderedIds.add(sid);
                    }
                }
            }
        }
        if (orderedIds.isEmpty() && fallbackSingleSubjectId != null) {
            orderedIds.add(fallbackSingleSubjectId);
        }
        return new ArrayList<>(orderedIds);
    }

    private void saveCourseSubjects(Long courseId, List<Long> rawSubjectIds, Long departmentId) {
        if (courseId == null) {
            return;
        }

        List<Long> validIds = new ArrayList<>();
        if (rawSubjectIds != null) {
            Set<Long> unique = new LinkedHashSet<>();
            for (Long sid : rawSubjectIds) {
                if (sid != null && sid > 0 && unique.add(sid)) {
                    if (departmentId == null || isSubjectInDepartment(sid, departmentId)) {
                        validIds.add(sid);
                    }
                }
            }
        }

        String subCol = firstExistingColumn("courses", "subject_id", "subjects_id_subject", "id_subject");
        String pkCol = firstExistingColumn("courses", "id_course", "course_id", "id");
        if (subCol != null && pkCol != null) {
            Long primarySubjectId = validIds.isEmpty() ? null : validIds.get(0);
            var q = entityManager.createNativeQuery("UPDATE courses SET " + subCol + " = ? WHERE " + pkCol + " = ?");
            q.setParameter(1, primarySubjectId);
            q.setParameter(2, courseId);
            q.executeUpdate();
        }

        String joinTable = ensureCourseSubjectsTable();
        if (joinTable != null) {
            String cCol = firstExistingColumn(joinTable, "course_id", "courses_id_course", "id_course");
            String sCol = firstExistingColumn(joinTable, "subject_id", "subjects_id_subject", "id_subject");
            if (cCol != null && sCol != null) {
                var delQ = entityManager.createNativeQuery("DELETE FROM " + joinTable + " WHERE " + cCol + " = ?");
                delQ.setParameter(1, courseId);
                delQ.executeUpdate();

                for (Long sid : validIds) {
                    var insQ = entityManager.createNativeQuery("INSERT IGNORE INTO " + joinTable + " (" + cCol + ", " + sCol + ") VALUES (?, ?)");
                    insQ.setParameter(1, courseId);
                    insQ.setParameter(2, sid);
                    insQ.executeUpdate();
                }
            }
        }

        syncSubjectsToClassesOfCourse(courseId, validIds);
    }

    private void syncSubjectsToClassesOfCourse(Long courseId, List<Long> subjectIds) {
        if (courseId == null || !tableExists("classes")) {
            return;
        }
        String classJoinTable = ensureClassSubjectsTable();
        if (classJoinTable == null) {
            return;
        }
        String classPkCol = firstExistingColumn("classes", "id_class", "class_id", "id");
        String classCourseCol = firstExistingColumn("classes", "course_id", "courses_id_course", "id_course");
        String csClassCol = firstExistingColumn(classJoinTable, "class_id", "classes_id_class", "id_class");
        String csSubCol = firstExistingColumn(classJoinTable, "subject_id", "subjects_id_subject", "id_subject");

        if (classPkCol == null || classCourseCol == null || csClassCol == null || csSubCol == null) {
            return;
        }

        List<Object> classRows = safeNativeQueryObjects(
                "SELECT " + classPkCol + " FROM classes WHERE " + classCourseCol + " = :courseId",
                Map.of("courseId", courseId)
        );

        for (Object item : classRows) {
            Long classId = extractLongId(item);
            if (classId != null) {
                syncSubjectsToSingleClass(classId, subjectIds);
            }
        }
    }

    private void syncSubjectsToSingleClass(Long classId, List<Long> subjectIds) {
        if (classId == null || !tableExists("subjects")) {
            return;
        }
        String classJoinTable = ensureClassSubjectsTable();
        if (classJoinTable == null) {
            return;
        }
        String csClassCol = firstExistingColumn(classJoinTable, "class_id", "classes_id_class", "id_class");
        String csSubCol = firstExistingColumn(classJoinTable, "subject_id", "subjects_id_subject", "id_subject");
        if (csClassCol == null || csSubCol == null) {
            return;
        }

        var delQ = entityManager.createNativeQuery("DELETE FROM " + classJoinTable + " WHERE " + csClassCol + " = ?");
        delQ.setParameter(1, classId);
        delQ.executeUpdate();

        if (subjectIds != null) {
            for (Long sid : subjectIds) {
                if (sid != null && sid > 0) {
                    var insQ = entityManager.createNativeQuery("INSERT IGNORE INTO " + classJoinTable + " (" + csClassCol + ", " + csSubCol + ") VALUES (?, ?)");
                    insQ.setParameter(1, classId);
                    insQ.setParameter(2, sid);
                    insQ.executeUpdate();
                }
            }
        }
    }

    private boolean isSubjectInDepartment(Long subjectId, Long departmentId) {
        if (subjectId == null || departmentId == null || !tableExists("subjects")) {
            return true;
        }
        String sIdCol = firstExistingColumn("subjects", "id_subject", "subject_id", "id");
        String sDeptCol = firstExistingColumn("subjects", "department_id", "departments_id_department", "id_department");
        if (sIdCol == null || sDeptCol == null) {
            return true;
        }
        Object cnt = safeSingleResult(
                "SELECT COUNT(*) FROM subjects WHERE " + sIdCol + " = :sid AND " + sDeptCol + " = :did",
                Map.of("sid", subjectId, "did", departmentId)
        );
        return cnt instanceof Number num && num.longValue() > 0L;
    }

    private List<Object[]> loadCourseRows(int limit) {
        if (!tableExists("courses")) {
            return List.of();
        }
        String idCol = firstExistingColumn("courses", "id_course", "course_id", "id");
        String codeCol = firstExistingColumn("courses", "course_code", "code");
        String nameCol = firstExistingColumn("courses", "course_name", "name", "title");
        String descCol = firstExistingColumn("courses", "description", "note", "content");
        String subCol = firstExistingColumn("courses", "subject_id", "subjects_id_subject", "id_subject");
        String courseDeptCol = firstExistingColumn("courses", "department_id", "departments_id_department", "id_department");

        if (idCol != null && nameCol != null) {
            boolean hasSubjects = tableExists("subjects");
            String sIdCol = hasSubjects ? firstExistingColumn("subjects", "id_subject", "subject_id", "id") : null;
            String sDeptCol = hasSubjects ? firstExistingColumn("subjects", "department_id", "departments_id_department", "id_department") : null;

            boolean hasDepartments = tableExists("departments");
            String dIdCol = hasDepartments ? firstExistingColumn("departments", "id_department", "department_id", "id") : null;
            String dNameCol = hasDepartments ? firstExistingColumn("departments", "department_name", "name", "title") : null;

            StringBuilder joinClause = new StringBuilder();
            if (hasSubjects && subCol != null && sIdCol != null) {
                joinClause.append(" LEFT JOIN subjects s ON s.").append(sIdCol).append(" = c.").append(subCol);
            }

            String deptIdExpr = "NULL";
            String deptNameExpr = "''";
            if (hasDepartments && dIdCol != null) {
                if (courseDeptCol != null && hasSubjects && subCol != null && sIdCol != null && sDeptCol != null) {
                    deptIdExpr = "COALESCE(c." + courseDeptCol + ", s." + sDeptCol + ")";
                    joinClause.append(" LEFT JOIN departments d ON d.").append(dIdCol).append(" = COALESCE(c.").append(courseDeptCol).append(", s.").append(sDeptCol).append(")");
                    deptNameExpr = dNameCol != null ? "COALESCE(d." + dNameCol + ", '')" : "''";
                } else if (courseDeptCol != null) {
                    deptIdExpr = "c." + courseDeptCol;
                    joinClause.append(" LEFT JOIN departments d ON d.").append(dIdCol).append(" = c.").append(courseDeptCol);
                    deptNameExpr = dNameCol != null ? "COALESCE(d." + dNameCol + ", '')" : "''";
                } else if (hasSubjects && subCol != null && sIdCol != null && sDeptCol != null) {
                    deptIdExpr = "s." + sDeptCol;
                    joinClause.append(" LEFT JOIN departments d ON d.").append(dIdCol).append(" = s.").append(sDeptCol);
                    deptNameExpr = dNameCol != null ? "COALESCE(d." + dNameCol + ", '')" : "''";
                }
            }

            String subIdExpr = (subCol != null) ? ("c." + subCol) : "NULL";

            String sql = "SELECT c." + idCol + ", " +
                    (codeCol != null ? "COALESCE(c." + codeCol + ", '')" : "''") + ", " +
                    "c." + nameCol + ", " +
                    (descCol != null ? "COALESCE(c." + descCol + ", '')" : "''") + ", " +
                    subIdExpr + ", " +
                    deptIdExpr + ", " +
                    deptNameExpr +
                    " FROM courses c" + joinClause +
                    " ORDER BY c." + idCol + " ASC LIMIT " + limit;

            List<Object[]> rawRows = safeNativeQueryList(sql);
            List<Object[]> enriched = new ArrayList<>();
            for (Object[] r : rawRows) {
                Long cId = r[0] instanceof Number num ? num.longValue() : null;
                String cCode = r.length > 1 && r[1] != null ? r[1].toString() : "";
                String cName = r.length > 2 && r[2] != null ? r[2].toString() : "";
                String cDesc = r.length > 3 && r[3] != null ? r[3].toString() : "";
                Long singleSubId = (r.length > 4 && r[4] instanceof Number num) ? num.longValue() : null;
                Object deptIdVal = r.length > 5 ? r[5] : null;
                String deptNameVal = r.length > 6 && r[6] != null ? r[6].toString() : "";

                List<Long> subIds = loadSubjectIdsOfCourse(cId, singleSubId);
                String idsCsv = subIds.stream().map(String::valueOf).collect(Collectors.joining(","));
                int subjectCountInCourse = subIds.size();

                enriched.add(new Object[]{
                        cId,
                        cCode,
                        cName,
                        cDesc,
                        idsCsv,
                        subjectCountInCourse,
                        deptIdVal,
                        deptNameVal
                });
            }
            return enriched;
        }
        return safeNativeQueryList("SELECT * FROM courses LIMIT " + limit);
    }

    private List<Object[]> loadDepartmentRows(int limit) {
        if (!tableExists("departments")) {
            return List.of();
        }
        String idCol = firstExistingColumn("departments", "id_department", "department_id", "id");
        String nameCol = firstExistingColumn("departments", "department_name", "name", "title");
        String descCol = firstExistingColumn("departments", "description", "note", "content");

        if (idCol != null && nameCol != null) {
            String sql = "SELECT " + idCol + ", " + nameCol +
                    (descCol != null ? ", COALESCE(" + descCol + ", '')" : ", ''") +
                    " FROM departments ORDER BY " + idCol + " ASC LIMIT " + limit;
            return safeNativeQueryList(sql);
        }
        return safeNativeQueryList("SELECT * FROM departments LIMIT " + limit);
    }

    @PostMapping("/subjects/create")
    public String createSubject(@RequestParam String subjectName,
                                @RequestParam(required = false, defaultValue = "") String subjectCode,
                                @RequestParam(required = false, defaultValue = "") String description,
                                @RequestParam(required = false) Long departmentId,
                                RedirectAttributes redirectAttributes) {
        String cleanName = subjectName != null ? subjectName.trim() : "";
        if (cleanName.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Vui lòng nhập tên môn học.");
            return "redirect:/academic/subjects";
        }

        String cleanCode = (subjectCode != null && !subjectCode.isBlank())
                ? subjectCode.trim()
                : ("SUB-" + System.currentTimeMillis());

        List<String> cols = new ArrayList<>();
        List<String> placeholders = new ArrayList<>();
        List<Object> params = new ArrayList<>();

        String codeCol = firstExistingColumn("subjects", "subject_code", "code");
        if (codeCol != null) {
            cols.add(codeCol);
            placeholders.add("?");
            params.add(cleanCode);
        }

        String nameCol = firstExistingColumn("subjects", "subject_name", "name", "title");
        if (nameCol != null) {
            cols.add(nameCol);
            placeholders.add("?");
            params.add(cleanName);
        }

        String descCol = firstExistingColumn("subjects", "description", "note", "content");
        if (descCol != null) {
            cols.add(descCol);
            placeholders.add("?");
            params.add(description != null ? description.trim() : "");
        }

        String creditCol = firstExistingColumn("subjects", "credits", "credit", "so_tin_chi");
        if (creditCol != null && isColumnNotNullWithoutDefault("subjects", creditCol)) {
            cols.add(creditCol);
            placeholders.add("?");
            params.add(3);
        }

        String deptCol = firstExistingColumn("subjects", "department_id", "departments_id_department", "id_department");
        if (deptCol != null) {
            Long targetDeptId = departmentId != null ? departmentId : resolveOrCreateDefaultDepartmentId();
            if (targetDeptId != null) {
                cols.add(deptCol);
                placeholders.add("?");
                params.add(targetDeptId);
            } else if (isColumnNotNullWithoutDefault("subjects", deptCol)) {
                redirectAttributes.addFlashAttribute(
                        "errorMessage",
                        "Chưa có khoa/bộ môn (departments) để gán cho môn học. Vui lòng thêm ít nhất 1 khoa trước."
                );
                return "redirect:/academic/subjects";
            }
        }

        String statusCol = firstExistingColumn("subjects", "status", "active");
        if (statusCol != null) {
            cols.add(statusCol);
            placeholders.add("?");
            params.add(1);
        }

        String createdCol = firstExistingColumn("subjects", "created_at");
        if (createdCol != null) {
            cols.add(createdCol);
            placeholders.add("?");
            params.add(Timestamp.valueOf(LocalDateTime.now()));
        }

        String updatedCol = firstExistingColumn("subjects", "updated_at");
        if (updatedCol != null) {
            cols.add(updatedCol);
            placeholders.add("?");
            params.add(Timestamp.valueOf(LocalDateTime.now()));
        }

        if (cols.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy cột phù hợp trong bảng subjects.");
            return "redirect:/academic/subjects";
        }

        String sql = "INSERT INTO subjects (" + String.join(", ", cols) + ") VALUES (" + String.join(", ", placeholders) + ")";
        try {
            int updated = runInTransaction(() -> {
                var q = entityManager.createNativeQuery(sql);
                for (int i = 0; i < params.size(); i++) {
                    q.setParameter(i + 1, params.get(i));
                }
                return q.executeUpdate();
            });

            if (updated > 0) {
                redirectAttributes.addFlashAttribute("successMessage", "Đã thêm môn học '" + cleanName + "'.");
            } else {
                redirectAttributes.addFlashAttribute("errorMessage", "Không thể thêm môn học vào bảng subjects.");
            }
        } catch (Exception ex) {
            Throwable root = NestedExceptionUtils.getMostSpecificCause(ex);
            String msg = root.getMessage() != null ? root.getMessage() : ex.getMessage();
            redirectAttributes.addFlashAttribute("errorMessage", "Lỗi lưu môn học: " + msg);
        }

        return "redirect:/academic/subjects";
    }

    @PostMapping("/subjects/update")
    public String updateSubject(@RequestParam Long subjectId,
                                @RequestParam String subjectName,
                                @RequestParam(required = false) Long departmentId,
                                RedirectAttributes redirectAttributes) {
        String cleanName = subjectName != null ? subjectName.trim() : "";
        if (subjectId == null || cleanName.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Tên môn học không được để trống.");
            return "redirect:/academic/subjects";
        }

        String pkCol = firstExistingColumn("subjects", "id_subject", "subject_id", "id");
        String nameCol = firstExistingColumn("subjects", "subject_name", "name", "title");
        String deptCol = firstExistingColumn("subjects", "department_id", "departments_id_department", "id_department");

        if (pkCol == null || nameCol == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không xác định được cấu trúc cột của bảng subjects.");
            return "redirect:/academic/subjects";
        }

        List<String> setClauses = new ArrayList<>();
        List<Object> params = new ArrayList<>();

        setClauses.add(nameCol + " = ?");
        params.add(cleanName);

        if (deptCol != null && departmentId != null) {
            setClauses.add(deptCol + " = ?");
            params.add(departmentId);
        }

        String updatedCol = firstExistingColumn("subjects", "updated_at");
        if (updatedCol != null) {
            setClauses.add(updatedCol + " = ?");
            params.add(Timestamp.valueOf(LocalDateTime.now()));
        }

        params.add(subjectId);
        String sql = "UPDATE subjects SET " + String.join(", ", setClauses) + " WHERE " + pkCol + " = ?";

        try {
            int updated = runInTransaction(() -> {
                var q = entityManager.createNativeQuery(sql);
                for (int i = 0; i < params.size(); i++) {
                    q.setParameter(i + 1, params.get(i));
                }
                return q.executeUpdate();
            });
            if (updated > 0) {
                redirectAttributes.addFlashAttribute("successMessage", "Đã cập nhật môn học '" + cleanName + "'.");
            } else {
                redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy môn học để cập nhật.");
            }
        } catch (Exception ex) {
            Throwable root = NestedExceptionUtils.getMostSpecificCause(ex);
            String msg = root.getMessage() != null ? root.getMessage() : ex.getMessage();
            redirectAttributes.addFlashAttribute("errorMessage", "Lỗi cập nhật môn học: " + msg);
        }

        return "redirect:/academic/subjects";
    }

    @PostMapping("/subjects/delete")
    public String deleteSubject(@RequestParam Long subjectId,
                                RedirectAttributes redirectAttributes) {
        if (subjectId == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Thiếu ID môn học cần xóa.");
            return "redirect:/academic/subjects";
        }

        String pkCol = firstExistingColumn("subjects", "id_subject", "subject_id", "id");
        if (pkCol == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không xác định được khóa chính của bảng subjects.");
            return "redirect:/academic/subjects";
        }

        String sql = "DELETE FROM subjects WHERE " + pkCol + " = ?";
        try {
            int deleted = runInTransaction(() -> {
                var q = entityManager.createNativeQuery(sql);
                q.setParameter(1, subjectId);
                return q.executeUpdate();
            });
            if (deleted > 0) {
                redirectAttributes.addFlashAttribute("successMessage", "Đã xóa môn học #" + subjectId + ".");
            } else {
                redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy môn học cần xóa.");
            }
        } catch (Exception ex) {
            Throwable root = NestedExceptionUtils.getMostSpecificCause(ex);
            String msg = root.getMessage() != null ? root.getMessage() : ex.getMessage();
            redirectAttributes.addFlashAttribute("errorMessage", "Không thể xóa môn học (có thể đang được dùng ở bảng khác): " + msg);
        }

        return "redirect:/academic/subjects";
    }

    @PostMapping("/departments/create")
    public String createDepartment(@RequestParam String departmentName,
                                   RedirectAttributes redirectAttributes) {
        String cleanName = departmentName != null ? departmentName.trim() : "";
        if (cleanName.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Vui lòng nhập tên Khoa / Bộ môn.");
            return "redirect:/academic/departments";
        }

        if (!tableExists("departments")) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy bảng departments trong cơ sở dữ liệu.");
            return "redirect:/academic/departments";
        }

        List<String> cols = new ArrayList<>();
        List<String> placeholders = new ArrayList<>();
        List<Object> params = new ArrayList<>();

        String idCol = firstExistingColumn("departments", "id_department", "department_id", "id");
        if (idCol != null && isColumnNotNullWithoutDefault("departments", idCol)) {
            Object nextIdObj = safeSingleResult("SELECT COALESCE(MAX(" + idCol + "), 0) + 1 FROM departments");
            long nextId = nextIdObj instanceof Number num ? num.longValue() : 1L;
            cols.add(idCol);
            placeholders.add("?");
            params.add(nextId);
        }

        String codeCol = firstExistingColumn("departments", "department_code", "code");
        if (codeCol != null) {
            String baseCode = buildDepartmentCode(cleanName);
            String uniqueCode = ensureUniqueDepartmentCode(codeCol, baseCode);
            if (!uniqueCode.isEmpty() || isColumnNotNullWithoutDefault("departments", codeCol)) {
                cols.add(codeCol);
                placeholders.add("?");
                params.add(uniqueCode.isEmpty() ? ("K-" + System.currentTimeMillis()) : uniqueCode);
            }
        }

        String nameCol = firstExistingColumn("departments", "department_name", "name", "title");
        if (nameCol != null) {
            cols.add(nameCol);
            placeholders.add("?");
            params.add(cleanName);
        }

        String descCol = firstExistingColumn("departments", "description", "note", "content");
        if (descCol != null && isColumnNotNullWithoutDefault("departments", descCol)) {
            cols.add(descCol);
            placeholders.add("?");
            params.add("");
        }

        String statusCol = firstExistingColumn("departments", "status", "active");
        if (statusCol != null && isColumnNotNullWithoutDefault("departments", statusCol)) {
            cols.add(statusCol);
            placeholders.add("?");
            params.add(1);
        }

        String createdCol = firstExistingColumn("departments", "created_at");
        if (createdCol != null && isColumnNotNullWithoutDefault("departments", createdCol)) {
            cols.add(createdCol);
            placeholders.add("?");
            params.add(Timestamp.valueOf(LocalDateTime.now()));
        }

        String updatedCol = firstExistingColumn("departments", "updated_at");
        if (updatedCol != null && isColumnNotNullWithoutDefault("departments", updatedCol)) {
            cols.add(updatedCol);
            placeholders.add("?");
            params.add(Timestamp.valueOf(LocalDateTime.now()));
        }

        if (cols.isEmpty() || nameCol == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy cột phù hợp trong bảng departments.");
            return "redirect:/academic/departments";
        }

        String sql = "INSERT INTO departments (" + String.join(", ", cols) + ") VALUES (" + String.join(", ", placeholders) + ")";
        try {
            int updated = runInTransaction(() -> {
                var q = entityManager.createNativeQuery(sql);
                for (int i = 0; i < params.size(); i++) {
                    q.setParameter(i + 1, params.get(i));
                }
                return q.executeUpdate();
            });
            if (updated > 0) {
                redirectAttributes.addFlashAttribute("successMessage", "Đã thêm Khoa / Bộ môn '" + cleanName + "'.");
            } else {
                redirectAttributes.addFlashAttribute("errorMessage", "Không thể thêm Khoa / Bộ môn.");
            }
        } catch (Exception ex) {
            Throwable root = NestedExceptionUtils.getMostSpecificCause(ex);
            String msg = root.getMessage() != null ? root.getMessage() : ex.getMessage();
            redirectAttributes.addFlashAttribute("errorMessage", "Lỗi lưu Khoa / Bộ môn: " + msg);
        }

        return "redirect:/academic/departments";
    }

    private String buildDepartmentCode(String name) {
        String ascii = Normalizer.normalize(name, Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .replaceAll("[đĐ]", "D")
                .toUpperCase()
                .replaceAll("[^A-Z0-9]+", " ")
                .trim();
        if (ascii.isEmpty()) {
            return "KHOA";
        }
        String[] words = ascii.split("\\s+");
        StringBuilder abbr = new StringBuilder();
        for (String w : words) {
            if (!w.equals("KHOA") && !w.equals("BO") && !w.equals("MON") && !w.isEmpty()) {
                abbr.append(w.charAt(0));
            }
        }
        String result = abbr.length() >= 2 ? abbr.toString() : ascii.replaceAll("\\s+", "");
        if (result.isEmpty()) {
            result = "KHOA";
        }
        return result.length() > 16 ? result.substring(0, 16) : result;
    }

    private String ensureUniqueDepartmentCode(String codeCol, String baseCode) {
        String prefix = baseCode.length() > 10 ? baseCode.substring(0, 10) : baseCode;
        String candidate = baseCode;
        int suffix = 1;
        while (true) {
            Object cnt = safeSingleResult(
                    "SELECT COUNT(*) FROM departments WHERE UPPER(" + codeCol + ") = UPPER(:code)",
                    Map.of("code", candidate)
            );
            long exists = cnt instanceof Number num ? num.longValue() : 0L;
            if (exists == 0L) {
                return candidate;
            }
            candidate = prefix + "_" + suffix;
            suffix++;
            if (suffix > 999) {
                return prefix + "_" + (System.currentTimeMillis() % 100000);
            }
        }
    }

    @PostMapping("/departments/update")
    public String updateDepartment(@RequestParam Long departmentId,
                                   @RequestParam String departmentName,
                                   RedirectAttributes redirectAttributes) {
        String cleanName = departmentName != null ? departmentName.trim() : "";
        if (departmentId == null || cleanName.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Tên Khoa / Bộ môn không được để trống.");
            return "redirect:/academic/departments";
        }

        String pkCol = firstExistingColumn("departments", "id_department", "department_id", "id");
        String nameCol = firstExistingColumn("departments", "department_name", "name", "title");
        if (pkCol == null || nameCol == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không xác định được cột của bảng departments.");
            return "redirect:/academic/departments";
        }

        String sql = "UPDATE departments SET " + nameCol + " = ? WHERE " + pkCol + " = ?";
        try {
            int updated = runInTransaction(() -> {
                var q = entityManager.createNativeQuery(sql);
                q.setParameter(1, cleanName);
                q.setParameter(2, departmentId);
                return q.executeUpdate();
            });
            if (updated > 0) {
                redirectAttributes.addFlashAttribute("successMessage", "Đã cập nhật Khoa / Bộ môn '" + cleanName + "'.");
            } else {
                redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy Khoa / Bộ môn để cập nhật.");
            }
        } catch (Exception ex) {
            Throwable root = NestedExceptionUtils.getMostSpecificCause(ex);
            String msg = root.getMessage() != null ? root.getMessage() : ex.getMessage();
            redirectAttributes.addFlashAttribute("errorMessage", "Lỗi cập nhật Khoa / Bộ môn: " + msg);
        }

        return "redirect:/academic/departments";
    }

    @PostMapping("/departments/delete")
    public String deleteDepartment(@RequestParam Long departmentId,
                                   RedirectAttributes redirectAttributes) {
        if (departmentId == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Thiếu ID Khoa / Bộ môn cần xóa.");
            return "redirect:/academic/departments";
        }

        String pkCol = firstExistingColumn("departments", "id_department", "department_id", "id");
        if (pkCol == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không xác định được khóa chính của bảng departments.");
            return "redirect:/academic/departments";
        }

        String subjDeptCol = tableExists("subjects") ? firstExistingColumn("subjects", "department_id", "departments_id_department", "id_department") : null;
        if (subjDeptCol != null) {
            long subjectCount = countSafe("SELECT COUNT(*) FROM subjects WHERE " + subjDeptCol + " = :dId", Map.of("dId", departmentId));
            if (subjectCount > 0) {
                redirectAttributes.addFlashAttribute("errorMessage",
                        "Không thể xóa Khoa / Bộ môn #" + departmentId + " vì đang có " + subjectCount + " môn học thuộc khoa này.");
                return "redirect:/academic/departments";
            }
        }

        String sql = "DELETE FROM departments WHERE " + pkCol + " = ?";
        try {
            int deleted = runInTransaction(() -> {
                var q = entityManager.createNativeQuery(sql);
                q.setParameter(1, departmentId);
                return q.executeUpdate();
            });
            if (deleted > 0) {
                redirectAttributes.addFlashAttribute("successMessage", "Đã xóa Khoa / Bộ môn #" + departmentId + ".");
            } else {
                redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy Khoa / Bộ môn cần xóa.");
            }
        } catch (Exception ex) {
            Throwable root = NestedExceptionUtils.getMostSpecificCause(ex);
            String msg = root.getMessage() != null ? root.getMessage() : ex.getMessage();
            redirectAttributes.addFlashAttribute("errorMessage", "Không thể xóa Khoa / Bộ môn (có thể đang được môn học hoặc bảng khác tham chiếu): " + msg);
        }

        return "redirect:/academic/departments";
    }

    private Long resolveOrCreateDefaultDepartmentId() {
        Long existingId = firstIdFromTable("departments", "id_department", "department_id", "id");
        if (existingId != null) {
            return existingId;
        }
        if (!tableExists("departments")) {
            return null;
        }

        List<String> cols = new ArrayList<>();
        List<String> placeholders = new ArrayList<>();
        List<Object> params = new ArrayList<>();

        String idCol = firstExistingColumn("departments", "id_department", "department_id", "id");
        if (idCol != null && isColumnNotNullWithoutDefault("departments", idCol)) {
            cols.add(idCol);
            placeholders.add("?");
            params.add(1L);
        }

        String codeCol = firstExistingColumn("departments", "department_code", "code");
        if (codeCol != null) {
            cols.add(codeCol);
            placeholders.add("?");
            params.add(ensureUniqueDepartmentCode(codeCol, "KCH"));
        }

        String nameCol = firstExistingColumn("departments", "department_name", "name", "title");
        if (nameCol != null) {
            cols.add(nameCol);
            placeholders.add("?");
            params.add("Khoa Chung");
        }

        String descCol = firstExistingColumn("departments", "description", "note");
        if (descCol != null && isColumnNotNullWithoutDefault("departments", descCol)) {
            cols.add(descCol);
            placeholders.add("?");
            params.add("Khoa mặc định");
        }

        String statusCol = firstExistingColumn("departments", "status", "active");
        if (statusCol != null && isColumnNotNullWithoutDefault("departments", statusCol)) {
            cols.add(statusCol);
            placeholders.add("?");
            params.add(1);
        }

        String createdCol = firstExistingColumn("departments", "created_at");
        if (createdCol != null && isColumnNotNullWithoutDefault("departments", createdCol)) {
            cols.add(createdCol);
            placeholders.add("?");
            params.add(Timestamp.valueOf(LocalDateTime.now()));
        }

        String updatedCol = firstExistingColumn("departments", "updated_at");
        if (updatedCol != null && isColumnNotNullWithoutDefault("departments", updatedCol)) {
            cols.add(updatedCol);
            placeholders.add("?");
            params.add(Timestamp.valueOf(LocalDateTime.now()));
        }

        if (cols.isEmpty() || nameCol == null) {
            return null;
        }

        String insertSql = "INSERT INTO departments (" + String.join(", ", cols) + ") VALUES (" + String.join(", ", placeholders) + ")";
        try {
            runInTransaction(() -> {
                var q = entityManager.createNativeQuery(insertSql);
                for (int i = 0; i < params.size(); i++) {
                    q.setParameter(i + 1, params.get(i));
                }
                return q.executeUpdate();
            });
            return firstIdFromTable("departments", "id_department", "department_id", "id");
        } catch (Exception ignored) {
            return firstIdFromTable("departments", "id_department", "department_id", "id");
        }
    }

    private boolean isDuplicateCourseName(String nameCol, String cleanName, String excludePkCol, Object excludePkVal) {
        if (nameCol == null || cleanName == null || cleanName.isBlank()) {
            return false;
        }
        String sql = "SELECT COUNT(*) FROM courses WHERE LOWER(TRIM(" + nameCol + ")) = LOWER(TRIM(:courseName))";
        Map<String, Object> params = new HashMap<>();
        params.put("courseName", cleanName);
        if (excludePkCol != null && excludePkVal != null) {
            sql += " AND " + excludePkCol + " <> :excludeId";
            params.put("excludeId", excludePkVal);
        }
        Object cnt = safeSingleResult(sql, params);
        return cnt instanceof Number num && num.longValue() > 0L;
    }

    @PostMapping("/courses/create")
    @Transactional
    public String createCourse(@RequestParam(required = false, defaultValue = "") String courseName,
                               @RequestParam(required = false, defaultValue = "") String courseCode,
                               @RequestParam(required = false) Long departmentId,
                               @RequestParam(name = "subjectIds", required = false) List<Long> subjectIds,
                               @RequestParam(name = "subjectId", required = false) Long legacySubjectId,
                               @RequestParam(required = false, defaultValue = "") String description,
                               RedirectAttributes redirectAttributes) {
        String cleanName = courseName != null ? courseName.trim() : "";
        if (cleanName.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Tên khóa học không được để trống.");
            return "redirect:/academic/courses";
        }

        if (!tableExists("courses")) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy bảng courses trong cơ sở dữ liệu.");
            return "redirect:/academic/courses";
        }

        List<Long> mergedSubjectIds = new ArrayList<>();
        if (subjectIds != null) {
            mergedSubjectIds.addAll(subjectIds);
        }
        if (legacySubjectId != null) {
            mergedSubjectIds.add(legacySubjectId);
        }

        String pkCol = firstExistingColumn("courses", "id_course", "course_id", "id");
        String codeCol = firstExistingColumn("courses", "course_code", "code");
        String nameCol = firstExistingColumn("courses", "course_name", "name", "title");
        String descCol = firstExistingColumn("courses", "description", "note", "content");
        String subCol = firstExistingColumn("courses", "subject_id", "subjects_id_subject", "id_subject");
        String courseDeptCol = departmentId != null
                ? ensureCourseDepartmentColumn()
                : firstExistingColumn("courses", "department_id", "departments_id_department", "id_department");

        if (colsOrNameMissing(nameCol)) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy cột tên khóa học phù hợp trong bảng courses.");
            return "redirect:/academic/courses";
        }

        if (isDuplicateCourseName(nameCol, cleanName, pkCol, null)) {
            redirectAttributes.addFlashAttribute("errorMessage", "Tên khóa học '" + cleanName + "' đã tồn tại, vui lòng nhập tên khác.");
            return "redirect:/academic/courses";
        }

        String baseCode = (courseCode != null && !courseCode.isBlank())
                ? normalizeManualCourseCode(courseCode.trim())
                : buildCourseCode(cleanName);
        String finalCode = (codeCol != null) ? ensureUniqueCourseCode(codeCol, baseCode, null, null) : baseCode;

        Long firstValidSubject = null;
        for (Long sid : mergedSubjectIds) {
            if (sid != null && sid > 0 && (departmentId == null || isSubjectInDepartment(sid, departmentId))) {
                firstValidSubject = sid;
                break;
            }
        }

        List<String> cols = new ArrayList<>();
        List<String> placeholders = new ArrayList<>();
        List<Object> params = new ArrayList<>();

        if (codeCol != null) {
            cols.add(codeCol);
            placeholders.add("?");
            params.add(finalCode);
        }

        cols.add(nameCol);
        placeholders.add("?");
        params.add(cleanName);

        if (descCol != null) {
            cols.add(descCol);
            placeholders.add("?");
            params.add(description != null ? description.trim() : "");
        }

        if (courseDeptCol != null) {
            if (departmentId != null) {
                cols.add(courseDeptCol);
                placeholders.add("?");
                params.add(departmentId);
            } else if (!isColumnNotNullWithoutDefault("courses", courseDeptCol)) {
                cols.add(courseDeptCol);
                placeholders.add("?");
                params.add(null);
            }
        }

        if (subCol != null) {
            if (firstValidSubject != null) {
                cols.add(subCol);
                placeholders.add("?");
                params.add(firstValidSubject);
            } else if (!isColumnNotNullWithoutDefault("courses", subCol)) {
                cols.add(subCol);
                placeholders.add("?");
                params.add(null);
            }
        }

        String statusCol = firstExistingColumn("courses", "status", "active");
        if (statusCol != null && isColumnNotNullWithoutDefault("courses", statusCol)) {
            cols.add(statusCol);
            placeholders.add("?");
            params.add(1);
        }

        String createdCol = firstExistingColumn("courses", "created_at");
        if (createdCol != null) {
            cols.add(createdCol);
            placeholders.add("?");
            params.add(Timestamp.valueOf(LocalDateTime.now()));
        }

        String updatedCol = firstExistingColumn("courses", "updated_at");
        if (updatedCol != null) {
            cols.add(updatedCol);
            placeholders.add("?");
            params.add(Timestamp.valueOf(LocalDateTime.now()));
        }

        String sql = "INSERT INTO courses (" + String.join(", ", cols) + ") VALUES (" + String.join(", ", placeholders) + ")";
        try {
            var q = entityManager.createNativeQuery(sql);
            for (int i = 0; i < params.size(); i++) {
                q.setParameter(i + 1, params.get(i));
            }
            int updated = q.executeUpdate();
            if (updated > 0) {
                Long createdId = null;
                if (pkCol != null) {
                    Object maxId = safeSingleResult("SELECT MAX(" + pkCol + ") FROM courses");
                    if (maxId instanceof Number num) {
                        createdId = num.longValue();
                    }
                }
                if (createdId != null) {
                    saveCourseSubjects(createdId, mergedSubjectIds, departmentId);
                }
                redirectAttributes.addFlashAttribute(
                        "successMessage",
                        "Đã thêm khóa học '" + cleanName + "' với mã '" + finalCode + "'."
                );
            } else {
                redirectAttributes.addFlashAttribute("errorMessage", "Không thể thêm khóa học vào bảng courses.");
            }
        } catch (Exception ex) {
            Throwable root = NestedExceptionUtils.getMostSpecificCause(ex);
            String msg = root.getMessage() != null ? root.getMessage() : ex.getMessage();
            redirectAttributes.addFlashAttribute("errorMessage", "Lỗi lưu khóa học: " + msg);
        }

        return "redirect:/academic/courses";
    }

    @PostMapping("/courses/update")
    @Transactional
    public String updateCourse(@RequestParam Long courseId,
                               @RequestParam(required = false, defaultValue = "") String courseName,
                               @RequestParam(required = false, defaultValue = "") String courseCode,
                               @RequestParam(required = false) Long departmentId,
                               @RequestParam(name = "subjectIds", required = false) List<Long> subjectIds,
                               @RequestParam(name = "subjectId", required = false) Long legacySubjectId,
                               @RequestParam(required = false, defaultValue = "") String description,
                               RedirectAttributes redirectAttributes) {
        String cleanName = courseName != null ? courseName.trim() : "";
        if (courseId == null || cleanName.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Tên khóa học không được để trống.");
            return "redirect:/academic/courses";
        }

        List<Long> mergedSubjectIds = new ArrayList<>();
        if (subjectIds != null) {
            mergedSubjectIds.addAll(subjectIds);
        }
        if (legacySubjectId != null) {
            mergedSubjectIds.add(legacySubjectId);
        }

        String pkCol = firstExistingColumn("courses", "id_course", "course_id", "id");
        String codeCol = firstExistingColumn("courses", "course_code", "code");
        String nameCol = firstExistingColumn("courses", "course_name", "name", "title");
        String descCol = firstExistingColumn("courses", "description", "note", "content");
        String courseDeptCol = departmentId != null
                ? ensureCourseDepartmentColumn()
                : firstExistingColumn("courses", "department_id", "departments_id_department", "id_department");

        if (pkCol == null || nameCol == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không xác định được cấu trúc cột của bảng courses.");
            return "redirect:/academic/courses";
        }

        if (isDuplicateCourseName(nameCol, cleanName, pkCol, courseId)) {
            redirectAttributes.addFlashAttribute("errorMessage", "Tên khóa học '" + cleanName + "' đã tồn tại, vui lòng nhập tên khác.");
            return "redirect:/academic/courses";
        }

        List<String> setClauses = new ArrayList<>();
        List<Object> params = new ArrayList<>();

        setClauses.add(nameCol + " = ?");
        params.add(cleanName);

        if (codeCol != null) {
            String baseCode = (courseCode != null && !courseCode.isBlank())
                    ? normalizeManualCourseCode(courseCode.trim())
                    : buildCourseCode(cleanName);
            String finalCode = ensureUniqueCourseCode(codeCol, baseCode, pkCol, courseId);
            setClauses.add(codeCol + " = ?");
            params.add(finalCode);
        }

        if (descCol != null) {
            setClauses.add(descCol + " = ?");
            params.add(description != null ? description.trim() : "");
        }

        if (courseDeptCol != null) {
            setClauses.add(courseDeptCol + " = ?");
            params.add(departmentId);
        }

        String updatedCol = firstExistingColumn("courses", "updated_at");
        if (updatedCol != null) {
            setClauses.add(updatedCol + " = ?");
            params.add(Timestamp.valueOf(LocalDateTime.now()));
        }

        params.add(courseId);
        String sql = "UPDATE courses SET " + String.join(", ", setClauses) + " WHERE " + pkCol + " = ?";

        try {
            var q = entityManager.createNativeQuery(sql);
            for (int i = 0; i < params.size(); i++) {
                q.setParameter(i + 1, params.get(i));
            }
            int updated = q.executeUpdate();
            if (updated > 0) {
                saveCourseSubjects(courseId, mergedSubjectIds, departmentId);
                redirectAttributes.addFlashAttribute("successMessage", "Đã cập nhật khóa học '" + cleanName + "'.");
            } else {
                redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy khóa học để cập nhật.");
            }
        } catch (Exception ex) {
            Throwable root = NestedExceptionUtils.getMostSpecificCause(ex);
            String msg = root.getMessage() != null ? root.getMessage() : ex.getMessage();
            redirectAttributes.addFlashAttribute("errorMessage", "Lỗi cập nhật khóa học: " + msg);
        }

        return "redirect:/academic/courses";
    }

    @PostMapping("/courses/delete")
    @Transactional
    public String deleteCourse(@RequestParam Long courseId,
                               RedirectAttributes redirectAttributes) {
        if (courseId == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Thiếu ID khóa học cần xóa.");
            return "redirect:/academic/courses";
        }

        String pkCol = firstExistingColumn("courses", "id_course", "course_id", "id");
        if (pkCol == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không xác định được khóa chính của bảng courses.");
            return "redirect:/academic/courses";
        }

        String joinTable = firstExistingTable("course_subjects", "courses_subjects");
        if (joinTable != null) {
            String cCol = firstExistingColumn(joinTable, "course_id", "courses_id_course", "id_course");
            long subjectCount = cCol != null
                    ? countSafe("SELECT COUNT(*) FROM " + joinTable + " WHERE " + cCol + " = :cId", Map.of("cId", courseId))
                    : 0L;
            if (subjectCount > 0) {
                redirectAttributes.addFlashAttribute("errorMessage",
                        "Không thể xóa khóa học #" + courseId + " vì đang có " + subjectCount + " môn học trong khóa.");
                return "redirect:/academic/courses";
            }
            if (cCol != null) {
                var delJoin = entityManager.createNativeQuery("DELETE FROM " + joinTable + " WHERE " + cCol + " = ?");
                delJoin.setParameter(1, courseId);
                delJoin.executeUpdate();
            }
        }

        String sql = "DELETE FROM courses WHERE " + pkCol + " = ?";
        try {
            var q = entityManager.createNativeQuery(sql);
            q.setParameter(1, courseId);
            int deleted = q.executeUpdate();
            if (deleted > 0) {
                redirectAttributes.addFlashAttribute("successMessage", "Đã xóa khóa học #" + courseId + ".");
            } else {
                redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy khóa học cần xóa.");
            }
        } catch (Exception ex) {
            Throwable root = NestedExceptionUtils.getMostSpecificCause(ex);
            String msg = root.getMessage() != null ? root.getMessage() : ex.getMessage();
            redirectAttributes.addFlashAttribute("errorMessage", "Không thể xóa khóa học (có thể đang được lớp học liên kết): " + msg);
        }

        return "redirect:/academic/courses";
    }

    private boolean colsOrNameMissing(String nameCol) {
        return nameCol == null;
    }

    private String normalizeManualCourseCode(String rawCode) {
        String normalized = Normalizer.normalize(rawCode, Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .replaceAll("[đĐ]", "D")
                .toUpperCase()
                .replaceAll("[^A-Z0-9_-]+", "-")
                .replaceAll("-{2,}", "-")
                .replaceAll("^-|-$", "");
        if (normalized.isEmpty()) {
            return "KHOA-K";
        }
        return normalized.length() > 50 ? normalized.substring(0, 50) : normalized;
    }

    private String buildCourseCode(String courseName) {
        String ascii = Normalizer.normalize(courseName, Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .replaceAll("[đĐ]", "D")
                .toUpperCase()
                .replaceAll("[^A-Z0-9]+", " ")
                .trim();
        if (ascii.isEmpty()) {
            return "KHOA";
        }

        String[] tokens = ascii.split("\\s+");
        List<String> filtered = new ArrayList<>();
        for (String t : tokens) {
            if (!t.isEmpty()) {
                filtered.add(t);
            }
        }
        if (filtered.isEmpty()) {
            return "KHOA";
        }

        int idx = 0;
        if ("KHOA".equals(filtered.get(idx)) || "COURSE".equals(filtered.get(idx))) {
            idx++;
        }

        String cohortPrefix = "";
        if (idx < filtered.size() && filtered.get(idx).matches("^K\\d+$")) {
            cohortPrefix = filtered.get(idx);
            idx++;
        }

        StringBuilder acronym = new StringBuilder();
        for (int i = idx; i < filtered.size(); i++) {
            String word = filtered.get(i);
            if (!"KHOA".equals(word) && !"BO".equals(word) && !"MON".equals(word) && !word.isEmpty()) {
                acronym.append(word.charAt(0));
            }
        }

        String result;
        if (!cohortPrefix.isEmpty() && acronym.length() > 0) {
            result = cohortPrefix + "-" + acronym;
        } else if (!cohortPrefix.isEmpty()) {
            result = cohortPrefix;
        } else if (acronym.length() > 0) {
            result = "K-" + acronym;
        } else {
            result = String.join("-", filtered);
        }

        return result.length() > 50 ? result.substring(0, 50) : result;
    }

    private String ensureUniqueCourseCode(String codeCol, String baseCode, String excludePkCol, Object excludePkVal) {
        String candidate = baseCode;
        int suffix = 2;
        while (true) {
            String sql = "SELECT COUNT(*) FROM courses WHERE UPPER(" + codeCol + ") = UPPER(:code)";
            Map<String, Object> params = new HashMap<>();
            params.put("code", candidate);
            if (excludePkCol != null && excludePkVal != null) {
                sql += " AND " + excludePkCol + " <> :excludeId";
                params.put("excludeId", excludePkVal);
            }
            Object cnt = safeSingleResult(sql, params);
            long exists = cnt instanceof Number num ? num.longValue() : 0L;
            if (exists == 0L) {
                return candidate;
            }
            String nextSuffix = "-" + suffix;
            int maxBaseLen = Math.max(1, 50 - nextSuffix.length());
            String trimmedBase = baseCode.length() > maxBaseLen ? baseCode.substring(0, maxBaseLen) : baseCode;
            candidate = trimmedBase + nextSuffix;
            suffix++;
            if (suffix > 999) {
                return trimmedBase + "-" + (System.currentTimeMillis() % 100000);
            }
        }
    }

    @PostMapping("/classes/create")
    @Transactional
    public String createClass(@RequestParam String className,
                              @RequestParam(required = false, defaultValue = "") String classCode,
                              @RequestParam(required = false, defaultValue = "") String startDate,
                              @RequestParam(required = false, defaultValue = "") String endDate,
                              @RequestParam(required = false) Long courseId,
                              @RequestParam(required = false) Long teacherId,
                              RedirectAttributes redirectAttributes) {
        String cleanName = className != null ? className.trim() : "";
        if (cleanName.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Vui lòng nhập tên lớp học.");
            return "redirect:/academic/classes";
        }

        LocalDate startLd = parseDateOrNull(startDate);
        LocalDate endLd = parseDateOrNull(endDate);

        List<String> cols = new ArrayList<>();
        List<String> placeholders = new ArrayList<>();
        List<Object> params = new ArrayList<>();

        String nameCol = firstExistingColumn("classes", "class_name", "name", "title");
        if (nameCol != null) {
            cols.add(nameCol);
            placeholders.add("?");
            params.add(cleanName);
        }

        String codeCol = firstExistingColumn("classes", "class_code", "code");
        if (codeCol != null) {
            String resolvedCode = (classCode != null && !classCode.isBlank())
                    ? classCode.trim()
                    : ("CLS-" + System.currentTimeMillis());
            cols.add(codeCol);
            placeholders.add("?");
            params.add(resolvedCode);
        }

        String startCol = firstExistingColumn("classes", "start_date", "begin_date", "date_start", "from_date", "ngay_bat_dau");
        if (startCol != null) {
            cols.add(startCol);
            placeholders.add("?");
            params.add(startLd != null ? Date.valueOf(startLd) : null);
        }

        String endCol = firstExistingColumn("classes", "end_date", "finish_date", "date_end", "to_date", "ngay_ket_thuc");
        if (endCol != null) {
            cols.add(endCol);
            placeholders.add("?");
            params.add(endLd != null ? Date.valueOf(endLd) : null);
        }

        String courseCol = firstExistingColumn("classes", "course_id", "courses_id_course", "id_course");
        if (courseCol != null) {
            cols.add(courseCol);
            placeholders.add("?");
            params.add(courseId);
        }

        String teacherCol = firstExistingColumn("classes", "teacher_id", "users_id_user", "id_user");
        if (teacherCol != null) {
            cols.add(teacherCol);
            placeholders.add("?");
            params.add(teacherId);
        }

        String statusCol = firstExistingColumn("classes", "status", "active");
        if (statusCol != null) {
            cols.add(statusCol);
            placeholders.add("?");
            params.add(1);
        }

        String createdCol = firstExistingColumn("classes", "created_at");
        if (createdCol != null) {
            cols.add(createdCol);
            placeholders.add("?");
            params.add(Timestamp.valueOf(LocalDateTime.now()));
        }

        if (cols.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy bảng hoặc cột phù hợp cho lớp học (classes).");
            return "redirect:/academic/classes";
        }

        String sql = "INSERT INTO classes (" + String.join(", ", cols) + ") VALUES (" + String.join(", ", placeholders) + ")";
        try {
            var q = entityManager.createNativeQuery(sql);
            for (int i = 0; i < params.size(); i++) {
                q.setParameter(i + 1, params.get(i));
            }
            int updated = q.executeUpdate();
            if (updated > 0) {
                Long createdClassId = null;
                String classPkCol = firstExistingColumn("classes", "id_class", "class_id", "id");
                if (classPkCol != null) {
                    Object maxId = safeSingleResult("SELECT MAX(" + classPkCol + ") FROM classes");
                    if (maxId instanceof Number num) {
                        createdClassId = num.longValue();
                    }
                }
                if (createdClassId != null && courseId != null) {
                    List<Long> courseSubjects = loadSubjectIdsOfCourse(courseId, null);
                    syncSubjectsToSingleClass(createdClassId, courseSubjects);
                }
                redirectAttributes.addFlashAttribute("successMessage", "Đã tạo lớp học '" + cleanName + "'.");
            } else {
                redirectAttributes.addFlashAttribute("errorMessage", "Không thể tạo lớp học vào bảng classes.");
            }
        } catch (Exception ex) {
            Throwable root = NestedExceptionUtils.getMostSpecificCause(ex);
            String msg = root.getMessage() != null ? root.getMessage() : ex.getMessage();
            redirectAttributes.addFlashAttribute("errorMessage", "Lỗi tạo lớp học: " + msg);
        }

        return "redirect:/academic/classes";
    }

    @PostMapping("/classes/update")
    @Transactional
    public String updateClass(@RequestParam Long classId,
                              @RequestParam String className,
                              @RequestParam(required = false, defaultValue = "") String startDate,
                              @RequestParam(required = false, defaultValue = "") String endDate,
                              @RequestParam(required = false) Long courseId,
                              @RequestParam(required = false) Long teacherId,
                              RedirectAttributes redirectAttributes) {
        String cleanName = className != null ? className.trim() : "";
        if (classId == null || cleanName.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Tên lớp học không được để trống.");
            return "redirect:/academic/classes";
        }

        String pkCol = firstExistingColumn("classes", "id_class", "class_id", "id");
        String nameCol = firstExistingColumn("classes", "class_name", "name", "title");
        if (pkCol == null || nameCol == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không xác định được cấu trúc cột của bảng classes.");
            return "redirect:/academic/classes";
        }

        LocalDate startLd = parseDateOrNull(startDate);
        LocalDate endLd = parseDateOrNull(endDate);

        String startCol = firstExistingColumn("classes", "start_date", "begin_date", "date_start", "from_date", "ngay_bat_dau");
        String endCol = firstExistingColumn("classes", "end_date", "finish_date", "date_end", "to_date", "ngay_ket_thuc");
        String courseCol = firstExistingColumn("classes", "course_id", "courses_id_course", "id_course");
        String teacherCol = firstExistingColumn("classes", "teacher_id", "users_id_user", "id_user");

        List<String> setClauses = new ArrayList<>();
        List<Object> params = new ArrayList<>();

        setClauses.add(nameCol + " = ?");
        params.add(cleanName);

        if (startCol != null) {
            setClauses.add(startCol + " = ?");
            params.add(startLd != null ? Date.valueOf(startLd) : null);
        }
        if (endCol != null) {
            setClauses.add(endCol + " = ?");
            params.add(endLd != null ? Date.valueOf(endLd) : null);
        }
        if (courseCol != null) {
            setClauses.add(courseCol + " = ?");
            params.add(courseId);
        }
        if (teacherCol != null) {
            setClauses.add(teacherCol + " = ?");
            params.add(teacherId);
        }

        params.add(classId);
        String sql = "UPDATE classes SET " + String.join(", ", setClauses) + " WHERE " + pkCol + " = ?";

        try {
            var q = entityManager.createNativeQuery(sql);
            for (int i = 0; i < params.size(); i++) {
                q.setParameter(i + 1, params.get(i));
            }
            int updated = q.executeUpdate();
            if (updated > 0) {
                List<Long> courseSubjects = courseId != null ? loadSubjectIdsOfCourse(courseId, null) : List.of();
                syncSubjectsToSingleClass(classId, courseSubjects);
                redirectAttributes.addFlashAttribute("successMessage", "Đã cập nhật lớp học '" + cleanName + "'.");
            } else {
                redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy lớp học để cập nhật.");
            }
        } catch (Exception ex) {
            Throwable root = NestedExceptionUtils.getMostSpecificCause(ex);
            String msg = root.getMessage() != null ? root.getMessage() : ex.getMessage();
            redirectAttributes.addFlashAttribute("errorMessage", "Lỗi cập nhật lớp học: " + msg);
        }

        return "redirect:/academic/classes";
    }

    @PostMapping("/classes/delete")
    @Transactional
    public String deleteClass(@RequestParam Long classId,
                              RedirectAttributes redirectAttributes) {
        if (classId == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Thiếu ID lớp học cần xóa.");
            return "redirect:/academic/classes";
        }

        String pkCol = firstExistingColumn("classes", "id_class", "class_id", "id");
        if (pkCol == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không xác định được khóa chính của bảng classes.");
            return "redirect:/academic/classes";
        }

        if (tableExists("class_enrollments")) {
            String ceCol = firstExistingColumn("class_enrollments", "class_id", "classes_id_class", "id_class");
            long studentCount = ceCol != null
                    ? countSafe("SELECT COUNT(*) FROM class_enrollments WHERE " + ceCol + " = :cId", Map.of("cId", classId))
                    : 0L;
            if (studentCount > 0) {
                redirectAttributes.addFlashAttribute("errorMessage",
                        "Không thể xóa lớp học #" + classId + " vì đang có " + studentCount + " học sinh trong lớp.");
                return "redirect:/academic/classes";
            }
        }

        String classJoinTable = firstExistingTable("class_subjects", "classes_subjects");
        if (classJoinTable != null) {
            String csClassCol = firstExistingColumn(classJoinTable, "class_id", "classes_id_class", "id_class");
            if (csClassCol != null) {
                var delJoin = entityManager.createNativeQuery("DELETE FROM " + classJoinTable + " WHERE " + csClassCol + " = ?");
                delJoin.setParameter(1, classId);
                delJoin.executeUpdate();
            }
        }

        if (tableExists("class_subject_teachers")) {
            String cstClassCol = firstExistingColumn("class_subject_teachers", "class_id", "classes_id_class", "id_class");
            if (cstClassCol != null) {
                var delCst = entityManager.createNativeQuery("DELETE FROM class_subject_teachers WHERE " + cstClassCol + " = ?");
                delCst.setParameter(1, classId);
                delCst.executeUpdate();
            }
        }

        if (tableExists("class_enrollments")) {
            String ceClassCol = firstExistingColumn("class_enrollments", "class_id", "classes_id_class", "id_class");
            if (ceClassCol != null) {
                var delCe = entityManager.createNativeQuery("DELETE FROM class_enrollments WHERE " + ceClassCol + " = ?");
                delCe.setParameter(1, classId);
                delCe.executeUpdate();
            }
        }

        String sql = "DELETE FROM classes WHERE " + pkCol + " = ?";
        try {
            var q = entityManager.createNativeQuery(sql);
            q.setParameter(1, classId);
            int deleted = q.executeUpdate();
            if (deleted > 0) {
                redirectAttributes.addFlashAttribute("successMessage", "Đã xóa lớp học #" + classId + ".");
            } else {
                redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy lớp học cần xóa.");
            }
        } catch (Exception ex) {
            Throwable root = NestedExceptionUtils.getMostSpecificCause(ex);
            String msg = root.getMessage() != null ? root.getMessage() : ex.getMessage();
            redirectAttributes.addFlashAttribute("errorMessage", "Không thể xóa lớp học: " + msg);
        }

        return "redirect:/academic/classes";
    }

    private LocalDate parseDateOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (Exception ignored) {
            return null;
        }
    }

    @PostMapping("/assignments/assign")
    @Transactional
    public String assignTeaching(@RequestParam(required = false) Long teacherId,
                                 @RequestParam(required = false) Long courseId,
                                 @RequestParam(name = "classIds", required = false) List<Long> classIds,
                                 @RequestParam(name = "classId", required = false) Long legacyClassId,
                                 @RequestParam(name = "subjectIds", required = false) List<Long> subjectIds,
                                 @RequestParam(name = "subjectId", required = false) Long legacySubjectId,
                                 @RequestParam(required = false) Long oldTeacherId,
                                 @RequestParam(required = false) Long oldSubjectId,
                                 @RequestParam(required = false) Long oldClassId,
                                 @RequestParam(required = false) Long oldCourseId,
                                 RedirectAttributes redirectAttributes) {
        if (teacherId == null || teacherId <= 0) {
            redirectAttributes.addFlashAttribute("errorMessage", "Vui lòng chọn giáo viên cần phân công.");
            return "redirect:/academic/assignments";
        }
        if (courseId == null || courseId <= 0) {
            redirectAttributes.addFlashAttribute("errorMessage", "Vui lòng chọn khóa học cần phân công.");
            return "redirect:/academic/assignments";
        }

        boolean isEditing = oldTeacherId != null && oldTeacherId > 0
                && ((oldSubjectId != null && oldSubjectId > 0)
                || (oldClassId != null && oldClassId > 0)
                || (oldCourseId != null && oldCourseId > 0));
        if (isEditing) {
            deleteAssignmentInternal(oldTeacherId, oldSubjectId, oldClassId, oldCourseId);
        }

        Set<Long> selectedClassSet = new LinkedHashSet<>();
        if (classIds != null) {
            for (Long cid : classIds) {
                if (cid != null && cid > 0) {
                    selectedClassSet.add(cid);
                }
            }
        }
        if (legacyClassId != null && legacyClassId > 0) {
            selectedClassSet.add(legacyClassId);
        }

        Set<Long> selectedSubjectSet = new LinkedHashSet<>();
        if (subjectIds != null) {
            for (Long sid : subjectIds) {
                if (sid != null && sid > 0) {
                    selectedSubjectSet.add(sid);
                }
            }
        }
        if (legacySubjectId != null && legacySubjectId > 0) {
            selectedSubjectSet.add(legacySubjectId);
        }

        List<Long> targetClassIds = new ArrayList<>();
        if (!selectedClassSet.isEmpty()) {
            targetClassIds.addAll(selectedClassSet);
        } else {
            targetClassIds.addAll(loadClassIdsOfCourse(courseId));
        }

        boolean done = false;
        String lastDbError = null;
        Set<Long> allAssignedSubjects = new LinkedHashSet<>();
        String cstTable = ensureClassSubjectTeachersTable();
        Map<Long, List<Long>> currentAssignedByClass = buildAssignedSubjectIdsByClass();

        if (!targetClassIds.isEmpty()) {
            for (Long cid : targetClassIds) {
                List<Long> subjectsForThisClass;
                if (!selectedSubjectSet.isEmpty()) {
                    subjectsForThisClass = new ArrayList<>(selectedSubjectSet);
                } else {
                    Long clCourseId = resolveCourseIdOfClass(cid);
                    List<Long> allSubjectsOfClass = loadSubjectIdsOfClass(cid, clCourseId != null ? clCourseId : courseId);
                    Set<Long> alreadyAssigned = new LinkedHashSet<>(currentAssignedByClass.getOrDefault(cid, List.of()));
                    subjectsForThisClass = allSubjectsOfClass.stream()
                            .filter(sid -> !alreadyAssigned.contains(sid))
                            .toList();
                    if (subjectsForThisClass.isEmpty() && alreadyAssigned.isEmpty()) {
                        subjectsForThisClass = allSubjectsOfClass;
                    }
                }

                allAssignedSubjects.addAll(subjectsForThisClass);

                if (cstTable != null && !subjectsForThisClass.isEmpty()) {
                    String clsCol = firstExistingColumn(cstTable, "class_id", "classes_id_class", "id_class");
                    String subCol = firstExistingColumn(cstTable, "subject_id", "subjects_id_subject", "id_subject");
                    String tchCol = firstExistingColumn(cstTable, "teacher_id", "users_id_user", "id_user");
                    if (clsCol != null && subCol != null && tchCol != null) {
                        for (Long sid : subjectsForThisClass) {
                            try {
                                int affected = insertClassSubjectTeacherIfAbsent(cstTable, clsCol, subCol, tchCol, cid, sid, teacherId);
                                if (affected > 0) {
                                    done = true;
                                }
                            } catch (Exception ex) {
                                Throwable root = NestedExceptionUtils.getMostSpecificCause(ex);
                                lastDbError = root.getMessage() != null ? root.getMessage() : ex.getMessage();
                            }
                        }
                    }
                }
            }
        } else {
            if (!selectedSubjectSet.isEmpty()) {
                allAssignedSubjects.addAll(selectedSubjectSet);
            } else {
                Long fallbackSub = resolveSingleSubjectOfCourse(courseId);
                allAssignedSubjects.addAll(loadSubjectIdsOfCourse(courseId, fallbackSub));
                if (allAssignedSubjects.isEmpty()) {
                    allAssignedSubjects.addAll(loadAllSubjectIds());
                }
            }
            if (!allAssignedSubjects.isEmpty() && tableExists("teacher_subjects")) {
                String tCol = firstExistingColumn("teacher_subjects", "teacher_id", "users_id_user", "id_user");
                String sCol = firstExistingColumn("teacher_subjects", "subject_id", "subjects_id_subject", "id_subject");
                if (tCol != null && sCol != null) {
                    String sql = "INSERT IGNORE INTO teacher_subjects (" + tCol + ", " + sCol + ") VALUES (?, ?)";
                    for (Long sid : allAssignedSubjects) {
                        if (executeNativeUpdate(sql, List.of(teacherId, sid)) > 0) {
                            done = true;
                        }
                    }
                }
            }
        }

        if (!done && !targetClassIds.isEmpty() && tableExists("classes")) {
            String tCol = firstExistingColumn("classes", "teacher_id", "users_id_user", "id_user");
            String pkCol = firstExistingColumn("classes", "id_class", "class_id", "id");
            if (tCol != null && pkCol != null) {
                String sql = "UPDATE classes SET " + tCol + " = ? WHERE " + pkCol + " = ?";
                for (Long cid : targetClassIds) {
                    if (executeNativeUpdate(sql, List.of(teacherId, cid)) > 0) {
                        done = true;
                    }
                }
            }
        }

        if (done) {
            redirectAttributes.addFlashAttribute(
                    "successMessage",
                    isEditing ? "Đã cập nhật phân công giảng dạy thành công." : "Đã lưu phân công giảng dạy thành công."
            );
        } else {
            String err = (lastDbError != null && !lastDbError.isBlank())
                    ? ("Lỗi lưu phân công: " + lastDbError)
                    : "Lớp / môn học thuộc khóa học này đã được phân công đủ giáo viên hoặc chưa có lớp học.";
            redirectAttributes.addFlashAttribute("errorMessage", err);
        }
        return "redirect:/academic/assignments";
    }

    private int insertClassSubjectTeacherIfAbsent(String cstTable,
                                                  String clsCol,
                                                  String subCol,
                                                  String tchCol,
                                                  Long classId,
                                                  Long subjectId,
                                                  Long teacherId) {
        return runInTransaction(() -> {
            Object existsObj = safeSingleResult(
                    "SELECT COUNT(*) FROM " + cstTable +
                            " WHERE " + clsCol + " = :cid AND " + subCol + " = :sid AND " + tchCol + " = :tid",
                    Map.of("cid", classId, "sid", subjectId, "tid", teacherId)
            );
            long exists = existsObj instanceof Number n ? n.longValue() : 0L;
            if (exists > 0L) {
                return 1;
            }

            List<String> cols = new ArrayList<>();
            List<String> placeholders = new ArrayList<>();
            List<Object> params = new ArrayList<>();

            cols.add(clsCol);
            placeholders.add("?");
            params.add(classId);

            cols.add(subCol);
            placeholders.add("?");
            params.add(subjectId);

            cols.add(tchCol);
            placeholders.add("?");
            params.add(teacherId);

            String statusCol = firstExistingColumn(cstTable, "status", "active");
            if (statusCol != null && isColumnNotNullWithoutDefault(cstTable, statusCol)) {
                cols.add(statusCol);
                placeholders.add("?");
                params.add(1);
            }

            String createdCol = firstExistingColumn(cstTable, "created_at", "assigned_at");
            if (createdCol != null) {
                cols.add(createdCol);
                placeholders.add("?");
                params.add(Timestamp.valueOf(LocalDateTime.now()));
            }

            String updatedCol = firstExistingColumn(cstTable, "updated_at");
            if (updatedCol != null) {
                cols.add(updatedCol);
                placeholders.add("?");
                params.add(Timestamp.valueOf(LocalDateTime.now()));
            }

            String insSql = "INSERT IGNORE INTO " + cstTable + " (" + String.join(", ", cols) + ") VALUES (" + String.join(", ", placeholders) + ")";
            var ins = entityManager.createNativeQuery(insSql);
            for (int i = 0; i < params.size(); i++) {
                ins.setParameter(i + 1, params.get(i));
            }
            return ins.executeUpdate();
        });
    }

    @PostMapping("/assignments/delete")
    @Transactional
    public String deleteAssignment(@RequestParam Long teacherId,
                                   @RequestParam(required = false) Long subjectId,
                                   @RequestParam(required = false) Long classId,
                                   @RequestParam(required = false) Long courseId,
                                   RedirectAttributes redirectAttributes) {
        if (teacherId == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Thiếu thông tin phân công cần xóa.");
            return "redirect:/academic/assignments";
        }

        String blockReason = assignmentDeleteBlockReason(teacherId, subjectId, classId);
        if (blockReason != null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không thể xóa phân công giảng dạy vì " + blockReason + ".");
            return "redirect:/academic/assignments";
        }

        int deleted = deleteAssignmentInternal(teacherId, subjectId, classId, courseId);
        if (deleted > 0) {
            redirectAttributes.addFlashAttribute("successMessage", "Đã xóa phân công giảng dạy.");
        } else {
            redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy phân công giảng dạy để xóa.");
        }
        return "redirect:/academic/assignments";
    }

    @PostMapping("/assignments/delete-bulk")
    @Transactional
    public String deleteBulkAssignments(@RequestParam(name = "selectedKeys", required = false) List<String> selectedKeys,
                                        RedirectAttributes redirectAttributes) {
        if (selectedKeys == null || selectedKeys.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không có mục phân công nào cần xóa.");
            return "redirect:/academic/assignments";
        }

        int deletedRows = 0;
        int blockedRows = 0;
        for (String rawKey : selectedKeys) {
            if (rawKey == null || rawKey.isBlank()) {
                continue;
            }
            String[] parts = rawKey.split("\\|", -1);
            if (parts.length < 4) {
                continue;
            }
            Long tId = parsePositiveLongOrNull(parts[0]);
            Long coId = parsePositiveLongOrNull(parts[1]);
            Long clId = parsePositiveLongOrNull(parts[2]);
            Long sId = parsePositiveLongOrNull(parts[3]);
            if (tId != null) {
                if (assignmentDeleteBlockReason(tId, sId, clId) != null) {
                    blockedRows++;
                    continue;
                }
                int removed = deleteAssignmentInternal(tId, sId, clId, coId);
                if (removed > 0) {
                    deletedRows++;
                }
            }
        }

        if (deletedRows > 0) {
            redirectAttributes.addFlashAttribute("successMessage", "Đã xóa thành công " + deletedRows + " mục phân công giảng dạy.");
        }
        if (blockedRows > 0) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không xóa " + blockedRows
                    + " mục phân công vì giáo viên đã tạo bài học, câu hỏi hoặc bài kiểm tra.");
        } else if (deletedRows == 0) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy phân công giảng dạy hợp lệ để xóa.");
        }
        return "redirect:/academic/assignments";
    }

    /** Đếm số dòng an toàn (bảng hoặc cột không tồn tại thì trả 0). */
    private long countSafe(String sql, Map<String, Object> params) {
        try {
            var q = entityManager.createNativeQuery(sql);
            params.forEach(q::setParameter);
            Object n = q.getSingleResult();
            return n instanceof Number num ? num.longValue() : 0L;
        } catch (Exception ignored) {
            return 0L;
        }
    }

    /** Lý do không được xóa phân công: giáo viên đã tạo bài học, câu hỏi hoặc bài kiểm tra. Null nếu xóa được. */
    private String assignmentDeleteBlockReason(Long teacherId, Long subjectId, Long classId) {
        if (teacherId == null) return null;
        boolean hasSubject = subjectId != null && subjectId > 0;
        boolean hasClass = classId != null && classId > 0;
        Map<String, Object> p = new HashMap<>();
        p.put("tId", teacherId);
        StringBuilder where = new StringBuilder(" WHERE teacher_id = :tId");
        if (hasSubject) { where.append(" AND subject_id = :sId"); p.put("sId", subjectId); }
        if (hasClass) { where.append(" AND class_id = :cId"); p.put("cId", classId); }
        long lessons = tableExists("teacher_lessons") ? countSafe("SELECT COUNT(*) FROM teacher_lessons" + where, p) : 0L;
        long exams = tableExists("teacher_class_exams") ? countSafe("SELECT COUNT(*) FROM teacher_class_exams" + where, p) : 0L;
        long questions = 0L;
        if (tableExists("questions")) {
            Map<String, Object> qp = new HashMap<>();
            qp.put("tId", teacherId);
            String qSql = "SELECT COUNT(*) FROM questions WHERE created_by = :tId";
            if (hasSubject) { qSql += " AND subject_id = :sId"; qp.put("sId", subjectId); }
            questions = countSafe(qSql, qp);
        }
        if (lessons + exams + questions == 0) return null;
        List<String> parts = new ArrayList<>();
        if (lessons > 0) parts.add(lessons + " bài học");
        if (questions > 0) parts.add(questions + " câu hỏi trong ngân hàng");
        if (exams > 0) parts.add(exams + " bài kiểm tra");
        return "giáo viên đã tạo " + String.join(", ", parts);
    }

    private Long parsePositiveLongOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            long val = Long.parseLong(raw.trim());
            return val > 0 ? val : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private int deleteAssignmentInternal(Long teacherId, Long subjectId, Long classId, Long courseId) {
        int totalDeleted = 0;
        boolean hasSpecificSubject = subjectId != null && subjectId > 0;
        boolean hasSpecificClass = classId != null && classId > 0;
        boolean hasSpecificCourse = courseId != null && courseId > 0;

        if (tableExists("class_subject_teachers")) {
            String cstClsCol = firstExistingColumn("class_subject_teachers", "class_id", "classes_id_class", "id_class");
            String cstSubCol = firstExistingColumn("class_subject_teachers", "subject_id", "subjects_id_subject", "id_subject");
            String cstTchCol = firstExistingColumn("class_subject_teachers", "teacher_id", "users_id_user", "id_user");
            if (cstSubCol != null && cstTchCol != null) {
                StringBuilder sql = new StringBuilder("DELETE FROM class_subject_teachers WHERE " + cstTchCol + " = ?");
                List<Object> params = new ArrayList<>();
                params.add(teacherId);

                if (hasSpecificClass && cstClsCol != null) {
                    sql.append(" AND ").append(cstClsCol).append(" = ?");
                    params.add(classId);

                    if (hasSpecificSubject) {
                        sql.append(" AND ").append(cstSubCol).append(" = ?");
                        params.add(subjectId);
                    }
                } else if (hasSpecificCourse && cstClsCol != null) {
                    List<Long> courseClassIds = loadClassIdsOfCourse(courseId);
                    if (!courseClassIds.isEmpty()) {
                        String placeholders = courseClassIds.stream().map(id -> "?").collect(Collectors.joining(", "));
                        sql.append(" AND ").append(cstClsCol).append(" IN (").append(placeholders).append(")");
                        params.addAll(courseClassIds);
                    }
                    if (hasSpecificSubject) {
                        sql.append(" AND ").append(cstSubCol).append(" = ?");
                        params.add(subjectId);
                    }
                } else if (hasSpecificSubject) {
                    sql.append(" AND ").append(cstSubCol).append(" = ?");
                    params.add(subjectId);
                }

                totalDeleted += executeNativeUpdate(sql.toString(), params);
            }
        }

        if (!hasSpecificClass && !hasSpecificCourse && tableExists("teacher_subjects")) {
            String tsTchCol = firstExistingColumn("teacher_subjects", "teacher_id", "users_id_user", "id_user");
            String tsSubCol = firstExistingColumn("teacher_subjects", "subject_id", "subjects_id_subject", "id_subject");
            if (tsTchCol != null && tsSubCol != null && hasSpecificSubject) {
                totalDeleted += executeNativeUpdate(
                        "DELETE FROM teacher_subjects WHERE " + tsTchCol + " = ? AND " + tsSubCol + " = ?",
                        List.of(teacherId, subjectId)
                );
            }
        }

        return totalDeleted;
    }

    private Long resolveCourseIdOfClass(Long classId) {
        if (classId == null || !tableExists("classes")) {
            return null;
        }
        String pkCol = firstExistingColumn("classes", "id_class", "class_id", "id");
        String courseCol = firstExistingColumn("classes", "course_id", "courses_id_course", "id_course");
        if (pkCol == null || courseCol == null) {
            return null;
        }
        Object v = safeSingleResult(
                "SELECT " + courseCol + " FROM classes WHERE " + pkCol + " = :cid LIMIT 1",
                Map.of("cid", classId)
        );
        return v instanceof Number num ? num.longValue() : null;
    }

    private Long resolveSingleSubjectOfCourse(Long courseId) {
        if (courseId == null || !tableExists("courses")) {
            return null;
        }
        String cIdCol = firstExistingColumn("courses", "id_course", "course_id", "id");
        String cSubCol = firstExistingColumn("courses", "subject_id", "subjects_id_subject", "id_subject");
        if (cIdCol == null || cSubCol == null) {
            return null;
        }
        Object v = safeSingleResult(
                "SELECT " + cSubCol + " FROM courses WHERE " + cIdCol + " = :cid LIMIT 1",
                Map.of("cid", courseId)
        );
        return v instanceof Number num ? num.longValue() : null;
    }

    private List<Long> loadClassIdsOfCourse(Long courseId) {
        List<Long> ids = new ArrayList<>();
        if (courseId == null || !tableExists("classes")) {
            return ids;
        }
        String pkCol = firstExistingColumn("classes", "id_class", "class_id", "id");
        String courseCol = firstExistingColumn("classes", "course_id", "courses_id_course", "id_course");
        if (pkCol == null || courseCol == null) {
            return ids;
        }
        for (Object item : safeNativeQueryObjects(
                "SELECT " + pkCol + " FROM classes WHERE " + courseCol + " = :cid ORDER BY " + pkCol + " ASC",
                Map.of("cid", courseId)
        )) {
            Long cid = extractLongId(item);
            if (cid != null) {
                ids.add(cid);
            }
        }
        return ids;
    }

    @FunctionalInterface
    private interface SqlAction<T> {
        T run();
    }

    private <T> T runInTransaction(SqlAction<T> action) {
        return transactionTemplate.execute(status -> {
            try {
                return action.run();
            } catch (RuntimeException ex) {
                status.setRollbackOnly();
                throw ex;
            }
        });
    }

    private boolean isColumnNotNullWithoutDefault(String tableName, String columnName) {
        Object row = safeSingleResult(
                "SELECT COUNT(*) FROM information_schema.COLUMNS " +
                        "WHERE TABLE_SCHEMA = DATABASE() " +
                        "  AND TABLE_NAME = :tableName " +
                        "  AND COLUMN_NAME = :columnName " +
                        "  AND IS_NULLABLE = 'NO' " +
                        "  AND COLUMN_DEFAULT IS NULL " +
                        "  AND EXTRA NOT LIKE '%auto_increment%'",
                Map.of("tableName", tableName, "columnName", columnName)
        );
        return row != null && ((Number) row).longValue() > 0;
    }

    private Long firstIdFromTable(String tableName, String... idCandidates) {
        if (!tableExists(tableName)) {
            return null;
        }
        String idCol = firstExistingColumn(tableName, idCandidates);
        if (idCol == null) {
            return null;
        }
        Object val = safeSingleResult("SELECT " + idCol + " FROM " + tableName + " ORDER BY " + idCol + " ASC LIMIT 1");
        return val instanceof Number num ? num.longValue() : null;
    }

    private int countClassesHavingSubject(Long subjectId, Long specificClassId, Long courseId) {
        if (subjectId == null || !tableExists("classes")) {
            return 0;
        }
        String clsIdCol = firstExistingColumn("classes", "id_class", "class_id", "id");
        if (clsIdCol == null) {
            return 0;
        }

        Set<Long> matchedClassIds = new LinkedHashSet<>();

        String classJoinTable = firstExistingTable("class_subjects", "classes_subjects");
        if (classJoinTable != null) {
            String csClsCol = firstExistingColumn(classJoinTable, "class_id", "classes_id_class", "id_class");
            String csSubCol = firstExistingColumn(classJoinTable, "subject_id", "subjects_id_subject", "id_subject");
            if (csClsCol != null && csSubCol != null) {
                for (Object item : safeNativeQueryObjects(
                        "SELECT DISTINCT " + csClsCol + " FROM " + classJoinTable + " WHERE " + csSubCol + " = :sid",
                        Map.of("sid", subjectId)
                )) {
                    Long cid = extractLongId(item);
                    if (cid != null) {
                        matchedClassIds.add(cid);
                    }
                }
            }
        }

        if (matchedClassIds.isEmpty() && tableExists("courses")) {
            String cIdCol = firstExistingColumn("courses", "id_course", "course_id", "id");
            String clsCourseCol = firstExistingColumn("classes", "course_id", "courses_id_course", "id_course");
            if (cIdCol != null && clsCourseCol != null) {
                List<Long> courseIdsWithSubject = new ArrayList<>();
                String courseJoinTable = firstExistingTable("course_subjects", "courses_subjects");
                if (courseJoinTable != null) {
                    String jCourseCol = firstExistingColumn(courseJoinTable, "course_id", "courses_id_course", "id_course");
                    String jSubCol = firstExistingColumn(courseJoinTable, "subject_id", "subjects_id_subject", "id_subject");
                    if (jCourseCol != null && jSubCol != null) {
                        for (Object item : safeNativeQueryObjects(
                                "SELECT DISTINCT " + jCourseCol + " FROM " + courseJoinTable + " WHERE " + jSubCol + " = :sid",
                                Map.of("sid", subjectId)
                        )) {
                            Long cid = extractLongId(item);
                            if (cid != null) {
                                courseIdsWithSubject.add(cid);
                            }
                        }
                    }
                }
                String cSubCol = firstExistingColumn("courses", "subject_id", "subjects_id_subject", "id_subject");
                if (courseIdsWithSubject.isEmpty() && cSubCol != null) {
                    for (Object item : safeNativeQueryObjects(
                            "SELECT DISTINCT " + cIdCol + " FROM courses WHERE " + cSubCol + " = :sid",
                            Map.of("sid", subjectId)
                    )) {
                        Long cid = extractLongId(item);
                        if (cid != null) {
                            courseIdsWithSubject.add(cid);
                        }
                    }
                }
                if (!courseIdsWithSubject.isEmpty()) {
                    for (Long coId : courseIdsWithSubject) {
                        matchedClassIds.addAll(loadClassIdsOfCourse(coId));
                    }
                }
            }
        }

        if (specificClassId != null && specificClassId > 0) {
            return matchedClassIds.contains(specificClassId) ? 1 : 0;
        }
        if (courseId != null && courseId > 0) {
            Set<Long> courseClasses = new LinkedHashSet<>(loadClassIdsOfCourse(courseId));
            matchedClassIds.retainAll(courseClasses);
        }
        return matchedClassIds.size();
    }

    private List<AssignmentItem> loadAssignmentItems(int limit) {
        List<AssignmentItem> result = new ArrayList<>();

        String uIdCol = firstExistingColumn("users", "id_user", "id");
        String uNameCol = firstExistingColumn("users", "full_name", "username");
        String sIdCol = firstExistingColumn("subjects", "id_subject", "subject_id", "id");
        String sNameCol = firstExistingColumn("subjects", "subject_name", "name", "title");

        if (uIdCol == null || uNameCol == null || sIdCol == null || sNameCol == null) {
            return result;
        }

        Map<Long, String> teacherNameMap = new LinkedHashMap<>();
        for (Object[] r : safeNativeQueryList("SELECT " + uIdCol + ", COALESCE(" + uNameCol + ", username) FROM users")) {
            if (r[0] instanceof Number num) {
                teacherNameMap.put(num.longValue(), r[1] != null && !r[1].toString().isBlank() ? r[1].toString().trim() : ("GV #" + num.longValue()));
            }
        }

        Map<Long, String> subjectNameMap = new LinkedHashMap<>();
        for (Object[] r : safeNativeQueryList("SELECT " + sIdCol + ", " + sNameCol + " FROM subjects ORDER BY " + sIdCol + " ASC")) {
            if (r[0] instanceof Number num && r[1] != null) {
                subjectNameMap.put(num.longValue(), r[1].toString().trim());
            }
        }

        Map<Long, String> classNameMap = new LinkedHashMap<>();
        Map<Long, Long> classToCourseMap = new LinkedHashMap<>();
        if (tableExists("classes")) {
            String clIdCol = firstExistingColumn("classes", "id_class", "class_id", "id");
            String clNameCol = firstExistingColumn("classes", "class_name", "name", "title");
            String clCourseCol = firstExistingColumn("classes", "course_id", "courses_id_course", "id_course");
            if (clIdCol != null && clNameCol != null) {
                String sql = "SELECT " + clIdCol + ", " + clNameCol + ", " + (clCourseCol != null ? clCourseCol : "NULL") +
                        " FROM classes ORDER BY " + clIdCol + " ASC";
                for (Object[] r : safeNativeQueryList(sql)) {
                    if (r[0] instanceof Number cNum) {
                        long cid = cNum.longValue();
                        classNameMap.put(cid, r.length > 1 && r[1] != null ? r[1].toString().trim() : ("Lớp #" + cid));
                        if (r.length > 2 && r[2] instanceof Number coNum) {
                            classToCourseMap.put(cid, coNum.longValue());
                        }
                    }
                }
            }
        }

        Map<Long, String> courseNameMap = new LinkedHashMap<>();
        if (tableExists("courses")) {
            String coIdCol = firstExistingColumn("courses", "id_course", "course_id", "id");
            String coNameCol = firstExistingColumn("courses", "course_name", "name", "title");
            if (coIdCol != null && coNameCol != null) {
                for (Object[] r : safeNativeQueryList("SELECT " + coIdCol + ", " + coNameCol + " FROM courses ORDER BY " + coIdCol + " ASC")) {
                    if (r[0] instanceof Number coNum && r[1] != null) {
                        courseNameMap.put(coNum.longValue(), r[1].toString().trim());
                    }
                }
            }
        }


        Set<String> seenPairs = new LinkedHashSet<>();
        Map<String, Set<Long>> teacherClassAssignedSubjects = new LinkedHashMap<>();
        List<AssignmentItem> rawCstItems = new ArrayList<>();
        boolean hasAnyCstRow = false;

        if (tableExists("class_subject_teachers")) {
            ensureCreatedAtColumnOnTable("class_subject_teachers");
            String cstClsCol = firstExistingColumn("class_subject_teachers", "class_id", "classes_id_class", "id_class");
            String cstSubCol = firstExistingColumn("class_subject_teachers", "subject_id", "subjects_id_subject", "id_subject");
            String cstTchCol = firstExistingColumn("class_subject_teachers", "teacher_id", "users_id_user", "id_user");
            String cstCreatedCol = firstExistingColumn("class_subject_teachers", "created_at", "assigned_at");
            if (cstSubCol != null && cstTchCol != null) {
                String fallbackOrder = (cstClsCol != null ? cstClsCol + " ASC, " : "") + cstTchCol + " ASC, " + cstSubCol + " ASC";
                String orderBy = (cstCreatedCol != null)
                        ? cstCreatedCol + " ASC, " + fallbackOrder
                        : fallbackOrder;
                String sel = "SELECT " + cstTchCol + ", " + cstSubCol + ", " +
                        (cstClsCol != null ? cstClsCol : "NULL") +
                        " FROM class_subject_teachers ORDER BY " + orderBy + " LIMIT " + (limit * 10);
                for (Object[] r : safeNativeQueryList(sel)) {
                    if (r[0] instanceof Number tNum && r[1] instanceof Number sNum) {
                        hasAnyCstRow = true;
                        long tid = tNum.longValue();
                        long sid = sNum.longValue();
                        Long cid = (r.length > 2 && r[2] instanceof Number cNum) ? cNum.longValue() : null;
                        Long coId = cid != null ? classToCourseMap.get(cid) : null;

                        String key = tid + "_" + sid + "_" + (cid != null ? cid : 0L);
                        if (seenPairs.add(key)) {
                            String tName = teacherNameMap.getOrDefault(tid, "GV #" + tid);
                            String sName = subjectNameMap.getOrDefault(sid, "Môn #" + sid);
                            String cName = cid != null ? classNameMap.getOrDefault(cid, "Lớp #" + cid) : "";
                            String coName = coId != null ? courseNameMap.getOrDefault(coId, "Khóa #" + coId) : "";
                            int classCount = (cid != null) ? 1 : countClassesHavingSubject(sid, null, null);
                            rawCstItems.add(new AssignmentItem(tid, tName, coId, coName, cid, cName, sid, sName, classCount, String.valueOf(sid)));
                            if (cid != null) {
                                teacherClassAssignedSubjects
                                        .computeIfAbsent(tid + "_" + cid, k -> new LinkedHashSet<>())
                                        .add(sid);
                            }
                        }
                    }
                }
            }
        }

        // Gộp các môn của cùng một giáo viên trong cùng một lớp thành một dòng.
        // Chỉ ghi "Toàn bộ môn học" khi giáo viên được phân công đủ mọi môn có trong hệ thống
        // (đúng với danh sách môn hiện trong form); còn lại liệt kê tên từng môn đã chọn.
        Set<Long> allSubjectIdSet = new LinkedHashSet<>(subjectNameMap.keySet());
        Set<String> emittedCollapsedClassPairs = new LinkedHashSet<>();
        for (AssignmentItem item : rawCstItems) {
            if (item.classId() != null && item.classId() > 0) {
                String tcKey = item.teacherId() + "_" + item.classId();
                Set<Long> assignedSubs = teacherClassAssignedSubjects.getOrDefault(tcKey, Set.of());
                if (assignedSubs.size() > 1) {
                    if (emittedCollapsedClassPairs.add(tcKey)) {
                        boolean coversAll = !allSubjectIdSet.isEmpty() && assignedSubs.containsAll(allSubjectIdSet);
                        String label = coversAll
                                ? "Toàn bộ môn học"
                                : assignedSubs.stream()
                                .map(sid -> subjectNameMap.getOrDefault(sid, "Môn #" + sid))
                                .collect(Collectors.joining(", "));
                        String idsCsv = assignedSubs.stream().map(String::valueOf).collect(Collectors.joining(","));
                        result.add(new AssignmentItem(
                                item.teacherId(),
                                item.teacherName(),
                                item.courseId(),
                                item.courseName(),
                                item.classId(),
                                item.className(),
                                0L,
                                label,
                                1,
                                idsCsv
                        ));
                    }
                    continue;
                }
            }
            result.add(item);
        }

        if (!hasAnyCstRow) {
            String tsUserCol = firstExistingColumn("teacher_subjects", "teacher_id", "users_id_user", "id_user");
            String tsSubCol = firstExistingColumn("teacher_subjects", "subject_id", "subjects_id_subject", "id_subject");
            if (tsUserCol != null && tsSubCol != null) {
                for (Object[] r : safeNativeQueryList("SELECT DISTINCT " + tsUserCol + ", " + tsSubCol + " FROM teacher_subjects ORDER BY " + tsUserCol + " ASC, " + tsSubCol + " ASC LIMIT " + limit)) {
                    if (r[0] instanceof Number tNum && r[1] instanceof Number sNum) {
                        long tid = tNum.longValue();
                        long sid = sNum.longValue();
                        String key = tid + "_" + sid + "_0";
                        if (seenPairs.add(key)) {
                            String tName = teacherNameMap.getOrDefault(tid, "GV #" + tid);
                            String sName = subjectNameMap.getOrDefault(sid, "Môn #" + sid);
                            int classCount = countClassesHavingSubject(sid, null, null);
                            result.add(new AssignmentItem(tid, tName, null, "", null, "", sid, sName, classCount, String.valueOf(sid)));
                        }
                    }
                }
            }
        }

        return result.size() > limit ? result.subList(0, limit) : result;
    }

    private List<TeacherOption> loadTeachers() {
        List<TeacherOption> list = new ArrayList<>();
        String uIdCol = firstExistingColumn("users", "id_user", "id");
        String uNameCol = firstExistingColumn("users", "full_name", "username");
        if (uIdCol == null || uNameCol == null) {
            return list;
        }
        List<Object[]> rows = safeNativeQueryList(
                "SELECT DISTINCT u." + uIdCol + ", CONCAT(COALESCE(u." + uNameCol + ", u.username), ' (', u.username, ')') " +
                        "FROM users u " +
                        "JOIN user_roles ur ON ur.users_id_user = u." + uIdCol + " " +
                        "JOIN roles r ON r.id_roles = ur.roles_id_roles " +
                        "WHERE UPPER(r.role_name) = 'TEACHER' " +
                        "ORDER BY u." + uIdCol + " ASC"
        );
        for (Object[] r : rows) {
            if (r[0] != null) {
                list.add(new TeacherOption(((Number) r[0]).longValue(), r[1] != null ? r[1].toString() : ("GV #" + r[0])));
            }
        }
        return list;
    }

    private List<SubjectOption> loadSubjects() {
        return loadSimpleOptions("subjects", List.of("id_subject", "subject_id", "id"), List.of("subject_name", "name", "title"), "Môn học");
    }

    private List<SubjectDeptOption> loadSubjectsWithDepartment() {
        List<SubjectDeptOption> list = new ArrayList<>();
        if (!tableExists("subjects")) {
            return list;
        }
        String idCol = firstExistingColumn("subjects", "id_subject", "subject_id", "id");
        String nameCol = firstExistingColumn("subjects", "subject_name", "name", "title");
        String deptCol = firstExistingColumn("subjects", "department_id", "departments_id_department", "id_department");
        if (idCol == null || nameCol == null) {
            return list;
        }
        String sql = "SELECT " + idCol + ", " + nameCol + ", " + (deptCol != null ? deptCol : "NULL") +
                " FROM subjects ORDER BY " + idCol + " ASC";
        List<Object[]> rows = safeNativeQueryList(sql);
        for (Object[] r : rows) {
            if (r[0] instanceof Number idNum) {
                long idVal = idNum.longValue();
                String label = r.length > 1 && r[1] != null ? r[1].toString() : ("Môn học #" + idVal);
                Long deptId = (r.length > 2 && r[2] instanceof Number dNum) ? dNum.longValue() : null;
                list.add(new SubjectDeptOption(idVal, label, deptId));
            }
        }
        return list;
    }

    private List<DepartmentOption> loadDepartments() {
        return loadSimpleOptions("departments", List.of("id_department", "department_id", "id"), List.of("department_name", "name", "title"), "Khoa");
    }

    private List<CourseOption> loadCourses() {
        return loadSimpleOptions("courses", List.of("id_course", "course_id", "id"), List.of("course_name", "name", "title"), "Khóa học");
    }

    private List<ClassOption> loadClasses() {
        return loadSimpleOptions("classes", List.of("id_class", "class_id", "id"), List.of("class_name", "name", "title"), "Lớp học");
    }

    @SuppressWarnings("unchecked")
    private <T> List<T> loadSimpleOptions(String table, List<String> idCandidates, List<String> nameCandidates, String prefix) {
        List<T> list = new ArrayList<>();
        if (!tableExists(table)) {
            return list;
        }
        String idCol = firstExistingColumn(table, idCandidates.toArray(new String[0]));
        String nameCol = firstExistingColumn(table, nameCandidates.toArray(new String[0]));
        if (idCol == null || nameCol == null) {
            return list;
        }
        List<Object[]> rows = safeNativeQueryList("SELECT " + idCol + ", " + nameCol + " FROM " + table + " ORDER BY " + idCol + " ASC");
        for (Object[] r : rows) {
            if (r[0] != null) {
                long idVal = ((Number) r[0]).longValue();
                String label = r[1] != null ? r[1].toString() : (prefix + " #" + idVal);
                if (prefix.equals("Môn học")) {
                    list.add((T) new SubjectOption(idVal, label));
                } else if (prefix.equals("Khoa")) {
                    list.add((T) new DepartmentOption(idVal, label));
                } else if (prefix.equals("Lớp học")) {
                    list.add((T) new ClassOption(idVal, label));
                } else {
                    list.add((T) new CourseOption(idVal, label));
                }
            }
        }
        return list;
    }

    private boolean tableExists(String tableName) {
        Object cnt = safeSingleResult(
                "SELECT COUNT(*) FROM information_schema.TABLES " +
                        "WHERE TABLE_SCHEMA = DATABASE() " +
                        "  AND TABLE_NAME = :tableName",
                Map.of("tableName", tableName)
        );
        return cnt != null && ((Number) cnt).longValue() > 0;
    }

    private String firstExistingColumn(String tableName, String... candidates) {
        for (String col : candidates) {
            Object cnt = safeSingleResult(
                    "SELECT COUNT(*) FROM information_schema.COLUMNS " +
                            "WHERE TABLE_SCHEMA = DATABASE() " +
                            "  AND TABLE_NAME = :tableName " +
                            "  AND COLUMN_NAME = :columnName",
                    Map.of("tableName", tableName, "columnName", col)
            );
            if (cnt != null && ((Number) cnt).longValue() > 0) {
                return col;
            }
        }
        return null;
    }

    private int executeNativeUpdate(String sql, List<Object> params) {
        try {
            return runInTransaction(() -> {
                var q = entityManager.createNativeQuery(sql);
                for (int i = 0; i < params.size(); i++) {
                    q.setParameter(i + 1, params.get(i));
                }
                return q.executeUpdate();
            });
        } catch (Exception ignored) {
            return 0;
        }
    }

    private long countByRole(String roleName) {
        Object res = safeSingleResult(
                "SELECT COUNT(DISTINCT ur.users_id_user) " +
                        "FROM roles r " +
                        "LEFT JOIN user_roles ur ON ur.roles_id_roles = r.id_roles " +
                        "WHERE UPPER(r.role_name) = :roleName",
                Map.of("roleName", roleName.toUpperCase())
        );
        return res != null ? ((Number) res).longValue() : 0L;
    }

    private long countTableSafe(String tableName) {
        if (!tableExists(tableName)) {
            return 0L;
        }
        Object res = safeSingleResult("SELECT COUNT(*) FROM " + tableName);
        return res != null ? ((Number) res).longValue() : 0L;
    }

    private long countActiveExamsSafe() {
        if (!tableExists("exams")) {
            return 0L;
        }
        String statusCol = firstExistingColumn("exams", "status");
        if (statusCol != null) {
            Object cntExams = safeSingleResult(
                    "SELECT COUNT(*) FROM exams " +
                            "WHERE LOWER(COALESCE(CAST(" + statusCol + " AS CHAR), '')) IN ('active', 'ongoing', 'open', 'running', '1', 'dang dien ra', 'đang diễn ra')"
            );
            if (cntExams != null) {
                return ((Number) cntExams).longValue();
            }
        }
        return countTableSafe("exams");
    }

    @SuppressWarnings("unchecked")
    private List<Object> safeNativeQueryObjects(String sql, Map<String, Object> params) {
        try {
            var q = entityManager.createNativeQuery(sql);
            params.forEach(q::setParameter);
            return q.getResultList();
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private List<Object[]> safeNativeQueryList(String sql) {
        return safeNativeQueryList(sql, Map.of());
    }

    @SuppressWarnings("unchecked")
    private List<Object[]> safeNativeQueryList(String sql, Map<String, Object> params) {
        try {
            var q = entityManager.createNativeQuery(sql);
            params.forEach(q::setParameter);
            return q.getResultList();
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private Object safeSingleResult(String sql) {
        return safeSingleResult(sql, Map.of());
    }

    private Object safeSingleResult(String sql, Map<String, Object> params) {
        try {
            var q = entityManager.createNativeQuery(sql);
            params.forEach(q::setParameter);
            List<?> res = q.getResultList();
            return res.isEmpty() ? null : res.get(0);
        } catch (Exception ignored) {
            return null;
        }
    }
}