package com.smartedu.smartedu.student.controller;

import com.smartedu.smartedu.student.repository.EnrollmentRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Controller;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.multipart.MultipartFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.UUID;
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

    @org.springframework.beans.factory.annotation.Autowired
    private com.smartedu.smartedu.examination.service.ExamScheduleSync examScheduleSync;

    @org.springframework.beans.factory.annotation.Autowired
    private com.smartedu.smartedu.notification.service.AppNotificationService notificationService;


    private static final DateTimeFormatter VN_DATE_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final DateTimeFormatter VN_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final EnrollmentRepository enrollmentRepository;

    @PersistenceContext
    private EntityManager entityManager;

    public StudentClassController(EnrollmentRepository enrollmentRepository) {
        this.enrollmentRepository = enrollmentRepository;
    }

    /** Các môn học của 1 lớp: id, tên, mô tả (khoa và giáo viên dạy). */
    private List<Map<String, Object>> loadClassSubjects(Integer classId) {
        List<Map<String, Object>> list = new ArrayList<>();
        try {
            @SuppressWarnings("unchecked")
            List<Object[]> rows = entityManager.createNativeQuery(
                            "SELECT s.id_subject, s.subject_name, d.department_name, "
                                    + "(SELECT GROUP_CONCAT(DISTINCT u.full_name SEPARATOR ', ') "
                                    + "   FROM class_subject_teachers cst JOIN users u ON u.id_user = cst.teacher_id "
                                    + "  WHERE cst.class_id = :cId AND cst.subject_id = s.id_subject) "
                                    + "FROM subjects s LEFT JOIN departments d ON d.id_department = s.department_id "
                                    + "WHERE s.id_subject IN ( "
                                    + "   SELECT cst.subject_id FROM class_subject_teachers cst WHERE cst.class_id = :cId "
                                    + "   UNION SELECT cs.subject_id FROM class_subjects cs WHERE cs.class_id = :cId "
                                    + "   UNION SELECT csj.subject_id FROM course_subjects csj "
                                    + "         JOIN classes c ON c.course_id = csj.course_id WHERE c.id_class = :cId ) "
                                    + "ORDER BY s.subject_name")
                    .setParameter("cId", classId).getResultList();
            for (Object[] r : rows) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("subjectId", r[0] != null ? ((Number) r[0]).intValue() : null);
                m.put("subjectName", str(r[1]));
                String dept = r[2] != null ? String.valueOf(r[2]) : "";
                String teachers = r[3] != null ? String.valueOf(r[3]) : "";
                String desc = (teachers.isBlank() ? "Chưa phân công giáo viên" : "Giáo viên: " + teachers)
                        + (dept.isBlank() ? "" : " · " + dept);
                m.put("description", desc);
                m.put("teachers", teachers);
                list.add(m);
            }
        } catch (Exception ignored) {
        }
        return list;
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
                List<Map<String, Object>> classSubjects = loadClassSubjects(classId);
                for (Map<String, Object> sub : classSubjects) {
                    Integer sId = (Integer) sub.get("subjectId");
                    try {
                        sub.put("scores", sId != null ? loadMyScores(classId, sId, ctx.studentId) : null);
                    } catch (Exception ex) {
                        sub.put("scores", null);
                    }
                    int lessonCount = 0;
                    int examCount = 0;
                    if (sId != null) {
                        try {
                            for (Map<String, Object> li : loadLessonItems(classId, sId, ctx.studentId)) {
                                if ("LESSON".equals(li.get("kind"))) lessonCount++;
                                else examCount++;
                            }
                        } catch (Exception ignored) {
                        }
                    }
                    sub.put("lessonCount", lessonCount);
                    sub.put("examCount", examCount);
                }
                java.util.LinkedHashSet<String> teacherSet = new java.util.LinkedHashSet<>();
                for (Map<String, Object> sub : classSubjects) {
                    Object t = sub.get("teachers");
                    if (t != null) {
                        for (String part : String.valueOf(t).split(",")) {
                            if (!part.isBlank()) teacherSet.add(part.trim());
                        }
                    }
                }
                item.put("subjectTeachers", String.join(", ", teacherSet));
                item.put("subjects", classSubjects);
                item.put("classmates", loadClassmates(classId, ctx.studentId));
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
        examScheduleSync.syncNow();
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

        populateHeader(model, ctx, "classes");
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
        model.addAttribute("myHomeworkResults", loadMyHomeworkResults(classId, subjectId, ctx.studentId));
        return "student/subject-detail";
    }

    // ===================== BÀI HỌC & BÀI TẬP VỀ NHÀ (HỌC SINH) =====================

    private static final DateTimeFormatter HW_INPUT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** Trả về {classId, subjectId} của bài học nếu học sinh thuộc lớp đó, ngược lại null. */
    private Integer[] lessonScopeForStudent(Long lessonId, Integer studentId) {
        if (lessonId == null || studentId == null) return null;
        try {
            Object[] r = (Object[]) entityManager.createNativeQuery(
                            "SELECT ce.class_id, l.subject_id FROM teacher_lessons l "
                                    + "JOIN class_enrollments ce ON ce.student_id = :stId AND (ce.class_id = l.class_id "
                                    + "OR ce.class_id IN (SELECT c2.class_id FROM class_subject_teachers c1 "
                                    + "JOIN class_subject_teachers c2 ON c2.teacher_id = c1.teacher_id AND c2.subject_id = c1.subject_id "
                                    + "WHERE c1.class_id = l.class_id AND c1.subject_id = l.subject_id)) "
                                    + "WHERE l.id_lesson = :lId ORDER BY (ce.class_id = l.class_id) DESC LIMIT 1")
                    .setParameter("lId", lessonId).setParameter("stId", studentId).getSingleResult();
            Integer cId = r[0] != null ? ((Number) r[0]).intValue() : null;
            Integer sId = r[1] != null ? ((Number) r[1]).intValue() : null;
            return cId != null ? new Integer[]{cId, sId} : null;
        } catch (Exception e) {
            return null;
        }
    }

    private void ensureHomeworkEndDateColumn() {
        try {
            Number n = (Number) entityManager.createNativeQuery(
                    "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() "
                            + "AND TABLE_NAME = 'teacher_lesson_homeworks' AND COLUMN_NAME = 'end_date'").getSingleResult();
            if (n == null || n.longValue() == 0L) {
                entityManager.createNativeQuery(
                        "ALTER TABLE teacher_lesson_homeworks ADD COLUMN end_date VARCHAR(30) NULL").executeUpdate();
            }
        } catch (Exception ignored) {
        }
    }

    /** Thời gian kết thúc: lấy cột end_date, nếu trống thì bằng thời gian bắt đầu + 7 ngày. */
    private static LocalDateTime homeworkEnd(Object start, Object end) {
        LocalDateTime e = toDateTime(end);
        if (e != null) return e;
        LocalDateTime s = toDateTime(start);
        return s != null ? s.plusDays(7) : null;
    }

    @GetMapping("/lesson")
    @Transactional
    public String lessonDetail(@RequestParam("lessonId") Long lessonId,
                               Model model, Principal principal, RedirectAttributes ra) {
        StudentCtx ctx = resolveStudent(principal);
        Integer[] scope = lessonScopeForStudent(lessonId, ctx.studentId);
        if (scope == null) {
            ra.addFlashAttribute("errorMessage", "Bạn không xem được bài học này.");
            return "redirect:/student/dashboard";
        }
        ensureHomeworkEndDateColumn();
        ensureHomeworkReopenTable();
        Integer classId = scope[0];
        Integer subjectId = scope[1];

        String title = "-", summary = "", content = "", subjectName = "-", className = "-";
        try {
            Object[] r = (Object[]) entityManager.createNativeQuery(
                            "SELECT l.title, l.summary, l.content, s.subject_name, c.class_name FROM teacher_lessons l "
                                    + "LEFT JOIN subjects s ON s.id_subject = l.subject_id "
                                    + "LEFT JOIN classes c ON c.id_class = l.class_id WHERE l.id_lesson = :lId")
                    .setParameter("lId", lessonId).getSingleResult();
            title = str(r[0]);
            summary = r[1] != null ? String.valueOf(r[1]) : "";
            content = r[2] != null ? String.valueOf(r[2]) : "";
            subjectName = str(r[3]);
            className = str(r[4]);
        } catch (Exception ignored) {
        }

        List<Map<String, Object>> videos = new ArrayList<>();
        List<Map<String, Object>> documents = new ArrayList<>();
        try {
            List<Object[]> rows = entityManager.createNativeQuery(
                            "SELECT id_material, material_type, title, content_or_url, file_name, stored_file_name "
                                    + "FROM teacher_lesson_materials WHERE lesson_id = :lId ORDER BY id_material ASC")
                    .setParameter("lId", lessonId).getResultList();
            for (Object[] r : rows) {
                Map<String, Object> m = new LinkedHashMap<>();
                String type = r[1] != null ? String.valueOf(r[1]).toUpperCase(Locale.ROOT) : "";
                m.put("title", str(r[2]));
                m.put("note", r[3] != null ? String.valueOf(r[3]) : "");
                if ("VIDEO".equals(type)) {
                    m.put("url", r[3] != null ? String.valueOf(r[3]) : "");
                    videos.add(m);
                } else {
                    boolean hasFile = r[5] != null && !String.valueOf(r[5]).isBlank();
                    m.put("hasFile", hasFile);
                    m.put("fileName", r[4] != null ? String.valueOf(r[4]) : "");
                    m.put("viewUrl", "/student/lesson/material/" + ((Number) r[0]).longValue());
                    documents.add(m);
                }
            }
        } catch (Exception ignored) {
        }

        List<Map<String, Object>> homeworks = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();
        try {
            List<Object[]> rows = entityManager.createNativeQuery(
                            "SELECT id_homework, title, description, due_date, end_date "
                                    + "FROM teacher_lesson_homeworks WHERE lesson_id = :lId ORDER BY id_homework ASC")
                    .setParameter("lId", lessonId).getResultList();
            for (Object[] r : rows) {
                long hwId = ((Number) r[0]).longValue();
                LocalDateTime start = toDateTime(r[3]);
                LocalDateTime end = homeworkEnd(r[3], r[4]);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", hwId);
                m.put("title", str(r[1]));
                String rawDesc = r[2] != null ? String.valueOf(r[2]) : "";
                m.put("description", com.smartedu.smartedu.examination.service.HomeworkQuiz.visibleText(rawDesc));
                // Bài tập tự chấm: câu hỏi chọn từ ngân hàng (thẻ [quiz:...] trong mô tả)
                m.put("quizCount", com.smartedu.smartedu.examination.service.HomeworkQuiz.questionIds(rawDesc).size());
                m.put("startText", start != null ? start.format(VN_DATE_TIME) : "Không giới hạn");
                m.put("endText", end != null ? end.format(VN_DATE_TIME) : "Không giới hạn");
                // Bài tập không còn thời gian bắt đầu: học sinh nộp được ngay khi giáo viên lưu, chỉ chặn sau hạn nộp.
                boolean closed = end != null && now.isAfter(end);

                List<Map<String, Object>> files = new ArrayList<>();
                try {
                    List<Object[]> fRows = entityManager.createNativeQuery(
                                    "SELECT id_hw_file, file_name FROM teacher_lesson_homework_files "
                                            + "WHERE homework_id = :hwId ORDER BY id_hw_file ASC")
                            .setParameter("hwId", hwId).getResultList();
                    for (Object[] f : fRows) {
                        Map<String, Object> fm = new LinkedHashMap<>();
                        fm.put("fileName", str(f[1]));
                        fm.put("viewUrl", "/student/lesson/homework-file/" + ((Number) f[0]).longValue());
                        files.add(fm);
                    }
                } catch (Exception ignored) {
                }
                m.put("files", files);

                try {
                    List<Object[]> sub = entityManager.createNativeQuery(
                                    "SELECT id_submission, file_name, stored_file_name, submitted_at, score, feedback, submission_note "
                                            + "FROM teacher_homework_submissions WHERE homework_id = :hwId AND student_id = :stId "
                                            + "ORDER BY id_submission DESC LIMIT 1")
                            .setParameter("hwId", hwId).setParameter("stId", ctx.studentId).getResultList();
                    if (!sub.isEmpty()) {
                        Object[] s = sub.get(0);
                        boolean hasFile = s[2] != null && !String.valueOf(s[2]).isBlank();
                        m.put("submitted", hasFile);
                        m.put("submissionFile", s[1] != null ? String.valueOf(s[1]) : "");
                        m.put("submissionUrl", "/student/lesson/submission/" + ((Number) s[0]).longValue());
                        m.put("submittedAt", formatDateTime(s[3]));
                        m.put("score", s[4] != null ? fmt(((Number) s[4]).doubleValue()) : null);
                        m.put("feedback", s[5] != null ? String.valueOf(s[5]) : "");
                        m.put("note", s[6] != null ? String.valueOf(s[6]) : "");
                    } else {
                        m.put("submitted", false);
                    }
                } catch (Exception ignored) {
                    m.put("submitted", false);
                }
                boolean graded = m.get("score") != null;
                m.put("autoGraded", String.valueOf(m.getOrDefault("note", ""))
                        .startsWith(com.smartedu.smartedu.examination.service.HomeworkQuiz.AUTO_NOTE_PREFIX));
                LocalDateTime reopenUntil = reopenUntil(hwId, ctx.studentId);
                boolean reopened = reopenUntil != null;
                m.put("graded", graded);
                m.put("reopened", reopened);
                m.put("canSubmit", reopened || (!graded && !closed));
                m.put("canDelete", !graded && (reopened || !closed) && Boolean.TRUE.equals(m.get("submitted")));
                if (reopened) {
                    m.put("stateText", "Mở nộp lại đến " + reopenUntil.format(VN_DATE_TIME));
                    m.put("stateClass", "blue");
                } else {
                    m.put("stateText", graded ? "Khóa nộp bài" : (closed ? "Đã hết hạn nộp" : "Đang mở nộp bài"));
                    m.put("stateClass", graded || closed ? "gray" : "green");
                }
                homeworks.add(m);
            }
        } catch (Exception ignored) {
        }

        populateHeader(model, ctx, "classes");
        model.addAttribute("lessonId", lessonId);
        model.addAttribute("classId", classId);
        model.addAttribute("subjectId", subjectId);
        model.addAttribute("lessonTitle", title);
        model.addAttribute("lessonSummary", summary);
        model.addAttribute("lessonContent", content);
        model.addAttribute("subjectName", subjectName);
        model.addAttribute("className", className);
        model.addAttribute("videos", videos);
        model.addAttribute("documents", documents);
        model.addAttribute("homeworks", homeworks);
        return "student/lesson-detail";
    }

    /** Báo cho giáo viên dạy môn ở lớp của học sinh: học sinh vừa nộp (hoặc nộp lại) bài tập. */
    private void notifyTeacherSubmission(Long lessonId, Long homeworkId, Integer studentId, boolean resubmit) {
        try {
            Integer[] scope = lessonScopeForStudent(lessonId, studentId);
            if (scope == null) return;
            Object nm = entityManager.createNativeQuery(
                            "SELECT COALESCE(NULLIF(full_name, ''), username) FROM users WHERE id_user = :id")
                    .setParameter("id", studentId).getSingleResult();
            Object hw = entityManager.createNativeQuery("SELECT title FROM teacher_lesson_homeworks WHERE id_homework = :id")
                    .setParameter("id", homeworkId).getSingleResult();
            Object cls = entityManager.createNativeQuery("SELECT class_name FROM classes WHERE id_class = :id")
                    .setParameter("id", scope[0]).getSingleResult();
            String studentName = nm != null ? String.valueOf(nm) : "Học sinh";
            String hwTitle = hw != null ? String.valueOf(hw) : "bài tập";
            String link = "/teacher/class-detail/lesson/" + lessonId + "?classId=" + scope[0]
                    + (scope[1] != null ? "&subjectId=" + scope[1] : "");
            notificationService.notifyTeachersOfClassSubject(scope[0], scope[1],
                    (resubmit ? "Nộp lại bài tập: " : "Bài nộp mới: ") + hwTitle,
                    com.smartedu.smartedu.notification.service.AppNotificationService.withLink(studentName + " lớp " + (cls != null ? cls : "") + " đã "
                            + (resubmit ? "nộp lại" : "nộp") + " bài tập " + hwTitle + ".", link));
        } catch (Exception ignored) {
        }
    }

    @PostMapping("/lesson/homework/submit")
    @Transactional
    public String submitHomework(@RequestParam("homeworkId") Long homeworkId,
                                 @RequestParam(value = "file", required = false) MultipartFile file,
                                 @RequestParam(value = "note", required = false) String note,
                                 Principal principal, RedirectAttributes ra) {
        StudentCtx ctx = resolveStudent(principal);
        Long lessonId = null;
        Object startRaw = null, endRaw = null;
        try {
            ensureHomeworkEndDateColumn();
            ensureHomeworkReopenTable();
            Object[] r = (Object[]) entityManager.createNativeQuery(
                            "SELECT lesson_id, due_date, end_date FROM teacher_lesson_homeworks WHERE id_homework = :id")
                    .setParameter("id", homeworkId).getSingleResult();
            lessonId = r[0] != null ? ((Number) r[0]).longValue() : null;
            startRaw = r[1];
            endRaw = r[2];
        } catch (Exception ignored) {
        }
        if (lessonScopeForStudent(lessonId, ctx.studentId) == null) {
            ra.addFlashAttribute("errorMessage", "Bạn không nộp được bài tập này.");
            return "redirect:/student/dashboard";
        }
        String back = "redirect:/student/lesson?lessonId=" + lessonId;

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime start = toDateTime(startRaw);
        LocalDateTime end = homeworkEnd(startRaw, endRaw);
        boolean reopened = reopenUntil(homeworkId, ctx.studentId) != null;
        if (!reopened && end != null && now.isAfter(end)) {
            ra.addFlashAttribute("errorMessage", "Đã quá thời gian kết thúc (" + end.format(VN_DATE_TIME) + "), bạn chỉ xem được bài tập.");
            return back;
        }
        if (!reopened && isHomeworkGraded(homeworkId, ctx.studentId)) {
            ra.addFlashAttribute("errorMessage", "Giáo viên đã chấm bài này nên không nộp lại được nữa.");
            return back;
        }
        if (file == null || file.isEmpty()) {
            ra.addFlashAttribute("errorMessage", "Vui lòng chọn file bài làm trước khi nộp.");
            return back;
        }

        try {
            String orig = file.getOriginalFilename() != null
                    ? Paths.get(file.getOriginalFilename()).getFileName().toString() : "bai-lam";
            String stored = UUID.randomUUID() + "_" + orig;
            Path dir = Paths.get(System.getProperty("java.io.tmpdir"), "smartedu-materials");
            Files.createDirectories(dir);
            Files.copy(file.getInputStream(), dir.resolve(stored), StandardCopyOption.REPLACE_EXISTING);
            String noteVal = note != null ? note.trim() : "";

            List<?> existing = entityManager.createNativeQuery(
                            "SELECT id_submission FROM teacher_homework_submissions WHERE homework_id = :hwId AND student_id = :stId "
                                    + "ORDER BY id_submission DESC LIMIT 1")
                    .setParameter("hwId", homeworkId).setParameter("stId", ctx.studentId).getResultList();
            if (!existing.isEmpty()) {
                entityManager.createNativeQuery(
                                "UPDATE teacher_homework_submissions SET file_name = :fn, stored_file_name = :sf, "
                                        + "submission_note = :note, submitted_at = NOW(), score = NULL, feedback = NULL WHERE id_submission = :id")
                        .setParameter("fn", orig).setParameter("sf", stored).setParameter("note", noteVal)
                        .setParameter("id", ((Number) existing.get(0)).longValue())
                        .executeUpdate();
            } else {
                entityManager.createNativeQuery(
                                "INSERT INTO teacher_homework_submissions (lesson_id, homework_id, student_id, submission_note, "
                                        + "file_name, stored_file_name, submitted_at) VALUES (:lId, :hwId, :stId, :note, :fn, :sf, NOW())")
                        .setParameter("lId", lessonId).setParameter("hwId", homeworkId).setParameter("stId", ctx.studentId)
                        .setParameter("note", noteVal).setParameter("fn", orig).setParameter("sf", stored)
                        .executeUpdate();
            }
            if (reopened) {
                try {
                    entityManager.createNativeQuery("DELETE FROM teacher_homework_reopens WHERE homework_id = :hwId AND student_id = :stId")
                            .setParameter("hwId", homeworkId).setParameter("stId", ctx.studentId).executeUpdate();
                } catch (Exception ignored) {
                }
            }
            notifyTeacherSubmission(lessonId, homeworkId, ctx.studentId, !existing.isEmpty());
            ra.addFlashAttribute("successMessage", "Đã nộp bài: " + orig);
        } catch (Exception ex) {
            ra.addFlashAttribute("errorMessage", "Không nộp được bài: " + ex.getMessage());
        }
        return back;
    }

    @PostMapping("/lesson/homework/delete")
    @Transactional
    public String deleteHomeworkSubmission(@RequestParam("homeworkId") Long homeworkId,
                                           Principal principal, RedirectAttributes ra) {
        StudentCtx ctx = resolveStudent(principal);
        Long lessonId = null;
        Object startRaw = null, endRaw = null;
        try {
            ensureHomeworkEndDateColumn();
            ensureHomeworkReopenTable();
            Object[] r = (Object[]) entityManager.createNativeQuery(
                            "SELECT lesson_id, due_date, end_date FROM teacher_lesson_homeworks WHERE id_homework = :id")
                    .setParameter("id", homeworkId).getSingleResult();
            lessonId = r[0] != null ? ((Number) r[0]).longValue() : null;
            startRaw = r[1];
            endRaw = r[2];
        } catch (Exception ignored) {
        }
        if (lessonScopeForStudent(lessonId, ctx.studentId) == null) {
            ra.addFlashAttribute("errorMessage", "Bạn không xóa được bài nộp này.");
            return "redirect:/student/dashboard";
        }
        String back = "redirect:/student/lesson?lessonId=" + lessonId;
        LocalDateTime end = homeworkEnd(startRaw, endRaw);
        if (end != null && LocalDateTime.now().isAfter(end) && reopenUntil(homeworkId, ctx.studentId) == null) {
            ra.addFlashAttribute("errorMessage", "Đã quá hạn nộp, bạn không xóa được bài đã nộp.");
            return back;
        }
        if (isHomeworkGraded(homeworkId, ctx.studentId)) {
            ra.addFlashAttribute("errorMessage", "Giáo viên đã chấm bài này nên không xóa được nữa.");
            return back;
        }
        try {
            @SuppressWarnings("unchecked")
            List<Object> stored = entityManager.createNativeQuery(
                            "SELECT stored_file_name FROM teacher_homework_submissions WHERE homework_id = :hwId AND student_id = :stId")
                    .setParameter("hwId", homeworkId).setParameter("stId", ctx.studentId).getResultList();
            int n = entityManager.createNativeQuery(
                            "DELETE FROM teacher_homework_submissions WHERE homework_id = :hwId AND student_id = :stId AND score IS NULL")
                    .setParameter("hwId", homeworkId).setParameter("stId", ctx.studentId).executeUpdate();
            if (n > 0) {
                Path dir = Paths.get(System.getProperty("java.io.tmpdir"), "smartedu-materials");
                for (Object sf : stored) {
                    if (sf == null) continue;
                    String name = Paths.get(String.valueOf(sf)).getFileName().toString();
                    try {
                        Files.deleteIfExists(dir.resolve(name));
                    } catch (Exception ignored) {
                    }
                }
                ra.addFlashAttribute("successMessage", "Đã xóa bài đã nộp.");
            } else {
                ra.addFlashAttribute("errorMessage", "Không có bài nộp nào để xóa.");
            }
        } catch (Exception ex) {
            ra.addFlashAttribute("errorMessage", "Không xóa được bài đã nộp: " + ex.getMessage());
        }
        return back;
    }

    private void ensureHomeworkReopenTable() {
        try {
            entityManager.createNativeQuery(
                    "CREATE TABLE IF NOT EXISTS teacher_homework_reopens ("
                            + "id_reopen BIGINT AUTO_INCREMENT PRIMARY KEY, "
                            + "homework_id BIGINT NOT NULL, "
                            + "student_id INT NOT NULL, "
                            + "reopened_until DATETIME NOT NULL, "
                            + "created_at DATETIME NULL, "
                            + "UNIQUE KEY uk_hw_reopen (homework_id, student_id))").executeUpdate();
        } catch (Exception ignored) {
        }
    }

    private LocalDateTime reopenUntil(Long homeworkId, Integer studentId) {
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT reopened_until FROM teacher_homework_reopens "
                                    + "WHERE homework_id = :hwId AND student_id = :stId AND reopened_until > NOW() LIMIT 1")
                    .setParameter("hwId", homeworkId).setParameter("stId", studentId).getResultList();
            return rows.isEmpty() ? null : toDateTime(rows.get(0));
        } catch (Exception ex) {
            return null;
        }
    }

    private boolean isHomeworkGraded(Long homeworkId, Integer studentId) {
        try {
            Number n = (Number) entityManager.createNativeQuery(
                            "SELECT COUNT(*) FROM teacher_homework_submissions WHERE homework_id = :hwId AND student_id = :stId AND score IS NOT NULL")
                    .setParameter("hwId", homeworkId).setParameter("stId", studentId).getSingleResult();
            return n != null && n.longValue() > 0;
        } catch (Exception ex) {
            return false;
        }
    }

    @GetMapping("/lesson/material/{id}")
    public ResponseEntity<Resource> viewMaterial(@PathVariable("id") Long id, Principal principal) {
        return serveIfAllowed("SELECT file_name, stored_file_name, lesson_id FROM teacher_lesson_materials WHERE id_material = :id",
                id, principal, false);
    }

    @GetMapping("/lesson/homework-file/{id}")
    public ResponseEntity<Resource> viewHomeworkFile(@PathVariable("id") Long id, Principal principal) {
        return serveIfAllowed("SELECT f.file_name, f.stored_file_name, h.lesson_id FROM teacher_lesson_homework_files f "
                + "JOIN teacher_lesson_homeworks h ON h.id_homework = f.homework_id WHERE f.id_hw_file = :id", id, principal, false);
    }

    @GetMapping("/lesson/submission/{id}")
    public ResponseEntity<Resource> viewMySubmission(@PathVariable("id") Long id, Principal principal) {
        return serveIfAllowed("SELECT file_name, stored_file_name, lesson_id, student_id FROM teacher_homework_submissions "
                + "WHERE id_submission = :id", id, principal, true);
    }

    private ResponseEntity<Resource> serveIfAllowed(String sql, Long id, Principal principal, boolean ownOnly) {
        try {
            StudentCtx ctx = resolveStudent(principal);
            List<?> rows = entityManager.createNativeQuery(sql).setParameter("id", id).getResultList();
            if (rows.isEmpty()) return ResponseEntity.notFound().build();
            Object[] r = (Object[]) rows.get(0);
            Long lessonId = r[2] != null ? ((Number) r[2]).longValue() : null;
            if (lessonScopeForStudent(lessonId, ctx.studentId) == null) return ResponseEntity.status(403).build();
            if (ownOnly && (r[3] == null || ((Number) r[3]).intValue() != ctx.studentId)) return ResponseEntity.status(403).build();
            String origName = r[0] != null ? String.valueOf(r[0]) : "file";
            String storedName = r[1] != null ? String.valueOf(r[1]) : "";
            if (storedName.isBlank()) return ResponseEntity.notFound().build();
            Path base = Paths.get(System.getProperty("java.io.tmpdir"), "smartedu-materials").normalize();
            Path filePath = base.resolve(storedName).normalize();
            if (!filePath.startsWith(base) || !Files.exists(filePath)) return ResponseEntity.notFound().build();
            Resource resource = new UrlResource(filePath.toUri());
            MediaType mediaType = MediaTypeFactory.getMediaType(origName).orElse(MediaType.APPLICATION_OCTET_STREAM);
            return ResponseEntity.ok()
                    .contentType(mediaType)
                    .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + origName.replace("\"", "_") + "\"")
                    .body(resource);
        } catch (Exception ex) {
            return ResponseEntity.internalServerError().build();
        }
    }

    private String normalizeTab(String tab) {
        if ("lessons".equals(tab) || "scores".equals(tab)) return tab;
        return "lessons";
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadClassmates(Integer classId, Integer me) {
        List<Map<String, Object>> list = new ArrayList<>();
        try {
            List<Object[]> rows = entityManager.createNativeQuery(
                            "SELECT u.id_user, u.full_name, u.username, MIN(ce.enrolled_at), u.email, u.phone "
                                    + "FROM class_enrollments ce JOIN users u ON u.id_user = ce.student_id "
                                    + "WHERE ce.class_id = :cId "
                                    + "GROUP BY u.id_user, u.full_name, u.username, u.email, u.phone "
                                    + "ORDER BY u.full_name")
                    .setParameter("cId", classId).getResultList();
            for (Object[] r : rows) {
                Map<String, Object> m = new LinkedHashMap<>();
                Integer id = r[0] != null ? ((Number) r[0]).intValue() : null;
                m.put("fullName", str(r[1]));
                m.put("username", str(r[2]));
                m.put("enrolledAt", formatDate(r[3]));
                m.put("email", r[4] != null && !String.valueOf(r[4]).isBlank() ? String.valueOf(r[4]) : "-");
                m.put("phone", r[5] != null && !String.valueOf(r[5]).isBlank() ? String.valueOf(r[5]) : "-");
                m.put("isMe", id != null && id.equals(me));
                list.add(m);
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    @SuppressWarnings("unchecked")
    List<Map<String, Object>> loadLessonItems(Integer classId, Integer subjectId, Integer studentId) {
        List<Map<String, Object>> items = new ArrayList<>();
        try {
            List<Object[]> rows = entityManager.createNativeQuery(
                            "SELECT id_lesson, title, summary, created_at FROM teacher_lessons "
                                    + "WHERE class_id IN (:cIds) AND subject_id = :sId")
                    .setParameter("cIds", siblingClassIds(classId, subjectId)).setParameter("sId", subjectId).getResultList();
            for (Object[] r : rows) {
                Map<String, Object> m = new LinkedHashMap<>();
                LocalDateTime at = toDateTime(r[3]);
                m.put("kind", "LESSON");
                m.put("kindLabel", "Bài học");
                m.put("detailUrl", "/student/lesson?lessonId=" + ((Number) r[0]).longValue());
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
                                    + "WHERE e.class_id IN (:cIds) AND e.subject_id = :sId AND UPPER(e.approval_status) = 'ASSIGNED'")
                    .setParameter("cIds", siblingClassIds(classId, subjectId)).setParameter("sId", subjectId).setParameter("stId", studentId)
                    .getResultList();
            for (Object[] r : rows) {
                Map<String, Object> m = new LinkedHashMap<>();
                String cat = r[2] != null ? String.valueOf(r[2]).trim().toUpperCase(Locale.ROOT) : "";
                LocalDateTime start = toDateTime(r[4]);
                int duration = r[3] != null ? ((Number) r[3]).intValue() : 0;
                m.put("kind", "EXAM");
                m.put("kindLabel", categoryLabel(cat));
                m.put("startAt", start);
                m.put("durationMinutes", duration);
                m.put("done", r[6] != null);
                m.put("detailUrl", "/student/subject?classId=" + classId + "&subjectId=" + subjectId);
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
                    String takeUrl = "/student/exam?examId=" + ((Number) r[0]).longValue() + "&classId=" + classId;
                    m.put("takeUrl", takeUrl);
                    m.put("detailUrl", takeUrl);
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

    /**
     * Kết quả bài tập về nhà của học sinh trong môn, xếp theo thứ tự bài học.
     * Trạng thái "Đóng" khi giáo viên đã chấm (và chưa mở cho nộp lại), ngược lại là "Mở".
     */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadMyHomeworkResults(Integer classId, Integer subjectId, Integer studentId) {
        List<Map<String, Object>> list = new ArrayList<>();
        ensureHomeworkReopenTable();
        try {
            List<Object[]> rows = entityManager.createNativeQuery(
                            "SELECT hw.id_homework, hw.title, l.id_lesson, l.title, "
                                    + "(SELECT s.id_submission FROM teacher_homework_submissions s WHERE s.homework_id = hw.id_homework AND s.student_id = :stId ORDER BY s.id_submission DESC LIMIT 1), "
                                    + "(SELECT s.file_name FROM teacher_homework_submissions s WHERE s.homework_id = hw.id_homework AND s.student_id = :stId ORDER BY s.id_submission DESC LIMIT 1), "
                                    + "(SELECT s.stored_file_name FROM teacher_homework_submissions s WHERE s.homework_id = hw.id_homework AND s.student_id = :stId ORDER BY s.id_submission DESC LIMIT 1), "
                                    + "(SELECT s.score FROM teacher_homework_submissions s WHERE s.homework_id = hw.id_homework AND s.student_id = :stId ORDER BY s.id_submission DESC LIMIT 1), "
                                    + "(SELECT s.submitted_at FROM teacher_homework_submissions s WHERE s.homework_id = hw.id_homework AND s.student_id = :stId ORDER BY s.id_submission DESC LIMIT 1) "
                                    + "FROM teacher_lesson_homeworks hw JOIN teacher_lessons l ON l.id_lesson = hw.lesson_id "
                                    + "WHERE l.class_id IN (:cIds) AND l.subject_id = :sId "
                                    + "ORDER BY l.created_at ASC, l.id_lesson ASC, hw.id_homework ASC")
                    .setParameter("stId", studentId).setParameter("cIds", siblingClassIds(classId, subjectId))
                    .setParameter("sId", subjectId).getResultList();
            int i = 1;
            for (Object[] r : rows) {
                long hwId = ((Number) r[0]).longValue();
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("no", i++);
                m.put("homeworkTitle", str(r[1]));
                m.put("lessonTitle", str(r[3]));
                m.put("lessonUrl", "/student/lesson?lessonId=" + ((Number) r[2]).longValue());
                boolean hasFile = r[6] != null && !String.valueOf(r[6]).isBlank();
                m.put("fileName", hasFile ? (r[5] != null ? String.valueOf(r[5]) : "Tệp đã nộp") : null);
                m.put("fileUrl", hasFile && r[4] != null ? "/student/lesson/submission/" + ((Number) r[4]).longValue() : null);
                m.put("score", r[7] != null ? fmt(((Number) r[7]).doubleValue()) : "Chưa chấm");
                m.put("submittedAt", hasFile ? formatDateTime(r[8]) : "-");
                boolean graded = r[7] != null;
                boolean reopened = reopenUntil(hwId, studentId) != null;
                boolean open = !graded || reopened;
                m.put("statusText", open ? "Mở" : "Đóng");
                m.put("statusClass", open ? "green" : "gray");
                list.add(m);
            }
        } catch (Exception ignored) {
        }
        return list;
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
                                    + "AND hw.class_id IN (:cIds) AND hw.subject_id = :sId "
                                    + "GROUP BY hs.homework_id ORDER BY best DESC")
                    .setParameter("stId", studentId).setParameter("cIds", siblingClassIds(classId, subjectId)).setParameter("sId", subjectId)
                    .setMaxResults(3).getResultList();
            for (Object v : rows) if (v != null) hw.add(((Number) v).doubleValue());
        } catch (Exception ignored) {
        }
        try {
            List<Object[]> rows = entityManager.createNativeQuery(
                            "SELECT e.exam_category, s.score FROM teacher_exam_submissions s "
                                    + "JOIN teacher_class_exams e ON e.id_exam = s.exam_id "
                                    + "WHERE s.student_id = :stId AND s.score IS NOT NULL "
                                    + "AND e.class_id IN (:cIds) AND e.subject_id = :sId ORDER BY s.updated_at DESC")
                    .setParameter("stId", studentId).setParameter("cIds", siblingClassIds(classId, subjectId)).setParameter("sId", subjectId)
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
                                    + "WHERE s.student_id = :stId AND e.class_id IN (:cIds) AND e.subject_id = :sId "
                                    + "ORDER BY s.submitted_at")
                    .setParameter("stId", studentId).setParameter("cIds", siblingClassIds(classId, subjectId)).setParameter("sId", subjectId)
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
    }

    private record StudentCtx(String login, Integer studentId, String fullName) {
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
