package com.smartedu.smartedu.academic.controller;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.security.core.Authentication;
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

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Controller
@RequestMapping("/academic")
public class AcademicController {

    @PersistenceContext
    private EntityManager entityManager;

    private final TransactionTemplate transactionTemplate;

    public AcademicController(PlatformTransactionManager transactionManager) {
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public record TeacherOption(Long id, String label) {
    }

    public record SubjectOption(Long id, String label) {
    }

    public record DepartmentOption(Long id, String label) {
    }

    public record CourseOption(Long id, String label) {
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

        populateCommonModel(authentication, model, "overview");
        return "academic/dashboard";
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

    private void populateCommonModel(Authentication authentication, Model model, String activeMenu) {
        model.addAttribute("currentUser", authentication != null ? authentication.getName() : "academic");
        model.addAttribute("activeMenu", activeMenu);

        long staffCount = countByRole("ACADEMIC_STAFF");
        long teacherCount = countByRole("TEACHER");
        long studentCount = countByRole("STUDENT");

        long courseCount = countTableSafe("courses");
        long classCount = countTableSafe("classes");
        long subjectCount = countTableSafe("subjects");
        long departmentCount = countTableSafe("departments");
        long examCount = countTableSafe("exams");
        long activeExams = countActiveExamsSafe();

        List<Object[]> courseRows = safeNativeQueryList("SELECT * FROM courses LIMIT 100");
        List<Object[]> classRows = safeNativeQueryList("SELECT * FROM classes LIMIT 100");
        List<Object[]> subjectRows = safeNativeQueryList("SELECT * FROM subjects LIMIT 100");
        List<Object[]> departmentRows = safeNativeQueryList("SELECT * FROM departments LIMIT 100");
        List<Object[]> examRows = safeNativeQueryList("SELECT * FROM exams LIMIT 100");
        List<Object[]> assignmentRows = loadTeachingAssignments(100);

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
        model.addAttribute("subjectRows", subjectRows);
        model.addAttribute("departmentRows", departmentRows);
        model.addAttribute("examRows", examRows);
        model.addAttribute("assignmentRows", assignmentRows);

        model.addAttribute("teacherOptions", loadTeachers());
        model.addAttribute("subjectOptions", loadSubjects());
        model.addAttribute("departmentOptions", loadDepartments());
        model.addAttribute("courseOptions", loadCourses());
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
                                   @RequestParam(required = false, defaultValue = "") String departmentCode,
                                   RedirectAttributes redirectAttributes) {
        String cleanName = departmentName != null ? departmentName.trim() : "";
        if (cleanName.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Vui lòng nhập tên Khoa / Bộ môn.");
            return "redirect:/academic/departments";
        }

        List<String> cols = new ArrayList<>();
        List<String> placeholders = new ArrayList<>();
        List<Object> params = new ArrayList<>();

        String codeCol = firstExistingColumn("departments", "department_code", "code");
        if (codeCol != null && departmentCode != null && !departmentCode.isBlank()) {
            cols.add(codeCol);
            placeholders.add("?");
            params.add(departmentCode.trim());
        }

        String nameCol = firstExistingColumn("departments", "department_name", "name", "title");
        if (nameCol != null) {
            cols.add(nameCol);
            placeholders.add("?");
            params.add(cleanName);
        }

        if (cols.isEmpty()) {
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
            params.add("KCH");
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
        if (statusCol != null) {
            cols.add(statusCol);
            placeholders.add("?");
            params.add(1);
        }

        String createdCol = firstExistingColumn("departments", "created_at");
        if (createdCol != null) {
            cols.add(createdCol);
            placeholders.add("?");
            params.add(Timestamp.valueOf(LocalDateTime.now()));
        }

        String updatedCol = firstExistingColumn("departments", "updated_at");
        if (updatedCol != null) {
            cols.add(updatedCol);
            placeholders.add("?");
            params.add(Timestamp.valueOf(LocalDateTime.now()));
        }

        if (cols.isEmpty()) {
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

    @PostMapping("/courses/create")
    @Transactional
    public String createCourse(@RequestParam String courseName,
                               @RequestParam(required = false, defaultValue = "") String courseCode,
                               @RequestParam(required = false) Long subjectId,
                               @RequestParam(required = false, defaultValue = "") String description,
                               RedirectAttributes redirectAttributes) {
        String cleanName = courseName != null ? courseName.trim() : "";
        if (cleanName.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Vui lòng nhập tên khóa học.");
            return "redirect:/academic/courses";
        }

        String cleanCode = (courseCode != null && !courseCode.isBlank())
                ? courseCode.trim()
                : ("CRS-" + System.currentTimeMillis());

        List<String> cols = new ArrayList<>();
        List<String> placeholders = new ArrayList<>();
        List<Object> params = new ArrayList<>();

        String codeCol = firstExistingColumn("courses", "course_code", "code");
        if (codeCol != null) {
            cols.add(codeCol);
            placeholders.add("?");
            params.add(cleanCode);
        }

        String nameCol = firstExistingColumn("courses", "course_name", "name", "title");
        if (nameCol != null) {
            cols.add(nameCol);
            placeholders.add("?");
            params.add(cleanName);
        }

        String descCol = firstExistingColumn("courses", "description", "note", "content");
        if (descCol != null) {
            cols.add(descCol);
            placeholders.add("?");
            params.add(description != null ? description.trim() : "");
        }

        String subCol = firstExistingColumn("courses", "subject_id", "subjects_id_subject", "id_subject");
        if (subCol != null) {
            cols.add(subCol);
            placeholders.add("?");
            params.add(subjectId);
        }

        String statusCol = firstExistingColumn("courses", "status", "active");
        if (statusCol != null) {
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

        if (cols.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy cột phù hợp trong bảng courses.");
            return "redirect:/academic/courses";
        }

        String sql = "INSERT INTO courses (" + String.join(", ", cols) + ") VALUES (" + String.join(", ", placeholders) + ")";
        try {
            var q = entityManager.createNativeQuery(sql);
            for (int i = 0; i < params.size(); i++) {
                q.setParameter(i + 1, params.get(i));
            }
            int updated = q.executeUpdate();
            if (updated > 0) {
                redirectAttributes.addFlashAttribute("successMessage", "Đã thêm khóa học '" + cleanName + "' (" + cleanCode + ").");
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

    @PostMapping("/classes/create")
    @Transactional
    public String createClass(@RequestParam String className,
                              @RequestParam(required = false, defaultValue = "") String classCode,
                              @RequestParam(required = false) Long courseId,
                              @RequestParam(required = false) Long teacherId,
                              RedirectAttributes redirectAttributes) {
        String cleanName = className != null ? className.trim() : "";
        if (cleanName.isEmpty()) {
            redirectAttributes.addFlashAttribute("errorMessage", "Vui lòng nhập tên lớp học.");
            return "redirect:/academic/classes";
        }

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
        if (codeCol != null && classCode != null && !classCode.isBlank()) {
            cols.add(codeCol);
            placeholders.add("?");
            params.add(classCode.trim());
        }

        String courseCol = firstExistingColumn("classes", "course_id", "courses_id_course", "id_course");
        if (courseCol != null && courseId != null) {
            cols.add(courseCol);
            placeholders.add("?");
            params.add(courseId);
        }

        String teacherCol = firstExistingColumn("classes", "teacher_id", "users_id_user", "id_user");
        if (teacherCol != null && teacherId != null) {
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

    @PostMapping("/assignments/assign")
    @Transactional
    public String assignTeaching(@RequestParam Long teacherId,
                                 @RequestParam(required = false) Long subjectId,
                                 @RequestParam(required = false) Long departmentId,
                                 @RequestParam(required = false) Long classId,
                                 RedirectAttributes redirectAttributes) {
        if (teacherId == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Vui lòng chọn giáo viên cần phân công.");
            return "redirect:/academic/assignments";
        }

        boolean done = false;

        if (subjectId != null && tableExists("teacher_subjects")) {
            String tCol = firstExistingColumn("teacher_subjects", "teacher_id", "users_id_user", "id_user");
            String sCol = firstExistingColumn("teacher_subjects", "subject_id", "subjects_id_subject", "id_subject");
            if (tCol != null && sCol != null) {
                String sql = "INSERT IGNORE INTO teacher_subjects (" + tCol + ", " + sCol + ") VALUES (?, ?)";
                done = executeNativeUpdate(sql, List.of(teacherId, subjectId)) > 0;
            }
        }

        if (!done && departmentId != null && tableExists("teacher_departments")) {
            String tCol = firstExistingColumn("teacher_departments", "teacher_id", "users_id_user", "id_user");
            String dCol = firstExistingColumn("teacher_departments", "department_id", "departments_id_department", "id_department");
            if (tCol != null && dCol != null) {
                String sql = "INSERT IGNORE INTO teacher_departments (" + tCol + ", " + dCol + ") VALUES (?, ?)";
                done = executeNativeUpdate(sql, List.of(teacherId, departmentId)) > 0;
            }
        }

        if (!done && classId != null && tableExists("classes")) {
            String tCol = firstExistingColumn("classes", "teacher_id", "users_id_user", "id_user");
            String pkCol = firstExistingColumn("classes", "id", "id_class", "class_id");
            if (tCol != null && pkCol != null) {
                String sql = "UPDATE classes SET " + tCol + " = ? WHERE " + pkCol + " = ?";
                done = executeNativeUpdate(sql, List.of(teacherId, classId)) > 0;
            }
        }

        if (done) {
            redirectAttributes.addFlashAttribute("successMessage", "Đã cập nhật phân công giảng dạy thành công.");
        } else {
            redirectAttributes.addFlashAttribute("errorMessage", "Vui lòng chọn môn học / khoa / lớp hợp lệ để lưu phân công.");
        }
        return "redirect:/academic/assignments";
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
                        "  AND TABLE_NAME = '" + tableName.replace("'", "''") + "' " +
                        "  AND COLUMN_NAME = '" + columnName.replace("'", "''") + "' " +
                        "  AND IS_NULLABLE = 'NO' " +
                        "  AND COLUMN_DEFAULT IS NULL " +
                        "  AND EXTRA NOT LIKE '%auto_increment%'"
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

    private List<Object[]> loadTeachingAssignments(int limit) {
        List<Object[]> result = new ArrayList<>();

        String tsUserCol = firstExistingColumn("teacher_subjects", "teacher_id", "users_id_user", "id_user");
        String tsSubCol = firstExistingColumn("teacher_subjects", "subject_id", "subjects_id_subject", "id_subject");
        String uIdCol = firstExistingColumn("users", "id_user", "id");
        String uNameCol = firstExistingColumn("users", "full_name", "username");
        String sIdCol = firstExistingColumn("subjects", "id_subject", "subject_id", "id");
        String sNameCol = firstExistingColumn("subjects", "subject_name", "name", "title");

        if (tsUserCol != null && tsSubCol != null && uIdCol != null && uNameCol != null && sIdCol != null && sNameCol != null) {
            List<Object[]> rows = safeNativeQueryList(
                    "SELECT u." + uNameCol + ", s." + sNameCol + ", 'Môn học' " +
                            "FROM teacher_subjects ts " +
                            "JOIN users u ON u." + uIdCol + " = ts." + tsUserCol + " " +
                            "JOIN subjects s ON s." + sIdCol + " = ts." + tsSubCol + " " +
                            "LIMIT " + limit
            );
            result.addAll(rows);
        }

        String tdUserCol = firstExistingColumn("teacher_departments", "teacher_id", "users_id_user", "id_user");
        String tdDepCol = firstExistingColumn("teacher_departments", "department_id", "departments_id_department", "id_department");
        String dIdCol = firstExistingColumn("departments", "id_department", "department_id", "id");
        String dNameCol = firstExistingColumn("departments", "department_name", "name", "title");

        if (tdUserCol != null && tdDepCol != null && uIdCol != null && uNameCol != null && dIdCol != null && dNameCol != null) {
            List<Object[]> rows = safeNativeQueryList(
                    "SELECT u." + uNameCol + ", d." + dNameCol + ", 'Khoa / Bộ môn' " +
                            "FROM teacher_departments td " +
                            "JOIN users u ON u." + uIdCol + " = td." + tdUserCol + " " +
                            "JOIN departments d ON d." + dIdCol + " = td." + tdDepCol + " " +
                            "LIMIT " + limit
            );
            result.addAll(rows);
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

    private List<DepartmentOption> loadDepartments() {
        return loadSimpleOptions("departments", List.of("id_department", "department_id", "id"), List.of("department_name", "name", "title"), "Khoa");
    }

    private List<CourseOption> loadCourses() {
        return loadSimpleOptions("courses", List.of("id_course", "course_id", "id"), List.of("course_name", "name", "title"), "Khóa học");
    }

    @SuppressWarnings("unchecked")
    private <T> List<T> loadSimpleOptions(String table, List<String> idCandidates, List<String> nameCandidates, String prefix) {
        List<T> list = new ArrayList<>();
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
                        "  AND TABLE_NAME = '" + tableName.replace("'", "''") + "'"
        );
        return cnt != null && ((Number) cnt).longValue() > 0;
    }

    private String firstExistingColumn(String tableName, String... candidates) {
        for (String col : candidates) {
            Object cnt = safeSingleResult(
                    "SELECT COUNT(*) FROM information_schema.COLUMNS " +
                            "WHERE TABLE_SCHEMA = DATABASE() " +
                            "  AND TABLE_NAME = '" + tableName.replace("'", "''") + "' " +
                            "  AND COLUMN_NAME = '" + col.replace("'", "''") + "'"
            );
            if (cnt != null && ((Number) cnt).longValue() > 0) {
                return col;
            }
        }
        return null;
    }

    private int executeNativeUpdate(String sql, List<Object> params) {
        try {
            var q = entityManager.createNativeQuery(sql);
            for (int i = 0; i < params.size(); i++) {
                q.setParameter(i + 1, params.get(i));
            }
            return q.executeUpdate();
        } catch (Exception ignored) {
            return 0;
        }
    }

    private long countByRole(String roleName) {
        Object res = safeSingleResult(
                "SELECT COUNT(DISTINCT ur.users_id_user) " +
                        "FROM roles r " +
                        "LEFT JOIN user_roles ur ON ur.roles_id_roles = r.id_roles " +
                        "WHERE UPPER(r.role_name) = '" + roleName.replace("'", "''") + "'"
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