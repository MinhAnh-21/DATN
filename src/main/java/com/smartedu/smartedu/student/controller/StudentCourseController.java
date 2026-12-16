package com.smartedu.smartedu.student.controller;

import com.smartedu.smartedu.student.repository.EnrollmentRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.security.Principal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Trang "Khóa học" của học sinh: xem toàn bộ khóa học, xem chi tiết và đăng ký.
 * Mỗi học sinh chỉ được đăng ký 1 khóa học (bảng course_registrations, khóa duy nhất theo student_id).
 */
@Controller
@RequestMapping("/student/courses")
public class StudentCourseController {

    @PersistenceContext
    private EntityManager entityManager;

    private final EnrollmentRepository enrollmentRepository;

    public StudentCourseController(EnrollmentRepository enrollmentRepository) {
        this.enrollmentRepository = enrollmentRepository;
    }

    @GetMapping({"", "/"})
    public String courses(Model model, Principal principal) {
        Object[] user = currentUser(principal);
        Integer studentId = (Integer) user[0];
        String fullName = (String) user[1];
        String loginName = (String) user[2];

        boolean tableReady = registrationTableExists();
        Integer registeredCourseId = null;
        String registeredAt = null;
        if (tableReady && studentId != null) {
            List<?> reg = entityManager.createNativeQuery(
                            "SELECT course_id, registered_at FROM course_registrations WHERE student_id = :sId LIMIT 1")
                    .setParameter("sId", studentId)
                    .getResultList();
            if (!reg.isEmpty()) {
                Object[] r = (Object[]) reg.get(0);
                registeredCourseId = r[0] != null ? ((Number) r[0]).intValue() : null;
                registeredAt = formatDateTime(r[1]);
            }
        }

        List<Map<String, Object>> courses = new ArrayList<>();
        List<?> rows = entityManager.createNativeQuery(
                        "SELECT co.id_course, co.course_code, co.course_name, co.description, d.department_name "
                                + "FROM courses co LEFT JOIN departments d ON d.id_department = co.department_id "
                                + "ORDER BY co.id_course")
                .getResultList();
        String registeredCourseName = null;
        for (Object raw : rows) {
            Object[] r = (Object[]) raw;
            int courseId = ((Number) r[0]).intValue();
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("id", courseId);
            c.put("code", str(r[1]));
            c.put("name", str(r[2]));
            c.put("description", r[3] != null && !String.valueOf(r[3]).isBlank() ? String.valueOf(r[3]) : "Chưa có mô tả.");
            c.put("department", r[4] != null ? String.valueOf(r[4]) : "-");
            List<String> subjects = loadSubjects(courseId);
            c.put("subjects", subjects);
            c.put("subjectCount", subjects.size());
            List<Map<String, Object>> classes = loadClasses(courseId);
            c.put("classes", classes);
            c.put("classCount", classes.size());
            c.put("registrationCount", tableReady ? countRegistrations(courseId) : 0L);
            boolean mine = registeredCourseId != null && registeredCourseId == courseId;
            c.put("registered", mine);
            if (mine) registeredCourseName = str(r[2]);
            courses.add(c);
        }

        model.addAttribute("courses", courses);
        model.addAttribute("registeredCourseId", registeredCourseId);
        model.addAttribute("registeredCourseName", registeredCourseName);
        model.addAttribute("registeredAt", registeredAt);
        model.addAttribute("registrationReady", tableReady);
        model.addAttribute("currentUser", loginName);
        model.addAttribute("currentUserFullName", fullName);
        model.addAttribute("currentUserRole", "STUDENT");
        model.addAttribute("currentUserRoleLabel", "Học sinh");
        model.addAttribute("currentUserAvatarInitial",
                fullName.isBlank() ? "S" : fullName.trim().substring(0, 1).toUpperCase(Locale.ROOT));
        return "student/courses";
    }

    @PostMapping("/register")
    @Transactional
    public String register(@RequestParam(value = "courseId", required = false) Integer courseId,
                           Principal principal,
                           RedirectAttributes ra) {
        if (courseId == null) {
            ra.addFlashAttribute("errorMessage", "Thiếu khóa học cần đăng ký.");
            return "redirect:/student/courses";
        }
        if (!registrationTableExists()) {
            ra.addFlashAttribute("errorMessage", "Hệ thống chưa có bảng course_registrations. Vui lòng chạy file SQL tạo bảng trước.");
            return "redirect:/student/courses";
        }
        Integer studentId = (Integer) currentUser(principal)[0];
        if (studentId == null) {
            ra.addFlashAttribute("errorMessage", "Không xác định được tài khoản học sinh.");
            return "redirect:/student/courses";
        }
        List<?> course = entityManager.createNativeQuery("SELECT course_name FROM courses WHERE id_course = :cId")
                .setParameter("cId", courseId)
                .getResultList();
        if (course.isEmpty()) {
            ra.addFlashAttribute("errorMessage", "Không tìm thấy khóa học cần đăng ký.");
            return "redirect:/student/courses";
        }
        String courseName = str(course.get(0));

        List<?> existing = entityManager.createNativeQuery(
                        "SELECT r.course_id, co.course_name FROM course_registrations r "
                                + "LEFT JOIN courses co ON co.id_course = r.course_id WHERE r.student_id = :sId LIMIT 1")
                .setParameter("sId", studentId)
                .getResultList();
        if (!existing.isEmpty()) {
            Object[] e = (Object[]) existing.get(0);
            if (e[0] != null && ((Number) e[0]).intValue() == courseId) {
                ra.addFlashAttribute("successMessage", "Bạn đã đăng ký khóa học \"" + courseName + "\" trước đó.");
            } else {
                ra.addFlashAttribute("errorMessage", "Bạn đã đăng ký khóa học \"" + str(e[1])
                        + "\". Mỗi học sinh chỉ được đăng ký 1 khóa học duy nhất.");
            }
            return "redirect:/student/courses";
        }

        try {
            entityManager.createNativeQuery(
                            "INSERT INTO course_registrations (student_id, course_id, status, registered_at) "
                                    + "VALUES (:sId, :cId, 'REGISTERED', NOW())")
                    .setParameter("sId", studentId)
                    .setParameter("cId", courseId)
                    .executeUpdate();
            ra.addFlashAttribute("successMessage", "Đăng ký khóa học \"" + courseName + "\" thành công.");
        } catch (Exception ex) {
            ra.addFlashAttribute("errorMessage", "Không thể đăng ký khóa học. Mỗi học sinh chỉ được đăng ký 1 khóa học duy nhất.");
        }
        return "redirect:/student/courses";
    }

