package com.smartedu.smartedu.student.controller;

import com.smartedu.smartedu.student.repository.EnrollmentRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.security.Principal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Học sinh làm bài kiểm tra (15 phút, giữa kỳ, cuối kỳ) trong khung giờ đã giao.
 * Chấm tự động: trắc nghiệm so chữ cái đáp án, điền từ so nội dung (không phân biệt hoa thường).
 * Kết quả lưu vào teacher_exam_submissions để giáo viên và bảng điểm dùng chung.
 */
@Controller
@RequestMapping("/student/exam")
public class StudentExamController {

    @org.springframework.beans.factory.annotation.Autowired
    private com.smartedu.smartedu.examination.service.ExamScheduleSync examScheduleSync;

    private static final DateTimeFormatter VN_DATE_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    /** Cho phép nộp trễ vài giây do mạng / tự nộp khi hết giờ. */
    private static final int GRACE_SECONDS = 60;

    private final EnrollmentRepository enrollmentRepository;
    private final PlatformTransactionManager transactionManager;

    @PersistenceContext
    private EntityManager entityManager;

    public StudentExamController(EnrollmentRepository enrollmentRepository,
                                 PlatformTransactionManager transactionManager) {
        this.enrollmentRepository = enrollmentRepository;
        this.transactionManager = transactionManager;
    }

    /**
     * Chạy 1 câu lệnh ghi trong transaction riêng: lỗi của câu này không làm hỏng các câu khác.
     * Trả về null nếu thành công, ngược lại là thông báo lỗi.
     */
    private String exec(String sql, Object... params) {
        try {
            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            tx.executeWithoutResult(st -> {
                jakarta.persistence.Query q = entityManager.createNativeQuery(sql);
                for (int i = 0; i + 1 < params.length; i += 2) q.setParameter(String.valueOf(params[i]), params[i + 1]);
                q.executeUpdate();
            });
            return null;
        } catch (Exception ex) {
            Throwable t = ex;
            while (t.getCause() != null && t.getCause() != t) t = t.getCause();
            return t.getMessage() != null ? t.getMessage() : ex.toString();
        }
    }

    // ===================== TRANG LÀM BÀI =====================
    @GetMapping
    public String takeExam(@RequestParam("examId") Long examId,
                           @RequestParam(value = "classId", required = false) Integer classIdParam,
                           Model model, Principal principal, RedirectAttributes ra) {
        examScheduleSync.syncNow();
        Integer studentId = resolveStudentId(principal);
        ExamInfo exam = loadExam(examId);
        if (exam == null || studentId == null) {
            ra.addFlashAttribute("errorMessage", "Không tìm thấy bài kiểm tra.");
            return "redirect:/student/dashboard";
        }
        Integer myClassId = resolveMyClass(exam, studentId, classIdParam);
        if (myClassId == null) {
            ra.addFlashAttribute("errorMessage", "Bạn không thuộc lớp được giao bài kiểm tra này.");
            return "redirect:/student/dashboard";
        }
        String back = "redirect:/student/subject?classId=" + myClassId + "&subjectId=" + exam.subjectId + "&tab=lessons";

        ensureTables();
        if (hasSubmitted(examId, studentId)) {
            ra.addFlashAttribute("errorMessage", "Bạn đã nộp bài kiểm tra này rồi. Xem kết quả ở tab Điểm số.");
            return back;
        }
        LocalDateTime now = LocalDateTime.now();
        if (exam.start == null) {
            ra.addFlashAttribute("errorMessage", "Bài kiểm tra chưa có giờ bắt đầu.");
            return back;
        }
        if (now.isBefore(exam.start)) {
            ra.addFlashAttribute("errorMessage", "Chưa đến giờ làm bài. Bài kiểm tra bắt đầu lúc " + exam.start.format(VN_DATE_TIME) + ".");
            return back;
        }
        LocalDateTime end = exam.start.plusMinutes(exam.duration);
        if (!now.isBefore(end)) {
            ra.addFlashAttribute("errorMessage", "Bài kiểm tra đã kết thúc lúc " + end.format(VN_DATE_TIME) + ".");
            return back;
        }

        List<Map<String, Object>> questions = new ArrayList<>();
        questions.addAll(loadQuestions(exam.mcqCsv, false));
        questions.addAll(loadQuestions(exam.fillCsv, true));
        int no = 1;
        for (Map<String, Object> q : questions) q.put("no", no++);
        if (questions.isEmpty()) {
            ra.addFlashAttribute("errorMessage", "Đề kiểm tra chưa có câu hỏi. Bạn hãy báo giáo viên.");
            return back;
        }

        // Ghi nhận lần vào làm bài đầu tiên (không đổi khi tải lại trang)
        exec("INSERT IGNORE INTO student_exam_attempts (exam_id, student_id, started_at) VALUES (:eId, :sId, NOW())",
                "eId", examId, "sId", studentId);

        long remaining = Math.max(0, Duration.between(now, end).getSeconds());
        model.addAttribute("activeMenu", "classes");
        populateHeader(model, principal, studentId);
        model.addAttribute("examId", examId);
        model.addAttribute("classId", myClassId);
        model.addAttribute("subjectId", exam.subjectId);
        model.addAttribute("examTitle", exam.title);
        model.addAttribute("categoryLabel", categoryLabel(exam.category));
        model.addAttribute("subjectName", exam.subjectName);
        model.addAttribute("durationMinutes", exam.duration);
        model.addAttribute("startText", exam.start.format(VN_DATE_TIME));
        model.addAttribute("endText", end.format(VN_DATE_TIME));
        model.addAttribute("remainingSeconds", remaining);
        model.addAttribute("questions", questions);
        return "student/exam-take";
    }

