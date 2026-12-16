package com.smartedu.smartedu.academic.controller;

import com.smartedu.smartedu.teacher.repository.AssignmentRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Academic xem đề giữa kỳ / cuối kỳ giáo viên gửi lên và duyệt đề.
 * Duyệt xong: đề chuyển sang ASSIGNED (giao thẳng cho học sinh), giáo viên không sửa được nữa.
 */
@Controller
@RequestMapping("/academic/exams")
public class AcademicExamApprovalController {

    @org.springframework.beans.factory.annotation.Autowired
    private com.smartedu.smartedu.examination.service.ExamScheduleSync examScheduleSync;

    @PersistenceContext
    private EntityManager entityManager;

    private final AssignmentRepository assignmentRepository;

    @org.springframework.beans.factory.annotation.Autowired
    private com.smartedu.smartedu.notification.service.AppNotificationService notificationService;

    /** Không được hủy xét duyệt khi còn ít hơn số ngày này trước giờ thi. */
    static final int UNAPPROVE_LOCK_DAYS = 7;

    /** Hủy xét duyệt chỉ được làm khi giờ thi còn cách hiện tại hơn 7 ngày. */
    static boolean canUnapprove(LocalDateTime start) {
        return start == null || LocalDateTime.now().plusDays(UNAPPROVE_LOCK_DAYS).isBefore(start);
    }

    public AcademicExamApprovalController(AssignmentRepository assignmentRepository) {
        this.assignmentRepository = assignmentRepository;
    }

    @GetMapping("/review/{examId}")
    public String reviewExam(@PathVariable("examId") Long examId, Model model, RedirectAttributes ra) {
        Map<String, Object> exam = loadExamInfo(examId);
        if (exam == null) {
            ra.addFlashAttribute("errorMessage", "Không tìm thấy bài thi cần xem.");
            return "redirect:/academic/exams?view=pending";
        }

        List<Map<String, Object>> mcqQuestions = loadQuestions(String.valueOf(exam.getOrDefault("mcqCsv", "")));
        List<Map<String, Object>> fillQuestions = "QUIZ_15M".equals(exam.get("category"))
                ? new ArrayList<>()
                : loadQuestions(String.valueOf(exam.getOrDefault("fillCsv", "")));

        model.addAttribute("exam", exam);
        model.addAttribute("mcqQuestions", mcqQuestions);
        model.addAttribute("fillQuestions", fillQuestions);
        model.addAttribute("totalQuestions", mcqQuestions.size() + fillQuestions.size());
        return "academic/exam-review";
    }

    @PostMapping("/approve")
    @Transactional
    public String approveExam(@RequestParam(value = "examId", required = false) Long examId,
                              @RequestParam(value = "returnTo", required = false) String returnTo,
                              RedirectAttributes ra) {
        String back = "review".equals(returnTo) && examId != null
                ? "redirect:/academic/exams/review/" + examId
                : "redirect:/academic/exams?view=pending";
        if (examId == null) {
            ra.addFlashAttribute("errorMessage", "Thiếu mã bài thi cần duyệt.");
            return "redirect:/academic/exams?view=pending";
        }
        try {
            Map<String, Object> exam = loadExamInfo(examId);
            if (exam == null) {
                ra.addFlashAttribute("errorMessage", "Không tìm thấy bài thi cần duyệt.");
                return "redirect:/academic/exams?view=pending";
            }
            String status = String.valueOf(exam.getOrDefault("status", ""));
            if ("ASSIGNED".equals(status)) {
                ra.addFlashAttribute("successMessage", "Bài thi này đã được duyệt và giao cho học sinh trước đó.");
                return back;
            }
            if (!status.contains("PENDING")) {
                ra.addFlashAttribute("errorMessage", "Giáo viên chưa gửi yêu cầu duyệt cho bài thi này.");
                return back;
            }

            int updated = entityManager.createNativeQuery(
                            "UPDATE teacher_class_exams SET approval_status = 'ASSIGNED' WHERE id_exam = :eId")
                    .setParameter("eId", examId)
                    .executeUpdate();
            if (updated > 0) {
                examScheduleSync.syncAfterCommit();
                syncAssignedExamToStudentTable(examId,
                        (Integer) exam.get("classId"),
                        (Integer) exam.get("subjectId"),
                        String.valueOf(exam.get("category")),
                        String.valueOf(exam.getOrDefault("dueRaw", "")));
                notificationService.notifyUser((Integer) exam.get("teacherId"),
                        "Đã duyệt: " + exam.get("title"),
                        "Academic đã duyệt " + exam.get("categoryLabel") + " lớp " + exam.get("className")
                                + " môn " + exam.get("subjectName") + ". Bài thi đã được giao cho học sinh, bắt đầu "
                                + exam.get("startDisplay") + ". [Mã đề #" + examId + "]");
                ra.addFlashAttribute("successMessage",
                        "Đã duyệt \"" + exam.get("title") + "\". Bài thi đã được giao cho học sinh lớp " + exam.get("className") + ".");
            } else {
                ra.addFlashAttribute("errorMessage", "Không thể duyệt bài thi.");
            }
        } catch (Exception ex) {
            ra.addFlashAttribute("errorMessage", "Lỗi duyệt bài thi: " + ex.getMessage());
        }
        return back;
    }