    private Object[] currentUser(Principal principal) {
        String loginName = (principal != null && principal.getName() != null) ? principal.getName() : "student";
        Integer studentId = null;
        String fullName = loginName;
        List<Object[]> userRows = enrollmentRepository.findUserRowByLogin(loginName);
        if (userRows != null && !userRows.isEmpty()) {
            Object[] u = userRows.get(0);
            if (u.length > 0 && u[0] != null) studentId = ((Number) u[0]).intValue();
            if (u.length > 2 && u[2] != null && !String.valueOf(u[2]).trim().isEmpty()) fullName = String.valueOf(u[2]);
        }
        return new Object[]{studentId, fullName, loginName};
    }

    private boolean registrationTableExists() {
        try {
            Object n = entityManager.createNativeQuery(
                            "SELECT COUNT(*) FROM information_schema.tables "
                                    + "WHERE table_schema = DATABASE() AND table_name = 'course_registrations'")
                    .getSingleResult();
            return n != null && ((Number) n).longValue() > 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    private long countRegistrations(int courseId) {
        try {
            // Đếm học sinh không trùng: đã đăng ký khóa học, hoặc đang học trong một lớp thuộc khóa này.
            Object n = entityManager.createNativeQuery(
                            "SELECT COUNT(DISTINCT x.student_id) FROM ( "
                                    + "  SELECT r.student_id FROM course_registrations r WHERE r.course_id = :cId "
                                    + "  UNION "
                                    + "  SELECT ce.student_id FROM class_enrollments ce "
                                    + "    JOIN classes c ON c.id_class = ce.class_id WHERE c.course_id = :cId "
                                    + ") x")
                    .setParameter("cId", courseId)
                    .getSingleResult();
            return n != null ? ((Number) n).longValue() : 0L;
        } catch (Exception ignored) {
            try {
                Object n = entityManager.createNativeQuery(
                                "SELECT COUNT(DISTINCT ce.student_id) FROM class_enrollments ce "
                                        + "JOIN classes c ON c.id_class = ce.class_id WHERE c.course_id = :cId")
                        .setParameter("cId", courseId)
                        .getSingleResult();
                return n != null ? ((Number) n).longValue() : 0L;
            } catch (Exception ignored2) {
                return 0L;
            }
        }
    }

    private List<String> loadSubjects(int courseId) {
        List<String> out = new ArrayList<>();
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT s.subject_name FROM course_subjects cs "
                                    + "JOIN subjects s ON s.id_subject = cs.subject_id "
                                    + "WHERE cs.course_id = :cId ORDER BY s.subject_name")
                    .setParameter("cId", courseId)
                    .getResultList();
            for (Object o : rows) if (o != null) out.add(String.valueOf(o));
        } catch (Exception ignored) {
        }
        return out;
    }

    private List<Map<String, Object>> loadClasses(int courseId) {
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT c.class_name, u.full_name, c.start_date, c.end_date FROM classes c "
                                    + "LEFT JOIN users u ON u.id_user = c.teacher_id "
                                    + "WHERE c.course_id = :cId ORDER BY c.id_class")
                    .setParameter("cId", courseId)
                    .getResultList();
            for (Object raw : rows) {
                Object[] r = (Object[]) raw;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", str(r[0]));
                m.put("teacher", r[1] != null ? String.valueOf(r[1]) : "-");
                m.put("period", formatDate(r[2]) + " - " + formatDate(r[3]));
                out.add(m);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static String str(Object o) {
        return o != null ? String.valueOf(o) : "-";
    }

    private static String formatDate(Object o) {
        if (o == null) return "?";
        String s = String.valueOf(o);
        if (s.length() >= 10 && s.charAt(4) == '-') return s.substring(8, 10) + "/" + s.substring(5, 7) + "/" + s.substring(0, 4);
        return s;
    }

    private static String formatDateTime(Object o) {
        if (o == null) return null;
        String s = String.valueOf(o);
        if (s.length() >= 16 && s.charAt(4) == '-') return formatDate(s) + " " + s.substring(11, 16);
        return s;
    }
}