    // ===================== NỘP BÀI =====================
    @PostMapping("/submit")
    public String submitExam(@RequestParam("examId") Long examId,
                             @RequestParam(value = "classId", required = false) Integer classIdParam,
                             @RequestParam(value = "violationCount", required = false, defaultValue = "0") Integer violationCount,
                             HttpServletRequest request, Principal principal, RedirectAttributes ra) {
        Integer studentId = resolveStudentId(principal);
        ExamInfo exam = loadExam(examId);
        if (exam == null || studentId == null) {
            ra.addFlashAttribute("errorMessage", "Không tìm thấy bài kiểm tra.");
            return "redirect:/student/dashboard";
        }
        Integer myClassId = resolveMyClass(exam, studentId, classIdParam);
        if (myClassId == null) {
            ra.addFlashAttribute("errorMessage", "Bạn không thuộc lớp được giao bài kiểm tra này.");
            return "redirect:/student/dashboard";
        }
        String back = "redirect:/student/subject?classId=" + myClassId + "&subjectId=" + exam.subjectId;
        ensureTables();
        if (hasSubmitted(examId, studentId)) {
            ra.addFlashAttribute("errorMessage", "Bạn đã nộp bài kiểm tra này rồi.");
            return back + "&tab=scores";
        }
        LocalDateTime now = LocalDateTime.now();
        if (exam.start == null || now.isBefore(exam.start)
                || now.isAfter(exam.start.plusMinutes(exam.duration).plusSeconds(GRACE_SECONDS))) {
            ra.addFlashAttribute("errorMessage", "Đã hết thời gian làm bài, bài nộp không được ghi nhận.");
            return back + "&tab=lessons";
        }

        List<Map<String, Object>> questions = new ArrayList<>();
        questions.addAll(loadQuestions(exam.mcqCsv, false));
        questions.addAll(loadQuestions(exam.fillCsv, true));
        int total = questions.size();
        int correct = 0;
        StringBuilder answersLog = new StringBuilder();
        for (Map<String, Object> q : questions) {
            String given = request.getParameter("q_" + q.get("id"));
            given = given != null ? given.trim() : "";
            String expected = String.valueOf(q.getOrDefault("correctAnswer", "")).trim();
            boolean ok;
            if (Boolean.TRUE.equals(q.get("fill"))) {
                ok = !given.isEmpty() && matchesFill(given, expected);
            } else {
                ok = !given.isEmpty() && !expected.isEmpty()
                        && given.substring(0, 1).equalsIgnoreCase(expected.substring(0, 1));
            }
            if (ok) correct++;
            if (answersLog.length() > 0) answersLog.append(';');
            answersLog.append(q.get("id")).append('=').append(given.replace(";", ",").replace("=", " "));
        }
        double score = total > 0 ? Math.round(correct * 10.0 / total * 100.0) / 100.0 : 0.0;
        int violations = violationCount != null ? Math.max(0, violationCount) : 0;

        String err = saveSubmission(examId, studentId, correct, score, violations);
        if (err != null) {
            ra.addFlashAttribute("errorMessage", "Không lưu được bài làm: " + err);
            return back + "&tab=lessons";
        }
        exec("UPDATE student_exam_attempts SET submitted_at = NOW(), answers = :ans WHERE exam_id = :eId AND student_id = :sId",
                "ans", answersLog.toString(), "eId", examId, "sId", studentId);
        exec("UPDATE student_class_exams SET status = 'SUBMITTED' WHERE exam_id = :eId AND student_id = :sId",
                "eId", examId, "sId", studentId);
        ra.addFlashAttribute("successMessage",
                "Đã nộp bài " + exam.title + ". Bạn đúng " + correct + "/" + total + " câu, điểm " + formatScore(score) + ".");
        return back + "&tab=scores";
    }