    // ==================== HELPERS ====================

    private Map<String, Object> loadExamInfo(Long examId) {
        if (examId == null) return null;
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT e.id_exam, e.title, e.exam_category, e.duration_minutes, e.due_date, e.notes, "
                                    + "e.approval_status, e.mcq_question_ids, e.fill_question_ids, e.class_id, e.subject_id, "
                                    + "c.class_name, s.subject_name, u.full_name, e.created_at, e.teacher_id "
                                    + "FROM teacher_class_exams e "
                                    + "LEFT JOIN classes c ON c.id_class = e.class_id "
                                    + "LEFT JOIN subjects s ON s.id_subject = e.subject_id "
                                    + "LEFT JOIN users u ON u.id_user = e.teacher_id "
                                    + "WHERE e.id_exam = :eId")
                    .setParameter("eId", examId)
                    .getResultList();
            if (rows == null || rows.isEmpty()) return null;
            Object[] r = (Object[]) rows.get(0);
            String cat = normalizeCategory(r[2] != null ? String.valueOf(r[2]) : "");
            int dur = r[3] != null ? ((Number) r[3]).intValue() : ("FINAL".equals(cat) ? 90 : ("MIDTERM".equals(cat) ? 60 : 15));
            String dueRaw = r[4] != null ? String.valueOf(r[4]).trim() : "";
            // Giữa kỳ / cuối kỳ: giờ thi luôn theo lịch Academic đã cài đặt (exam_schedules)
            if (("MIDTERM".equals(cat) || "FINAL".equals(cat)) && r[10] != null) {
                try {
                    List<?> sch = entityManager.createNativeQuery(
                                    "SELECT exam_date, start_time, duration_minutes FROM exam_schedules "
                                            + "WHERE subject_id = :sId AND UPPER(TRIM(exam_type)) = :t "
                                            + "ORDER BY (course_id = (SELECT c.course_id FROM classes c WHERE c.id_class = :cId)) DESC, id DESC LIMIT 1")
                            .setParameter("cId", r[9] != null ? ((Number) r[9]).intValue() : 0)
                            .setParameter("sId", ((Number) r[10]).intValue())
                            .setParameter("t", cat)
                            .getResultList();
                    if (sch != null && !sch.isEmpty()) {
                        Object[] sr = (Object[]) sch.get(0);
                        String d = sr[0] != null ? String.valueOf(sr[0]).trim() : "";
                        String t = sr[1] != null ? String.valueOf(sr[1]).trim() : "";
                        if (t.length() == 4 && t.charAt(1) == ':') t = "0" + t;
                        if (d.length() >= 10 && t.length() >= 5) dueRaw = d.substring(0, 10) + " " + t.substring(0, 5);
                        if (sr[2] != null && ((Number) sr[2]).intValue() > 0) dur = ((Number) sr[2]).intValue();
                    }
                } catch (Exception ignored) {
                }
            }
            LocalDateTime start = parseDateTime(dueRaw);
            DateTimeFormatter fmt = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
            String status = r[6] != null ? String.valueOf(r[6]).trim().toUpperCase(Locale.ROOT) : "";

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", ((Number) r[0]).longValue());
            m.put("title", r[1] != null ? String.valueOf(r[1]) : "-");
            m.put("category", cat);
            m.put("categoryLabel", categoryLabel(cat));
            m.put("durationMinutes", dur);
            m.put("dueRaw", dueRaw);
            m.put("startDisplay", start != null ? start.format(fmt) : "Chưa đặt");
            m.put("endDisplay", start != null ? start.plusMinutes(dur).format(fmt) : "-");
            m.put("notes", r[5] != null ? String.valueOf(r[5]) : "");
            m.put("status", status);
            m.put("statusLabel", statusLabel(status));
            m.put("mcqCsv", r[7] != null ? String.valueOf(r[7]) : "");
            m.put("fillCsv", r[8] != null ? String.valueOf(r[8]) : "");
            m.put("classId", r[9] != null ? ((Number) r[9]).intValue() : null);
            m.put("subjectId", r[10] != null ? ((Number) r[10]).intValue() : null);
            m.put("className", r[11] != null ? String.valueOf(r[11]) : "-");
            m.put("subjectName", r[12] != null ? String.valueOf(r[12]) : "-");
            m.put("teacherName", r[13] != null ? String.valueOf(r[13]) : "-");
            m.put("createdAt", r[14] != null ? String.valueOf(r[14]) : "-");
            m.put("teacherId", r.length > 15 && r[15] != null ? ((Number) r[15]).intValue() : null);
            m.put("startAt", start);
            m.put("pending", status.contains("PENDING"));
            m.put("assigned", "ASSIGNED".equals(status));
            return m;
        } catch (Exception ex) {
            return null;
        }
    }

    private List<Map<String, Object>> loadQuestions(String csv) {
        List<Integer> ids = new ArrayList<>();
        Set<Integer> seen = new LinkedHashSet<>();
        if (csv != null) {
            for (String tok : csv.split(",")) {
                try {
                    int v = Integer.parseInt(tok.trim());
                    if (seen.add(v)) ids.add(v);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        if (ids.isEmpty()) return out;
        Map<Integer, Map<String, Object>> byId = new LinkedHashMap<>();
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT id_question, content, question_type, difficulty_level, options, correct_answer "
                                    + "FROM questions WHERE id_question IN (:ids)")
                    .setParameter("ids", ids)
                    .getResultList();
            for (Object raw : rows) {
                Object[] r = (Object[]) raw;
                Map<String, Object> q = new LinkedHashMap<>();
                int id = ((Number) r[0]).intValue();
                q.put("id", id);
                q.put("content", r[1] != null ? String.valueOf(r[1]) : "");
                q.put("type", r[2] != null ? String.valueOf(r[2]) : "");
                q.put("difficulty", r[3] != null ? String.valueOf(r[3]) : "");
                List<String> opts = splitOptions(r[4] != null ? String.valueOf(r[4]) : "");
                String content = String.valueOf(q.get("content"));
                if (opts.isEmpty()) {
                    // Đáp án nằm chung trong nội dung câu hỏi: "... A. x B. y C. z D. w"
                    java.util.regex.Matcher mt = INLINE_OPTIONS.matcher(content);
                    if (mt.find()) {
                        q.put("content", content.substring(0, mt.start()).trim());
                        opts.add("A. " + mt.group(1).trim());
                        opts.add("B. " + mt.group(2).trim());
                        opts.add("C. " + mt.group(3).trim());
                        opts.add("D. " + mt.group(4).trim());
                    }
                } else {
                    String[] letters = {"A", "B", "C", "D", "E", "F"};
                    for (int i = 0; i < opts.size() && i < letters.length; i++) {
                        String o = opts.get(i);
                        if (!o.matches("^[A-Fa-f][.)].*")) opts.set(i, letters[i] + ". " + o);
                    }
                }
                q.put("options", opts);
                q.put("correctAnswer", r[5] != null ? String.valueOf(r[5]) : "");
                byId.put(id, q);
            }
        } catch (Exception ignored) {
        }
        int no = 1;
        for (Integer id : ids) {
            Map<String, Object> q = byId.get(id);
            if (q == null) continue;
            q.put("no", no++);
            out.add(q);
        }
        return out;
    }

    private static final java.util.regex.Pattern INLINE_OPTIONS = java.util.regex.Pattern.compile(
            "(?:^|\\s)A[.)]\\s*(.*?)\\s+B[.)]\\s*(.*?)\\s+C[.)]\\s*(.*?)\\s+D[.)]\\s*(.*)$",
            java.util.regex.Pattern.DOTALL);

    /** Tách chuỗi lựa chọn đáp án: hỗ trợ JSON ["A","B"], xuống dòng, | hoặc ; */
    private List<String> splitOptions(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        String s = raw.trim();
        if (s.isEmpty()) return out;
        if (s.startsWith("[") && s.endsWith("]")) {
            s = s.substring(1, s.length() - 1);
            for (String part : s.split("\",\\s*\"|',\\s*'")) {
                String t = part.trim();
                if (t.startsWith("\"") || t.startsWith("'")) t = t.substring(1);
                if (t.endsWith("\"") || t.endsWith("'")) t = t.substring(0, t.length() - 1);
                t = t.replace("\\\"", "\"").trim();
                if (!t.isEmpty()) out.add(t);
            }
            return out;
        }
        String[] parts = s.contains("\n") ? s.split("\\r?\\n") : (s.contains("|") ? s.split("\\|") : (s.contains(";") ? s.split(";") : new String[]{s}));
        for (String p : parts) {
            String t = p.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    /**
     * Hủy xét duyệt: đưa đề về trạng thái chờ duyệt (giáo viên thấy "Chờ Academic duyệt"),
     * gỡ bài khỏi danh sách bài thi của học sinh.
     */
    @PostMapping("/unapprove")
    @Transactional
    public String unapproveExam(@RequestParam(value = "examId", required = false) Long examId,
                                RedirectAttributes ra) {
        String back = "redirect:/academic/exams?view=approved";
        if (examId == null) {
            ra.addFlashAttribute("errorMessage", "Thiếu mã bài thi cần hủy duyệt.");
            return back;
        }
        try {
            Map<String, Object> exam = loadExamInfo(examId);
            if (exam == null) {
                ra.addFlashAttribute("errorMessage", "Không tìm thấy bài thi.");
                return back;
            }
            String status = String.valueOf(exam.getOrDefault("status", ""));
            if (status.contains("PENDING")) {
                ra.addFlashAttribute("successMessage", "Bài thi này đang ở trạng thái chờ xét duyệt.");
                return "redirect:/academic/exams?view=pending";
            }
            LocalDateTime startAt = (LocalDateTime) exam.get("startAt");
            if (!canUnapprove(startAt)) {
                ra.addFlashAttribute("errorMessage",
                        "Không thể hủy duyệt \"" + exam.get("title") + "\" vì kỳ thi bắt đầu lúc " + exam.get("startDisplay")
                                + ", chỉ được hủy duyệt trước ngày thi ít nhất " + UNAPPROVE_LOCK_DAYS + " ngày.");
                return back;
            }
            if (countRows("SELECT COUNT(*) FROM teacher_exam_submissions WHERE exam_id = :eId", examId) > 0) {
                ra.addFlashAttribute("errorMessage",
                        "Không thể hủy duyệt \"" + exam.get("title") + "\" vì đã có học sinh nộp bài.");
                return back;
            }
            int updated = entityManager.createNativeQuery(
                            "UPDATE teacher_class_exams SET approval_status = 'PENDING_ACADEMIC' WHERE id_exam = :eId")
                    .setParameter("eId", examId)
                    .executeUpdate();
            if (updated > 0) {
                removeExamFromStudentTable(examId);
                notificationService.notifyUser((Integer) exam.get("teacherId"),
                        "Hủy xét duyệt: " + exam.get("title"),
                        "Academic đã hủy xét duyệt " + exam.get("categoryLabel") + " lớp " + exam.get("className")
                                + " môn " + exam.get("subjectName") + ". Bài thi chuyển về chờ duyệt, thầy/cô có thể chỉnh sửa lại. [Mã đề #" + examId + "]");
                ra.addFlashAttribute("successMessage",
                        "Đã hủy xét duyệt \"" + exam.get("title") + "\". Bài thi đã chuyển về danh sách chờ xét duyệt.");
                return "redirect:/academic/exams?view=pending";
            }
            ra.addFlashAttribute("errorMessage", "Không thể hủy xét duyệt bài thi.");
        } catch (Exception ex) {
            ra.addFlashAttribute("errorMessage", "Lỗi hủy xét duyệt: " + ex.getMessage());
        }
        return back;
    }

    private long countRows(String sql, Long examId) {
        try {
            Object n = entityManager.createNativeQuery(
                            "SELECT COUNT(*) FROM information_schema.tables "
                                    + "WHERE table_schema = DATABASE() AND table_name = 'teacher_exam_submissions'")
                    .getSingleResult();
            if (n == null || ((Number) n).longValue() <= 0) return 0L;
            Object c = entityManager.createNativeQuery(sql).setParameter("eId", examId).getSingleResult();
            return c != null ? ((Number) c).longValue() : 0L;
        } catch (Exception ignored) {
            return 0L;
        }
    }

    private void removeExamFromStudentTable(Long examId) {
        Object existsObj = entityManager.createNativeQuery(
                        "SELECT COUNT(*) FROM information_schema.tables "
                                + "WHERE table_schema = DATABASE() AND table_name = 'student_class_exams'")
                .getSingleResult();
        if (existsObj == null || ((Number) existsObj).longValue() <= 0) return;
        entityManager.createNativeQuery("DELETE FROM student_class_exams WHERE exam_id = :eId")
                .setParameter("eId", examId)
                .executeUpdate();
    }

    private void syncAssignedExamToStudentTable(Long examId, Integer classId, Integer subjectId, String category, String dueDate) {
        if (examId == null || classId == null) return;
        // Giao bài cho học sinh của mọi lớp cùng môn mà giáo viên này dạy
        for (Integer cls : siblingClassIds(classId, subjectId)) {
            syncAssignedExamToOneClass(examId, cls, subjectId, category, dueDate);
            notifyStudentsExamAssigned(examId, cls, subjectId, category, dueDate);
        }
    }

    /** Gửi thông báo "đã giao bài kiểm tra" cho học sinh của 1 lớp. Lỗi không làm hỏng việc giao bài. */
    private void notifyStudentsExamAssigned(Long examId, Integer classId, Integer subjectId, String category, String dueDate) {
        try {
            Object t = entityManager.createNativeQuery("SELECT title FROM teacher_class_exams WHERE id_exam = :eId")
                    .setParameter("eId", examId).getSingleResult();
            String examTitle = t != null ? String.valueOf(t) : "Bài kiểm tra";
            String when = dueDate != null && !dueDate.isBlank() && !"null".equalsIgnoreCase(dueDate.trim())
                    ? " Bắt đầu: " + dueDate.trim().replace('T', ' ') + "." : "";
            String link = "/student/subject?classId=" + classId + (subjectId != null ? "&subjectId=" + subjectId : "");
            notificationService.notifyStudentsOfClasses(java.util.List.of(classId), "Bài kiểm tra mới: " + examTitle,
                    com.smartedu.smartedu.notification.service.AppNotificationService.withLink("Giáo viên đã giao " + examTitle + "." + when, link));
        } catch (Exception ignored) {
        }
    }

    private void syncAssignedExamToOneClass(Long examId, Integer classId, Integer subjectId, String category, String dueDate) {
        if (examId == null || classId == null) return;
        try {
            Object existsObj = entityManager.createNativeQuery(
                            "SELECT COUNT(*) FROM information_schema.tables "
                                    + "WHERE table_schema = DATABASE() AND table_name = 'student_class_exams'")
                    .getSingleResult();
            if (existsObj == null || ((Number) existsObj).longValue() <= 0) return;
            for (Object raw : assignmentRepository.findStudentsByClassId(classId)) {
                Object[] r = (Object[]) raw;
                if (r[0] == null) continue;
                int stuId = ((Number) r[0]).intValue();
                Object cntObj = entityManager.createNativeQuery(
                                "SELECT COUNT(*) FROM student_class_exams WHERE exam_id = :eId AND student_id = :sId")
                        .setParameter("eId", examId).setParameter("sId", stuId).getSingleResult();
                if (cntObj != null && ((Number) cntObj).longValue() > 0) continue;
                entityManager.createNativeQuery(
                                "INSERT INTO student_class_exams (exam_id, class_id, subject_id, student_id, exam_category, status, due_date) "
                                        + "VALUES (:eId, :cId, :subId, :sId, :cat, 'ASSIGNED', :due)")
                        .setParameter("eId", examId)
                        .setParameter("cId", classId)
                        .setParameter("subId", subjectId != null ? subjectId : 0)
                        .setParameter("sId", stuId)
                        .setParameter("cat", category)
                        .setParameter("due", dueDate != null ? dueDate : "")
                        .executeUpdate();
            }
        } catch (Exception ignored) {
        }
    }

    private LocalDateTime parseDateTime(String raw) {
        if (raw == null || raw.isBlank() || "-".equals(raw.trim())) return null;
        String s = raw.trim().replace('T', ' ');
        try {
            if (s.length() >= 19) return LocalDateTime.parse(s.substring(0, 19), DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            if (s.length() >= 16) return LocalDateTime.parse(s.substring(0, 16), DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        } catch (Exception ignored) {
        }
        return null;
    }

    static String normalizeCategory(String raw) {
        String c = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (c.contains("MIDTERM") || c.contains("GIUA")) return "MIDTERM";
        if (c.contains("FINAL") || c.contains("CUOI")) return "FINAL";
        return "QUIZ_15M";
    }

    static String categoryLabel(String cat) {
        if ("MIDTERM".equals(cat)) return "Kiểm tra giữa kỳ";
        if ("FINAL".equals(cat)) return "Kiểm tra cuối kỳ";
        return "Kiểm tra 15 phút";
    }

    static String statusLabel(String status) {
        if (status == null) return "-";
        if ("ASSIGNED".equals(status)) return "Đã duyệt, đã giao cho học sinh";
        if (status.contains("PENDING")) return "Chờ Academic duyệt";
        if ("DRAFT".equals(status)) return "Bản nháp";
        return status;
    }

    /**
     * Các lớp "cùng môn, cùng giáo viên": mọi lớp mà (các) giáo viên dạy môn này ở lớp classId cũng đang dạy môn đó.
     * Bài học, bài tập, bài kiểm tra của giáo viên cho một môn được dùng chung cho tất cả các lớp này.
     */
    private List<Integer> siblingClassIds(Integer classId, Integer subjectId) {
        List<Integer> ids = new ArrayList<>();
        if (classId == null) {
            ids.add(-1);
            return ids;
        }
        ids.add(classId);
        if (subjectId == null || subjectId <= 0) return ids;
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT DISTINCT c2.class_id FROM class_subject_teachers c1 "
                                    + "JOIN class_subject_teachers c2 ON c2.teacher_id = c1.teacher_id AND c2.subject_id = c1.subject_id "
                                    + "WHERE c1.class_id = :cId AND c1.subject_id = :sId AND c2.class_id IS NOT NULL")
                    .setParameter("cId", classId).setParameter("sId", subjectId).getResultList();
            for (Object o : rows) {
                if (o instanceof Number n && !ids.contains(n.intValue())) ids.add(n.intValue());
            }
        } catch (Exception ignored) {
        }
        return ids;
    }
}
