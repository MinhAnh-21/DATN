package com.smartedu.smartedu.student.controller;

import com.smartedu.smartedu.student.repository.EnrollmentRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.security.Principal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Trang học sinh: "Lớp học của tôi" và trang chi tiết môn học
 * (danh sách bạn học, danh sách bài học, điểm số của môn đó).
 */
@Controller
@RequestMapping("/student")
public class StudentClassController {

    private static final DateTimeFormatter VN_DATE_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final DateTimeFormatter VN_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final EnrollmentRepository enrollmentRepository;

    @PersistenceContext
    private EntityManager entityManager;

    public StudentClassController(EnrollmentRepository enrollmentRepository) {
        this.enrollmentRepository = enrollmentRepository;
    }

    // ===================== LỚP HỌC CỦA TÔI =====================
    @GetMapping("/classes")
    public String myClasses(Model model, Principal principal) {
        StudentCtx ctx = resolveStudent(principal);
        List<Map<String, Object>> classes = new ArrayList<>();
        if (ctx.studentId != null) {
            List<Object[]> rows = enrollmentRepository.findEnrolledClassesByStudentId(ctx.studentId);
            List<Integer> seen = new ArrayList<>();
            for (Object[] r : rows) {
                Integer classId = r[0] != null ? ((Number) r[0]).intValue() : null;
                if (classId == null || seen.contains(classId)) continue;
                seen.add(classId);
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("classId", classId);
                item.put("className", r[1] != null ? String.valueOf(r[1]) : "-");
                item.put("period", formatDate(r[2]) + " - " + formatDate(r[3]));
                item.put("courseName", r[4] != null ? String.valueOf(r[4]) : "-");
                item.put("teacherName", r[5] != null ? String.valueOf(r[5]) : "-");
                item.put("enrolledAt", formatDateTime(r[6]));
                item.put("studentCount", countLong(
                        "SELECT COUNT(DISTINCT student_id) FROM class_enrollments WHERE class_id = :cId", classId));
                classes.add(item);
            }
        }
        populateHeader(model, ctx, "classes");
        model.addAttribute("myClasses", classes);
        return "student/classes";
    }

    // ===================== CHI TIẾT MÔN HỌC =====================
    @GetMapping("/subject")
    public String subjectDetail(@RequestParam("classId") Integer classId,
                                @RequestParam("subjectId") Integer subjectId,
                                @RequestParam(value = "tab", required = false) String tab,
                                Model model, Principal principal,
                                RedirectAttributes ra) {
        StudentCtx ctx = resolveStudent(principal);
        if (ctx.studentId == null || classId == null || subjectId == null
                || countLong("SELECT COUNT(*) FROM class_enrollments WHERE class_id = :cId AND student_id = "
                + ctx.studentId, classId) == 0) {
            ra.addFlashAttribute("errorMessage", "Bạn không thuộc lớp học này.");
            return "redirect:/student/dashboard";
        }

        // Thông tin lớp + môn
        String className = "-", courseName = "-", subjectName = "-", teacherName = "-", period = "-";
        try {
            Object[] c = (Object[]) entityManager.createNativeQuery(
                            "SELECT c.class_name, co.course_name, c.start_date, c.end_date, u.full_name "
                                    + "FROM classes c LEFT JOIN courses co ON co.id_course = c.course_id "
                                    + "LEFT JOIN users u ON u.id_user = c.teacher_id WHERE c.id_class = :cId")
                    .setParameter("cId", classId).getSingleResult();
            className = str(c[0]);
            courseName = str(c[1]);
            period = formatDate(c[2]) + " - " + formatDate(c[3]);
            teacherName = str(c[4]);
        } catch (Exception ignored) {
        }
        try {
            Object s = entityManager.createNativeQuery("SELECT subject_name FROM subjects WHERE id_subject = :sId")
                    .setParameter("sId", subjectId).getSingleResult();
            subjectName = str(s);
        } catch (Exception ignored) {
        }
        try {
            Object t = entityManager.createNativeQuery(
                            "SELECT GROUP_CONCAT(DISTINCT u.full_name SEPARATOR ', ') FROM class_subject_teachers cst "
                                    + "JOIN users u ON u.id_user = cst.teacher_id "
                                    + "WHERE cst.class_id = :cId AND cst.subject_id = :sId")
                    .setParameter("cId", classId).setParameter("sId", subjectId).getSingleResult();
            if (t != null && !String.valueOf(t).isBlank()) teacherName = String.valueOf(t);
        } catch (Exception ignored) {
        }

        populateHeader(model, ctx, "home");
        model.addAttribute("classId", classId);
        model.addAttribute("subjectId", subjectId);
        model.addAttribute("className", className);
        model.addAttribute("courseName", courseName);
        model.addAttribute("subjectName", subjectName);
        model.addAttribute("subjectTeacher", teacherName);
        model.addAttribute("classPeriod", period);
        model.addAttribute("activeTab", normalizeTab(tab));
        model.addAttribute("classmates", loadClassmates(classId, ctx.studentId));
        model.addAttribute("lessonItems", loadLessonItems(classId, subjectId, ctx.studentId));
        model.addAttribute("myScores", loadMyScores(classId, subjectId, ctx.studentId));
        model.addAttribute("myExamResults", loadMyExamResults(classId, subjectId, ctx.studentId));
        return "student/subject-detail";
    }