    /** Lỗi bất ngờ: quay về trang chủ và báo lỗi thay vì trang Whitelabel 500. */
    @org.springframework.web.bind.annotation.ExceptionHandler(Exception.class)
    public String handleError(Exception ex, RedirectAttributes ra) {
        Throwable t = ex;
        while (t.getCause() != null && t.getCause() != t) t = t.getCause();
        ra.addFlashAttribute("errorMessage", "Có lỗi khi xử lý bài kiểm tra: " + (t.getMessage() != null ? t.getMessage() : ex));
        return "redirect:/student/dashboard";
    }

    // ===================== HELPERS =====================

    private record ExamInfo(Long id, String title, String category, int duration, LocalDateTime start,
                            String mcqCsv, String fillCsv, Integer classId, Integer subjectId, String subjectName) {
    }

    private ExamInfo loadExam(Long examId) {
        if (examId == null) return null;
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT e.id_exam, e.title, e.exam_category, e.duration_minutes, e.due_date, "
                                    + "e.mcq_question_ids, e.fill_question_ids, e.class_id, e.subject_id, s.subject_name "
                                    + "FROM teacher_class_exams e LEFT JOIN subjects s ON s.id_subject = e.subject_id "
                                    + "WHERE e.id_exam = :eId AND UPPER(e.approval_status) = 'ASSIGNED'")
                    .setParameter("eId", examId).getResultList();
            if (rows == null || rows.isEmpty()) return null;
            Object[] r = (Object[]) rows.get(0);
            String cat = r[2] != null ? String.valueOf(r[2]).trim().toUpperCase(Locale.ROOT) : "";
            int dur = r[3] != null ? ((Number) r[3]).intValue() : 0;
            if (dur <= 0) dur = "FINAL".equals(cat) ? 90 : ("MIDTERM".equals(cat) ? 60 : 15);
            return new ExamInfo(((Number) r[0]).longValue(),
                    r[1] != null ? String.valueOf(r[1]) : "Bài kiểm tra",
                    cat, dur, toDateTime(r[4]),
                    r[5] != null ? String.valueOf(r[5]) : "",
                    r[6] != null ? String.valueOf(r[6]) : "",
                    r[7] != null ? ((Number) r[7]).intValue() : null,
                    r[8] != null ? ((Number) r[8]).intValue() : null,
                    r[9] != null ? String.valueOf(r[9]) : "-");
        } catch (Exception ex) {
            return null;
        }
    }

    /**
     * Lớp của học sinh được giao bài: lớp của đề, hoặc lớp cùng môn cùng giáo viên (đề dùng chung).
     */
    private Integer resolveMyClass(ExamInfo exam, Integer studentId, Integer preferred) {
        List<Integer> allowed = new ArrayList<>();
        if (exam.classId != null) allowed.add(exam.classId);
        if (exam.classId != null && exam.subjectId != null) {
            try {
                List<?> rows = entityManager.createNativeQuery(
                                "SELECT DISTINCT c2.class_id FROM class_subject_teachers c1 "
                                        + "JOIN class_subject_teachers c2 ON c2.teacher_id = c1.teacher_id AND c2.subject_id = c1.subject_id "
                                        + "WHERE c1.class_id = :cId AND c1.subject_id = :sId AND c2.class_id IS NOT NULL")
                        .setParameter("cId", exam.classId).setParameter("sId", exam.subjectId).getResultList();
                for (Object o : rows) {
                    if (o instanceof Number n && !allowed.contains(n.intValue())) allowed.add(n.intValue());
                }
            } catch (Exception ignored) {
            }
        }
        if (allowed.isEmpty()) return null;
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT class_id FROM class_enrollments WHERE student_id = :sId AND class_id IN (:cIds)")
                    .setParameter("sId", studentId).setParameter("cIds", allowed).getResultList();
            Integer first = null;
            for (Object o : rows) {
                if (o instanceof Number n) {
                    if (preferred != null && preferred == n.intValue()) return preferred;
                    if (first == null) first = n.intValue();
                }
            }
            return first;
        } catch (Exception ex) {
            return null;
        }
    }

    private void ensureTables() {
        exec("CREATE TABLE IF NOT EXISTS student_exam_attempts ("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY, exam_id BIGINT NOT NULL, student_id INT NOT NULL, "
                + "started_at DATETIME NULL, submitted_at DATETIME NULL, answers TEXT NULL, "
                + "UNIQUE KEY uk_exam_student (exam_id, student_id))");
        exec("CREATE TABLE IF NOT EXISTS teacher_exam_submissions ("
                + "id BIGINT AUTO_INCREMENT PRIMARY KEY, exam_id BIGINT NOT NULL, student_id INT NOT NULL, "
                + "correct_count INT NULL, score DOUBLE NULL, submitted_at DATETIME NULL, status VARCHAR(30) NULL, "
                + "violation_count INT NULL DEFAULT 0, graded_by INT NULL, updated_at DATETIME NULL, "
                + "UNIQUE KEY uk_exam_student (exam_id, student_id))");
        addColumnIfMissing("teacher_exam_submissions", "correct_count", "INT NULL");
        addColumnIfMissing("teacher_exam_submissions", "submitted_at", "DATETIME NULL");
        addColumnIfMissing("teacher_exam_submissions", "violation_count", "INT NULL DEFAULT 0");
        addColumnIfMissing("teacher_exam_submissions", "status", "VARCHAR(30) NULL");
        addColumnIfMissing("teacher_exam_submissions", "updated_at", "DATETIME NULL");
    }

    private void addColumnIfMissing(String table, String column, String definition) {
        try {
            Object cnt = entityManager.createNativeQuery(
                            "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() "
                                    + "AND table_name = :t AND column_name = :c")
                    .setParameter("t", table).setParameter("c", column).getSingleResult();
            if (cnt != null && ((Number) cnt).longValue() == 0) {
                exec("ALTER TABLE " + table + " ADD COLUMN " + column + " " + definition);
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * Lưu kết quả: thử đủ cột trước; nếu bảng của bạn khác cấu trúc thì lưu các cột cơ bản (giống trang giáo viên
     * nhập điểm) rồi bổ sung từng cột phụ. Không có ràng buộc UNIQUE thì cập nhật dòng cũ / thêm dòng mới.
     */
    private String saveSubmission(Long examId, Integer studentId, int correct, double score, int violations) {
        Object[] p = {"eId", examId, "sId", studentId, "cc", correct, "score", score, "vc", violations};
        boolean exists = false;
        try {
            Object cnt = entityManager.createNativeQuery(
                            "SELECT COUNT(*) FROM teacher_exam_submissions WHERE exam_id = :eId AND student_id = :sId")
                    .setParameter("eId", examId).setParameter("sId", studentId).getSingleResult();
            exists = cnt != null && ((Number) cnt).longValue() > 0;
        } catch (Exception ignored) {
        }
        String err;
        if (exists) {
            err = exec("UPDATE teacher_exam_submissions SET correct_count = :cc, score = :score, submitted_at = NOW(), "
                    + "status = 'SUBMITTED', violation_count = :vc, updated_at = NOW() "
                    + "WHERE exam_id = :eId AND student_id = :sId", p);
            if (err == null) return null;
            err = exec("UPDATE teacher_exam_submissions SET score = :score WHERE exam_id = :eId AND student_id = :sId",
                    "eId", examId, "sId", studentId, "score", score);
        } else {
            err = exec("INSERT INTO teacher_exam_submissions (exam_id, student_id, correct_count, score, submitted_at, status, violation_count, updated_at) "
                    + "VALUES (:eId, :sId, :cc, :score, NOW(), 'SUBMITTED', :vc, NOW())", p);
            if (err == null) return null;
            String err2 = exec("INSERT INTO teacher_exam_submissions (exam_id, student_id, score, status, updated_at) "
                    + "VALUES (:eId, :sId, :score, 'SUBMITTED', NOW())", "eId", examId, "sId", studentId, "score", score);
            if (err2 != null) {
                err2 = exec("INSERT INTO teacher_exam_submissions (exam_id, student_id, score) VALUES (:eId, :sId, :score)",
                        "eId", examId, "sId", studentId, "score", score);
            }
            err = err2;
        }
        if (err != null) return err;
        // Bổ sung các cột phụ (bỏ qua nếu bảng không có)
        exec("UPDATE teacher_exam_submissions SET correct_count = :cc WHERE exam_id = :eId AND student_id = :sId",
                "cc", correct, "eId", examId, "sId", studentId);
        exec("UPDATE teacher_exam_submissions SET submitted_at = NOW() WHERE exam_id = :eId AND student_id = :sId",
                "eId", examId, "sId", studentId);
        exec("UPDATE teacher_exam_submissions SET violation_count = :vc WHERE exam_id = :eId AND student_id = :sId",
                "vc", violations, "eId", examId, "sId", studentId);
        return null;
    }

    private boolean hasSubmitted(Long examId, Integer studentId) {
        try {
            Object cnt = entityManager.createNativeQuery(
                            "SELECT COUNT(*) FROM teacher_exam_submissions WHERE exam_id = :eId AND student_id = :sId "
                                    + "AND (score IS NOT NULL OR submitted_at IS NOT NULL)")
                    .setParameter("eId", examId).setParameter("sId", studentId).getSingleResult();
            return cnt != null && ((Number) cnt).longValue() > 0;
        } catch (Exception ex) {
            return false;
        }
    }

    private static final Pattern INLINE_OPTIONS = Pattern.compile(
            "(?:^|\\s)A[.)]\\s*(.*?)\\s+B[.)]\\s*(.*?)\\s+C[.)]\\s*(.*?)\\s+D[.)]\\s*(.*)$", Pattern.DOTALL);

    private List<Map<String, Object>> loadQuestions(String csv, boolean fillBlank) {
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
                            "SELECT id_question, content, options, correct_answer FROM questions WHERE id_question IN (:ids)")
                    .setParameter("ids", ids).getResultList();
            for (Object raw : rows) {
                Object[] r = (Object[]) raw;
                int id = ((Number) r[0]).intValue();
                String content = r[1] != null ? String.valueOf(r[1]) : "";
                List<Map<String, String>> choices = new ArrayList<>();
                if (!fillBlank) {
                    List<String> opts = splitOptions(r[2] != null ? String.valueOf(r[2]) : "");
                    if (opts.isEmpty()) {
                        Matcher mt = INLINE_OPTIONS.matcher(content);
                        if (mt.find()) {
                            content = content.substring(0, mt.start()).trim();
                            for (int i = 1; i <= 4; i++) opts.add(mt.group(i).trim());
                        }
                    }
                    String[] letters = {"A", "B", "C", "D", "E", "F"};
                    for (int i = 0; i < opts.size() && i < letters.length; i++) {
                        String text = opts.get(i).replaceFirst("^[A-Fa-f][.)]\\s*", "");
                        Map<String, String> c = new LinkedHashMap<>();
                        c.put("letter", letters[i]);
                        c.put("text", text);
                        choices.add(c);
                    }
                }
                Map<String, Object> q = new LinkedHashMap<>();
                q.put("id", id);
                q.put("content", content);
                q.put("fill", fillBlank || choices.isEmpty());
                q.put("choices", choices);
                q.put("correctAnswer", r[3] != null ? String.valueOf(r[3]) : "");
                byId.put(id, q);
            }
        } catch (Exception ignored) {
        }
        for (Integer id : ids) {
            Map<String, Object> q = byId.get(id);
            if (q != null) out.add(q);
        }
        return out;
    }

    /** Lựa chọn đáp án: JSON ["A","B"], xuống dòng, | hoặc ; */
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
        String[] parts = s.contains("\n") ? s.split("\\r?\\n")
                : (s.contains("|") ? s.split("\\|") : (s.contains(";") ? s.split(";") : new String[]{s}));
        for (String p : parts) {
            String t = p.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    /** Điền từ: đúng nếu khớp một trong các đáp án (ngăn cách bởi | hoặc ;), bỏ qua hoa thường và khoảng trắng thừa. */
    private static boolean matchesFill(String given, String expected) {
        String g = normalize(given);
        if (g.isEmpty() || expected == null) return false;
        for (String alt : expected.split("[|;]")) {
            if (normalize(alt).equals(g)) return true;
        }
        return false;
    }

    private static String normalize(String s) {
        return s == null ? "" : s.trim().replaceAll("\\s+", " ").replaceAll("[.。]$", "").toLowerCase(Locale.ROOT);
    }

    private static String formatScore(double v) {
        return v == Math.floor(v) ? String.valueOf((long) v) : String.valueOf(v);
    }

    private static String categoryLabel(String cat) {
        return switch (cat) {
            case "MIDTERM" -> "Kiểm tra giữa kỳ";
            case "FINAL" -> "Kiểm tra cuối kỳ";
            default -> "Kiểm tra 15 phút";
        };
    }

    private static LocalDateTime toDateTime(Object o) {
        if (o == null) return null;
        if (o instanceof LocalDateTime ldt) return ldt;
        if (o instanceof java.sql.Timestamp ts) return ts.toLocalDateTime();
        if (o instanceof java.util.Date d) return new java.sql.Timestamp(d.getTime()).toLocalDateTime();
        if (o instanceof java.time.LocalDate ld) return ld.atStartOfDay();
        String s = String.valueOf(o).trim().replace(' ', 'T');
        if (s.isEmpty()) return null;
        try {
            if (s.length() == 10) return java.time.LocalDate.parse(s).atStartOfDay();
            if (s.length() == 16) return LocalDateTime.parse(s + ":00");
            if (s.length() > 19) s = s.substring(0, 19);
            return LocalDateTime.parse(s);
        } catch (Exception e) {
            return null;
        }
    }

    private Integer resolveStudentId(Principal principal) {
        if (principal == null) return null;
        List<Object[]> rows = enrollmentRepository.findUserRowByLogin(principal.getName());
        if (rows != null && !rows.isEmpty() && rows.get(0)[0] != null) return ((Number) rows.get(0)[0]).intValue();
        return null;
    }

    private void populateHeader(Model model, Principal principal, Integer studentId) {
        String login = principal != null ? principal.getName() : "student";
        String fullName = login;
        List<Object[]> rows = enrollmentRepository.findUserRowByLogin(login);
        if (rows != null && !rows.isEmpty()) {
            Object[] u = rows.get(0);
            if (u.length > 2 && u[2] != null && !String.valueOf(u[2]).isBlank()) fullName = String.valueOf(u[2]);
        }
        String initial = fullName.trim().isEmpty() ? "S" : fullName.trim().substring(0, 1).toUpperCase(Locale.ROOT);
        model.addAttribute("currentUser", login);
        model.addAttribute("currentUserId", studentId);
        model.addAttribute("currentUserFullName", fullName);
        model.addAttribute("currentUserRole", "STUDENT");
        model.addAttribute("currentUserRoleLabel", "Học sinh");
        model.addAttribute("currentUserAvatarInitial", initial);
    }
}