    private String normalizeTab(String tab) {
        if ("lessons".equals(tab) || "scores".equals(tab) || "students".equals(tab)) return tab;
        return "lessons";
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadClassmates(Integer classId, Integer me) {
        List<Map<String, Object>> list = new ArrayList<>();
        try {
            List<Object[]> rows = entityManager.createNativeQuery(
                            "SELECT u.id_user, u.full_name, u.username, MIN(ce.enrolled_at) "
                                    + "FROM class_enrollments ce JOIN users u ON u.id_user = ce.student_id "
                                    + "WHERE ce.class_id = :cId "
                                    + "GROUP BY u.id_user, u.full_name, u.username "
                                    + "ORDER BY u.full_name")
                    .setParameter("cId", classId).getResultList();
            for (Object[] r : rows) {
                Map<String, Object> m = new LinkedHashMap<>();
                Integer id = r[0] != null ? ((Number) r[0]).intValue() : null;
                m.put("fullName", str(r[1]));
                m.put("username", str(r[2]));
                m.put("enrolledAt", formatDate(r[3]));
                m.put("isMe", id != null && id.equals(me));
                list.add(m);
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadLessonItems(Integer classId, Integer subjectId, Integer studentId) {
        List<Map<String, Object>> items = new ArrayList<>();
        try {
            List<Object[]> rows = entityManager.createNativeQuery(
                            "SELECT id_lesson, title, summary, created_at FROM teacher_lessons "
                                    + "WHERE class_id = :cId AND subject_id = :sId")
                    .setParameter("cId", classId).setParameter("sId", subjectId).getResultList();
            for (Object[] r : rows) {
                Map<String, Object> m = new LinkedHashMap<>();
                LocalDateTime at = toDateTime(r[3]);
                m.put("kind", "LESSON");
                m.put("kindLabel", "Bài học");
                m.put("title", str(r[1]));
                m.put("summary", r[2] != null ? String.valueOf(r[2]) : "");
                m.put("timeText", at != null ? at.format(VN_DATE_TIME) : "-");
                m.put("statusText", "Đã đăng");
                m.put("statusClass", "green");
                m.put("sortAt", at);
                items.add(m);
            }
        } catch (Exception ignored) {
        }
        try {
            List<Object[]> rows = entityManager.createNativeQuery(
                            "SELECT e.id_exam, e.title, e.exam_category, e.duration_minutes, e.due_date, e.created_at, "
                                    + "(SELECT s.score FROM teacher_exam_submissions s WHERE s.exam_id = e.id_exam AND s.student_id = :stId LIMIT 1) "
                                    + "FROM teacher_class_exams e "
                                    + "WHERE e.class_id = :cId AND e.subject_id = :sId AND UPPER(e.approval_status) = 'ASSIGNED'")
                    .setParameter("cId", classId).setParameter("sId", subjectId).setParameter("stId", studentId)
                    .getResultList();
            for (Object[] r : rows) {
                Map<String, Object> m = new LinkedHashMap<>();
                String cat = r[2] != null ? String.valueOf(r[2]).trim().toUpperCase(Locale.ROOT) : "";
                LocalDateTime start = toDateTime(r[4]);
                int duration = r[3] != null ? ((Number) r[3]).intValue() : 0;
                m.put("kind", "EXAM");
                m.put("kindLabel", categoryLabel(cat));
                m.put("title", str(r[1]));
                m.put("summary", duration > 0 ? ("Thời gian làm bài " + duration + " phút") : "");
                String timeText = start != null ? start.format(VN_DATE_TIME) : "-";
                if (start != null && duration > 0) {
                    timeText += " - " + start.plusMinutes(duration).format(DateTimeFormatter.ofPattern("HH:mm"));
                }
                m.put("timeText", timeText);
                if (r[6] != null) {
                    m.put("statusText", "Đã làm bài");
                    m.put("statusClass", "green");
                } else if (start != null && LocalDateTime.now().isBefore(start)) {
                    m.put("statusText", "Sắp diễn ra");
                    m.put("statusClass", "blue");
                } else if (start != null && duration > 0 && LocalDateTime.now().isAfter(start.plusMinutes(duration))) {
                    m.put("statusText", "Đã kết thúc");
                    m.put("statusClass", "gray");
                } else {
                    m.put("statusText", "Đang mở");
                    m.put("statusClass", "orange");
                }
                m.put("sortAt", start != null ? start : toDateTime(r[5]));
                items.add(m);
            }
        } catch (Exception ignored) {
        }
        items.sort(Comparator.comparing((Map<String, Object> m) -> (LocalDateTime) m.get("sortAt"),
                Comparator.nullsLast(Comparator.naturalOrder())));
        int i = 1;
        for (Map<String, Object> m : items) {
            m.put("order", i++);
            m.remove("sortAt");
        }
        return items;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> loadMyScores(Integer classId, Integer subjectId, Integer studentId) {
        List<Double> hw = new ArrayList<>();
        Double kt15 = null, gk = null, ck = null;
        try {
            List<Object> rows = entityManager.createNativeQuery(
                            "SELECT MAX(hs.score) AS best FROM teacher_homework_submissions hs "
                                    + "JOIN teacher_lesson_homeworks hw ON hw.id_homework = hs.homework_id "
                                    + "WHERE hs.student_id = :stId AND hs.score IS NOT NULL "
                                    + "AND hw.class_id = :cId AND hw.subject_id = :sId "
                                    + "GROUP BY hs.homework_id ORDER BY best DESC")
                    .setParameter("stId", studentId).setParameter("cId", classId).setParameter("sId", subjectId)
                    .setMaxResults(3).getResultList();
            for (Object v : rows) if (v != null) hw.add(((Number) v).doubleValue());
        } catch (Exception ignored) {
        }
        try {
            List<Object[]> rows = entityManager.createNativeQuery(
                            "SELECT e.exam_category, s.score FROM teacher_exam_submissions s "
                                    + "JOIN teacher_class_exams e ON e.id_exam = s.exam_id "
                                    + "WHERE s.student_id = :stId AND s.score IS NOT NULL "
                                    + "AND e.class_id = :cId AND e.subject_id = :sId ORDER BY s.updated_at DESC")
                    .setParameter("stId", studentId).setParameter("cId", classId).setParameter("sId", subjectId)
                    .getResultList();
            for (Object[] r : rows) {
                if (r[1] == null) continue;
                String cat = r[0] != null ? String.valueOf(r[0]).trim().toUpperCase(Locale.ROOT) : "";
                double v = ((Number) r[1]).doubleValue();
                if ("MIDTERM".equals(cat)) { if (gk == null) gk = v; }
                else if ("FINAL".equals(cat)) { if (ck == null) ck = v; }
                else if (kt15 == null) kt15 = v;
            }
        } catch (Exception ignored) {
        }
        Double b1 = hw.size() > 0 ? hw.get(0) : null;
        Double b2 = hw.size() > 1 ? hw.get(1) : null;
        Double b3 = hw.size() > 2 ? hw.get(2) : null;
        double avg = nz(b1) * 0.05 + nz(b2) * 0.05 + nz(b3) * 0.05 + nz(kt15) * 0.15 + nz(gk) * 0.20 + nz(ck) * 0.50;

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("b1", fmt(b1));
        m.put("b2", fmt(b2));
        m.put("b3", fmt(b3));
        m.put("quiz15", fmt(kt15));
        m.put("gk", fmt(gk));
        m.put("ck", fmt(ck));
        m.put("avg", String.format(Locale.US, "%.2f", Math.round(avg * 100.0) / 100.0));
        return m;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadMyExamResults(Integer classId, Integer subjectId, Integer studentId) {
        List<Map<String, Object>> list = new ArrayList<>();
        try {
            List<Object[]> rows = entityManager.createNativeQuery(
                            "SELECT e.title, e.exam_category, s.correct_count, s.score, s.submitted_at, s.violation_count, "
                                    + "(LENGTH(COALESCE(e.mcq_question_ids,'')) - LENGTH(REPLACE(COALESCE(e.mcq_question_ids,''), ',', '')) "
                                    + "   + IF(TRIM(COALESCE(e.mcq_question_ids,''))='',0,1)) "
                                    + "+ (LENGTH(COALESCE(e.fill_question_ids,'')) - LENGTH(REPLACE(COALESCE(e.fill_question_ids,''), ',', '')) "
                                    + "   + IF(TRIM(COALESCE(e.fill_question_ids,''))='',0,1)) AS total "
                                    + "FROM teacher_exam_submissions s JOIN teacher_class_exams e ON e.id_exam = s.exam_id "
                                    + "WHERE s.student_id = :stId AND e.class_id = :cId AND e.subject_id = :sId "
                                    + "ORDER BY s.submitted_at")
                    .setParameter("stId", studentId).setParameter("cId", classId).setParameter("sId", subjectId)
                    .getResultList();
            for (Object[] r : rows) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("title", str(r[0]));
                m.put("kindLabel", categoryLabel(r[1] != null ? String.valueOf(r[1]).trim().toUpperCase(Locale.ROOT) : ""));
                int total = r[6] != null ? ((Number) r[6]).intValue() : 0;
                String correct = r[2] != null ? String.valueOf(((Number) r[2]).intValue()) : "-";
                m.put("correctText", total > 0 ? correct + "/" + total : correct);
                m.put("score", r[3] != null ? fmt(((Number) r[3]).doubleValue()) : "Chưa chấm");
                m.put("submittedAt", formatDateTime(r[4]));
                m.put("violations", r[5] != null ? ((Number) r[5]).intValue() : 0);
                list.add(m);
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    // ===================== HELPERS =====================
    private static String categoryLabel(String cat) {
        return switch (cat) {
            case "MIDTERM" -> "Kiểm tra giữa kỳ";
            case "FINAL" -> "Kiểm tra cuối kỳ";
            default -> "Kiểm tra 15 phút";
        };
    }

    private long countLong(String sql, Integer classId) {
        try {
            Object v = entityManager.createNativeQuery(sql).setParameter("cId", classId).getSingleResult();
            return v != null ? ((Number) v).longValue() : 0L;
        } catch (Exception e) {
            return 0L;
        }
    }

    private static double nz(Double v) {
        return v != null ? v : 0.0;
    }

    private static String fmt(Double v) {
        if (v == null) return "-";
        double r = Math.round(v * 100.0) / 100.0;
        return (r == Math.floor(r)) ? String.valueOf((int) r) : String.format(Locale.US, "%.2f", r);
    }

    private static String str(Object o) {
        return o != null && !String.valueOf(o).isBlank() ? String.valueOf(o) : "-";
    }

    private static LocalDateTime toDateTime(Object o) {
        if (o == null) return null;
        if (o instanceof LocalDateTime ldt) return ldt;
        if (o instanceof java.sql.Timestamp ts) return ts.toLocalDateTime();
        if (o instanceof java.util.Date d) return new java.sql.Timestamp(d.getTime()).toLocalDateTime();
        if (o instanceof LocalDate ld) return ld.atStartOfDay();
        String s = String.valueOf(o).trim().replace(' ', 'T');
        if (s.isEmpty()) return null;
        try {
            if (s.length() == 10) return LocalDate.parse(s).atStartOfDay();
            if (s.length() == 16) return LocalDateTime.parse(s + ":00");
            if (s.length() > 19) s = s.substring(0, 19);
            return LocalDateTime.parse(s);
        } catch (Exception e) {
            return null;
        }
    }

    private static String formatDateTime(Object o) {
        LocalDateTime t = toDateTime(o);
        return t != null ? t.format(VN_DATE_TIME) : "-";
    }

    private static String formatDate(Object o) {
        LocalDateTime t = toDateTime(o);
        return t != null ? t.format(VN_DATE) : "-";
    }

    private StudentCtx resolveStudent(Principal principal) {
        String login = principal != null && principal.getName() != null ? principal.getName() : "student";
        Integer id = null;
        String fullName = login;
        List<Object[]> rows = enrollmentRepository.findUserRowByLogin(login);
        if (rows != null && !rows.isEmpty()) {
            Object[] u = rows.get(0);
            if (u[0] != null) id = ((Number) u[0]).intValue();
            if (u.length > 2 && u[2] != null && !String.valueOf(u[2]).isBlank()) fullName = String.valueOf(u[2]);
        }
        return new StudentCtx(login, id, fullName);
    }

    private void populateHeader(Model model, StudentCtx ctx, String activeMenu) {
        String initial = ctx.fullName.trim().isEmpty() ? "S" : ctx.fullName.trim().substring(0, 1).toUpperCase(Locale.ROOT);
        model.addAttribute("activeMenu", activeMenu);
        model.addAttribute("currentUser", ctx.login);
        model.addAttribute("currentUserId", ctx.studentId);
        model.addAttribute("currentUserFullName", ctx.fullName);
        model.addAttribute("currentUserRole", "STUDENT");
        model.addAttribute("currentUserRoleLabel", "Học sinh");
        model.addAttribute("currentUserAvatarInitial", initial);
        model.addAttribute("headerNotifications", Collections.emptyList());
        model.addAttribute("unreadNotificationsCount", 0);
    }

    private record StudentCtx(String login, Integer studentId, String fullName) {
    }
}
