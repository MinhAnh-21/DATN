package com.smartedu.smartedu.teacher.controller;

import com.smartedu.smartedu.teacher.repository.AssignmentRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.security.Principal;
import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Controller
@RequestMapping("/teacher")
public class TeacherExamController {

    private final AssignmentRepository assignmentRepository;
    private final PlatformTransactionManager transactionManager;

    @PersistenceContext
    private EntityManager entityManager;

    @org.springframework.beans.factory.annotation.Autowired
    private com.smartedu.smartedu.notification.service.AppNotificationService notificationService;

    /** Báo cho Academic (chuông thông báo) khi giáo viên gửi yêu cầu xét duyệt đề giữa kỳ / cuối kỳ. */
    private void notifyAcademicApprovalRequest(Integer classId, Integer subjectId, String cat) {
        if (classId == null || subjectId == null) return;
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT e.title, c.class_name, s.subject_name, u.full_name, e.id_exam FROM teacher_class_exams e "
                                    + "LEFT JOIN classes c ON c.id_class = e.class_id "
                                    + "LEFT JOIN subjects s ON s.id_subject = e.subject_id "
                                    + "LEFT JOIN users u ON u.id_user = e.teacher_id "
                                    + "WHERE e.class_id IN (:cIds) AND e.subject_id = :sId AND UPPER(e.exam_category) = :cat "
                                    + "ORDER BY e.id_exam DESC LIMIT 1")
                    .setParameter("cIds", siblingClassIds(classId, subjectId))
                    .setParameter("sId", subjectId)
                    .setParameter("cat", cat)
                    .getResultList();
            if (rows.isEmpty()) return;
            Object[] r = (Object[]) rows.get(0);
            String title = r[0] != null ? String.valueOf(r[0]) : categoryLabel(cat);
            notificationService.notifyAcademicStaff(
                    "Yêu cầu xét duyệt: " + title,
                    "Giáo viên " + (r[3] != null ? r[3] : "") + " gửi yêu cầu duyệt " + categoryLabel(cat).toLowerCase(Locale.ROOT)
                            + " lớp " + (r[1] != null ? r[1] : "-") + " môn " + (r[2] != null ? r[2] : "-") + ". [Mã đề #" + r[4] + "]");
        } catch (Exception ignored) {
        }
    }

    public TeacherExamController(AssignmentRepository assignmentRepository,
                                 PlatformTransactionManager transactionManager) {
        this.assignmentRepository = assignmentRepository;
        this.transactionManager = transactionManager;
    }

    @PostMapping("/class-detail/exams")
    @Transactional
    public String createExam(@RequestParam("classId") Integer classId,
                             @RequestParam(value = "subjectId", required = false) Integer subjectId,
                             @RequestParam(value = "title", required = false) String title,
                             @RequestParam(value = "examCategory", required = false) String examCategory,
                             @RequestParam(value = "durationMinutes", required = false) Integer durationMinutes,
                             @RequestParam(value = "dueDate", required = false) String dueDate,
                             @RequestParam(value = "notes", required = false) String notes,
                             @RequestParam(value = "displayOrder", required = false) Integer displayOrder,
                             @RequestParam(value = "mcqQuestionIds", required = false) String mcqQuestionIds,
                             @RequestParam(value = "fillQuestionIds", required = false) String fillQuestionIds,
                             @RequestParam(value = "submitForApproval", required = false, defaultValue = "false") boolean submitForApproval,
                             HttpSession session,
                             Principal principal,
                             RedirectAttributes ra) {
        Integer teacherId = resolveTeacherId(principal);
        String cat = resolveCategoryFromTitleOrParam(title, examCategory);
        String targetView = viewNameForCategory(cat);

        if (hasExistingExamInCategory(classId, subjectId, cat, null)) {
            ra.addFlashAttribute(
                    "flashError",
                    "Mỗi lớp/môn chỉ được tạo tối đa 1 bài " + categoryLabel(cat).toLowerCase(Locale.ROOT)
                            + ". Vui lòng dùng nút Sửa hoặc Xóa bài kiểm tra hiện có."
            );
            return redirectDetail(classId, subjectId, "lessons", cat);
        }

        if (countLessons(classId, subjectId) == 0) {
            ra.addFlashAttribute("flashError", "Cần có ít nhất 1 bài học trước khi tạo bài kiểm tra.");
            return redirectDetail(classId, subjectId, "lessons", cat);
        }

        List<String> mcqList = parseCsvIds(mcqQuestionIds);
        List<String> fillList = parseCsvIds(fillQuestionIds);
        String quotaErr = validateAndNormalizeQuestionCounts(cat, mcqList, fillList);
        if (quotaErr != null) {
            ra.addFlashAttribute("flashError", quotaErr);
            return redirectDetail(classId, subjectId, targetView, cat);
        }
        if ("QUIZ_15M".equals(cat)) {
            fillList = Collections.emptyList();
        }

        RowMap academicCfg = resolveAcademicExamConfig(classId, subjectId, cat);
        int resolvedDuration = "QUIZ_15M".equals(cat)
                ? 15
                : (Integer) academicCfg.getOrDefault("durationMinutes", defaultDuration(cat));
        if (!"QUIZ_15M".equals(cat) && durationMinutes != null && durationMinutes > 0 && academicCfg.get("scheduleRaw") == null) {
            resolvedDuration = durationMinutes;
        }

        String resolvedDueDate;
        if ("QUIZ_15M".equals(cat)) {
            if (dueDate == null || dueDate.isBlank()) {
                ra.addFlashAttribute("flashError", "Vui lòng chọn thời gian bắt đầu làm bài cho bài kiểm tra 15 phút.");
                return redirectDetail(classId, subjectId, targetView, "QUIZ_15M");
            }
            resolvedDueDate = normalizeDateTimeString(dueDate);
        } else {
            String cfgSchedule = scheduleRawOf(academicCfg);
            if (cfgSchedule.isEmpty() && dueDate != null && !dueDate.isBlank()) {
                cfgSchedule = normalizeDateTimeString(dueDate);
            }
            resolvedDueDate = cfgSchedule;
        }

        // Số thứ tự hiển thị được tính tự động theo ngày (xem TeacherLessonController)
        int resolvedOrder = nextSequenceOrder(classId, subjectId);
        boolean needsApproval = "MIDTERM".equals(cat) || "FINAL".equals(cat);
        String initialStatus = needsApproval
                ? (submitForApproval ? "PENDING_ACADEMIC" : "DRAFT")
                : "ACTIVE";
        String finalTitle = (title != null && !title.isBlank()) ? title.trim() : defaultExamTitle(cat, subjectId);

        try {
            entityManager.createNativeQuery(
                            "INSERT INTO teacher_class_exams ("
                                    + "teacher_id, class_id, subject_id, title, exam_category, duration_minutes, "
                                    + "due_date, notes, display_order, approval_status, mcq_question_ids, fill_question_ids) "
                                    + "VALUES (:tId, :cId, :sId, :title, :cat, :dur, :due, :notes, :ord, :status, :mcqIds, :fillIds)"
                    )
                    .setParameter("tId", teacherId != null ? teacherId : 0)
                    .setParameter("cId", classId)
                    .setParameter("sId", subjectId != null ? subjectId : 0)
                    .setParameter("title", finalTitle)
                    .setParameter("cat", cat)
                    .setParameter("dur", resolvedDuration)
                    .setParameter("due", resolvedDueDate)
                    .setParameter("notes", notes != null ? notes.trim() : "")
                    .setParameter("ord", resolvedOrder)
                    .setParameter("status", initialStatus)
                    .setParameter("mcqIds", String.join(",", mcqList))
                    .setParameter("fillIds", String.join(",", fillList))
                    .executeUpdate();

            if (session != null) {
                session.removeAttribute(examDraftSessionKey(classId, subjectId, cat));
            }

            if (needsApproval && "PENDING_ACADEMIC".equals(initialStatus)) {
                notifyAcademicApprovalRequest(classId, subjectId, cat);
                ra.addFlashAttribute(
                        "flashSuccess",
                        "Đã lưu và gửi yêu cầu duyệt đề " + categoryLabel(cat).toLowerCase(Locale.ROOT)
                                + " cho Academic. Sau khi được Academic duyệt, đề thi sẽ sẵn sàng giao cho học sinh."
                );
            } else if (needsApproval) {
                ra.addFlashAttribute(
                        "flashSuccess",
                        "Đã lưu đề " + categoryLabel(cat).toLowerCase(Locale.ROOT)
                                + ". Hãy nhấn Gửi yêu cầu để gửi cho Academic duyệt."
                );
            } else {
                ra.addFlashAttribute("flashSuccess", "Đã lưu bài kiểm tra 15 phút. Bạn có thể sửa lại trước khi nhấn Giao bài.");
            }
        } catch (Exception ex) {
            ra.addFlashAttribute("flashError", "Không thể lưu bài kiểm tra: " + ex.getMessage());
        }
        return redirectDetail(classId, subjectId, "lessons", cat);
    }

    @GetMapping("/class-detail/exams/{examId}/assign")
    @Transactional
    public String assignExamGetById(@PathVariable("examId") String examIdRaw,
                                    @RequestParam(value = "classId", required = false) Integer classId,
                                    @RequestParam(value = "subjectId", required = false) Integer subjectId,
                                    @RequestParam(value = "examCategory", required = false) String examCategory,
                                    RedirectAttributes ra) {
        return performAssignExam(parseNullableLong(examIdRaw), classId, subjectId, examCategory, ra);
    }

    @PostMapping("/class-detail/exams/{examId}/assign")
    @Transactional
    public String assignExamPostById(@PathVariable("examId") String examIdRaw,
                                     @RequestParam(value = "classId", required = false) Integer classId,
                                     @RequestParam(value = "subjectId", required = false) Integer subjectId,
                                     @RequestParam(value = "examCategory", required = false) String examCategory,
                                     RedirectAttributes ra) {
        return performAssignExam(parseNullableLong(examIdRaw), classId, subjectId, examCategory, ra);
    }

    @GetMapping("/class-detail/exams/assign")
    @Transactional
    public String assignExamGetQuery(@RequestParam(value = "examId", required = false) String examIdRaw,
                                     @RequestParam(value = "classId", required = false) Integer classId,
                                     @RequestParam(value = "subjectId", required = false) Integer subjectId,
                                     @RequestParam(value = "examCategory", required = false) String examCategory,
                                     RedirectAttributes ra) {
        return performAssignExam(parseNullableLong(examIdRaw), classId, subjectId, examCategory, ra);
    }

    @PostMapping("/class-detail/exams/assign")
    @Transactional
    public String assignExamPostQuery(@RequestParam(value = "examId", required = false) String examIdRaw,
                                      @RequestParam(value = "classId", required = false) Integer classId,
                                      @RequestParam(value = "subjectId", required = false) Integer subjectId,
                                      @RequestParam(value = "examCategory", required = false) String examCategory,
                                      RedirectAttributes ra) {
        return performAssignExam(parseNullableLong(examIdRaw), classId, subjectId, examCategory, ra);
    }

    private Long parseNullableLong(String raw) {
        if (raw == null) return null;
        String t = raw.trim();
        if (t.isEmpty() || "null".equalsIgnoreCase(t) || "undefined".equalsIgnoreCase(t)) {
            return null;
        }
        try {
            return Long.parseLong(t);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private String performAssignExam(Long examId,
                                     Integer classId,
                                     Integer subjectId,
                                     String examCategory,
                                     RedirectAttributes ra) {
        Integer resolvedClassId = classId;
        Integer resolvedSubjectId = subjectId;
        Long targetExamId = examId;
        String cat = examCategory != null && !examCategory.isBlank()
                ? normalizeExamCategory(examCategory)
                : null;

        try {
            if (targetExamId == null && resolvedClassId != null) {
                Object found = findLatestExamId(resolvedClassId, resolvedSubjectId, cat);
                if (found != null) {
                    targetExamId = ((Number) found).longValue();
                }
            }

            if (targetExamId == null) {
                ra.addFlashAttribute("flashError", "Không xác định được mã bài kiểm tra để giao bài.");
                return redirectDetail(resolvedClassId, resolvedSubjectId, "lessons", cat);
            }

            List<?> rows = entityManager.createNativeQuery(
                            "SELECT class_id, subject_id, exam_category, approval_status, due_date "
                                    + "FROM teacher_class_exams WHERE id_exam = :eId"
                    )
                    .setParameter("eId", targetExamId)
                    .getResultList();

            if (rows == null || rows.isEmpty()) {
                ra.addFlashAttribute("flashError", "Không tìm thấy bài kiểm tra (mã #" + targetExamId + ") để giao bài.");
                return redirectDetail(resolvedClassId, resolvedSubjectId, "lessons", cat);
            }

            Object[] r = (Object[]) rows.get(0);
            if (resolvedClassId == null && r[0] != null) resolvedClassId = ((Number) r[0]).intValue();
            if (resolvedSubjectId == null && r[1] != null) resolvedSubjectId = ((Number) r[1]).intValue();
            if (r[2] != null && !String.valueOf(r[2]).isBlank()) {
                cat = normalizeExamCategory(String.valueOf(r[2]));
            } else if (cat == null) {
                cat = "QUIZ_15M";
            }

            String currentStatus = r.length > 3 && r[3] != null
                    ? String.valueOf(r[3]).trim().toUpperCase(Locale.ROOT)
                    : "";
            String existingDue = r.length > 4 && r[4] != null ? String.valueOf(r[4]).trim() : "";

            boolean isApprovalExam = "MIDTERM".equals(cat) || "FINAL".equals(cat);
            if ("ASSIGNED".equals(currentStatus)) {
                ra.addFlashAttribute("flashSuccess", "Bài kiểm tra này đã được giao cho học sinh.");
                return redirectDetail(resolvedClassId, resolvedSubjectId, "lessons", cat);
            }
            if (isApprovalExam) {
                ra.addFlashAttribute("flashError",
                        "Đề " + categoryLabel(cat).toLowerCase(Locale.ROOT)
                                + " được giao tự động cho học sinh khi Academic duyệt. Hãy nhấn Gửi yêu cầu.");
                return redirectDetail(resolvedClassId, resolvedSubjectId, "lessons", cat);
            }
            if (isApprovalExam && !isExamApprovedForAssign(currentStatus)) {
                ra.addFlashAttribute(
                        "flashError",
                        "Đề " + categoryLabel(cat).toLowerCase(Locale.ROOT)
                                + " cần được Academic duyệt trước khi giao cho học sinh (trạng thái hiện tại: "
                                + (currentStatus.isEmpty() ? "CHƯA DUYỆT" : currentStatus) + ")."
                );
                return redirectDetail(resolvedClassId, resolvedSubjectId, "lessons", cat);
            }

            RowMap academicCfg = resolveAcademicExamConfig(resolvedClassId, resolvedSubjectId, cat);
            // scheduleRaw là null khi không có lịch Academic (luôn như vậy với bài 15 phút);
            // String.valueOf(null) cho ra chữ "null" và ghi đè mất thời gian bắt đầu giáo viên đã đặt.
            Object liveRaw = academicCfg.get("scheduleRaw");
            String liveSchedule = liveRaw != null ? String.valueOf(liveRaw).trim() : "";
            if ("null".equalsIgnoreCase(liveSchedule)) liveSchedule = "";
            String finalDueToSave = !liveSchedule.isEmpty() ? liveSchedule : existingDue;

            int updated = entityManager.createNativeQuery(
                            "UPDATE teacher_class_exams "
                                    + "SET approval_status = 'ASSIGNED', "
                                    + "due_date = CASE WHEN :due <> '' THEN :due ELSE due_date END "
                                    + "WHERE id_exam = :eId"
                    )
                    .setParameter("due", finalDueToSave)
                    .setParameter("eId", targetExamId)
                    .executeUpdate();

            if (updated > 0) {
                syncAssignedExamToStudentTable(targetExamId, resolvedClassId, resolvedSubjectId, cat, finalDueToSave);
                ra.addFlashAttribute(
                        "flashSuccess",
                        "Đã giao " + categoryLabel(cat).toLowerCase(Locale.ROOT) + " cho học sinh trong lớp."
                );
            } else {
                ra.addFlashAttribute("flashError", "Không thể cập nhật trạng thái giao bài.");
            }
        } catch (Exception ex) {
            ra.addFlashAttribute("flashError", "Không thể giao bài kiểm tra: " + ex.getMessage());
        }

        return redirectDetail(resolvedClassId, resolvedSubjectId, "lessons", cat);
    }

    private boolean isExamApprovedForAssign(String status) {
        if (status == null || status.isBlank()) return false;
        String s = status.trim().toUpperCase(Locale.ROOT);
        if (s.contains("REJECT") || s.contains("DENY") || s.contains("DECLIN")
                || s.contains("PENDING") || s.contains("DRAFT") || s.contains("WAITING")) {
            return false;
        }
        return s.contains("APPROV") || "ASSIGNED".equals(s) || "ACTIVE".equals(s)
                || "PUBLISHED".equals(s) || "READY".equals(s) || "VERIFIED".equals(s);
    }

    private void syncAssignedExamToStudentTable(Long examId,
                                                Integer classId,
                                                Integer subjectId,
                                                String category,
                                                String dueDate) {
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

    private void syncAssignedExamToOneClass(Long examId,
                                            Integer classId,
                                            Integer subjectId,
                                            String category,
                                            String dueDate) {
        if (examId == null || classId == null) return;
        try {
            Object existsObj = entityManager.createNativeQuery(
                            "SELECT COUNT(*) FROM information_schema.tables "
                                    + "WHERE table_schema = DATABASE() AND table_name = 'student_class_exams'"
                    )
                    .getSingleResult();
            long tableExists = existsObj != null ? ((Number) existsObj).longValue() : 0L;
            if (tableExists <= 0) return;

            RowList students = loadStudentsByClassId(classId);
            for (RowMap stu : students) {
                Integer stuId = (Integer) stu.get("studentId");
                if (stuId == null) continue;
                try {
                    Object cntObj = entityManager.createNativeQuery(
                                    "SELECT COUNT(*) FROM student_class_exams WHERE exam_id = :eId AND student_id = :sId"
                            )
                            .setParameter("eId", examId)
                            .setParameter("sId", stuId)
                            .getSingleResult();
                    long cnt = cntObj != null ? ((Number) cntObj).longValue() : 0L;
                    if (cnt == 0) {
                        entityManager.createNativeQuery(
                                        "INSERT INTO student_class_exams (exam_id, class_id, subject_id, student_id, exam_category, status, due_date) "
                                                + "VALUES (:eId, :cId, :subId, :sId, :cat, 'ASSIGNED', :due)"
                                )
                                .setParameter("eId", examId)
                                .setParameter("cId", classId)
                                .setParameter("subId", subjectId != null ? subjectId : 0)
                                .setParameter("sId", stuId)
                                .setParameter("cat", category)
                                .setParameter("due", dueDate != null ? dueDate : "")
                                .executeUpdate();
                    } else {
                        entityManager.createNativeQuery(
                                        "UPDATE student_class_exams SET status = 'ASSIGNED', due_date = :due "
                                                + "WHERE exam_id = :eId AND student_id = :sId"
                                )
                                .setParameter("due", dueDate != null ? dueDate : "")
                                .setParameter("eId", examId)
                                .setParameter("sId", stuId)
                                .executeUpdate();
                    }
                } catch (Exception ignoredPerStudent) {
                }
            }
        } catch (Exception ignored) {
        }
    }

    private Object findLatestExamId(Integer classId, Integer subjectId, String cat) {
        if (classId == null) return null;
        int effSubj = subjectId != null ? subjectId : 0;
        try {
            if (cat != null && !cat.isBlank()) {
                List<?> list = entityManager.createNativeQuery(
                                "SELECT id_exam FROM teacher_class_exams "
                                        + "WHERE class_id IN (:cIds) AND (:sId = 0 OR subject_id = :sId) "
                                        + "AND UPPER(TRIM(exam_category)) = :cat ORDER BY id_exam DESC LIMIT 1"
                        )
                        .setParameter("cIds", siblingClassIds(classId, subjectId))
                        .setParameter("sId", effSubj)
                        .setParameter("cat", cat)
                        .getResultList();
                if (list != null && !list.isEmpty()) return list.get(0);
            }
            List<?> fallback = entityManager.createNativeQuery(
                            "SELECT id_exam FROM teacher_class_exams "
                                    + "WHERE class_id IN (:cIds) AND (:sId = 0 OR subject_id = :sId) "
                                    + "ORDER BY id_exam DESC LIMIT 1"
                    )
                    .setParameter("cIds", siblingClassIds(classId, subjectId))
                    .setParameter("sId", effSubj)
                    .getResultList();
            if (fallback != null && !fallback.isEmpty()) return fallback.get(0);
        } catch (Exception ignored) {
        }
        return null;
    }

    @PostMapping("/class-detail/exams/{examId}/request-approval")
    @Transactional
    public String requestExamApproval(@PathVariable("examId") String examIdRaw,
                                      @RequestParam(value = "classId", required = false) Integer classId,
                                      @RequestParam(value = "subjectId", required = false) Integer subjectId,
                                      RedirectAttributes ra) {
        Long examId = parseNullableLong(examIdRaw);
        Integer resolvedClassId = classId;
        Integer resolvedSubjectId = subjectId;
        try {
            if (examId == null) {
                ra.addFlashAttribute("flashError", "Không xác định được đề thi để gửi yêu cầu duyệt.");
                return redirectDetail(resolvedClassId, resolvedSubjectId, "lessons", null);
            }
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT class_id, subject_id, exam_category, approval_status FROM teacher_class_exams WHERE id_exam = :eId"
                    )
                    .setParameter("eId", examId)
                    .getResultList();
            if (rows == null || rows.isEmpty()) {
                ra.addFlashAttribute("flashError", "Không tìm thấy đề thi để gửi yêu cầu duyệt.");
                return redirectDetail(resolvedClassId, resolvedSubjectId, "lessons", null);
            }
            Object[] r = (Object[]) rows.get(0);
            if (resolvedClassId == null && r[0] != null) resolvedClassId = ((Number) r[0]).intValue();
            if (resolvedSubjectId == null && r[1] != null) resolvedSubjectId = ((Number) r[1]).intValue();
            String cat = r[2] != null ? normalizeExamCategory(String.valueOf(r[2])) : "QUIZ_15M";
            String curStatus = r[3] != null ? String.valueOf(r[3]).trim().toUpperCase(Locale.ROOT) : "";
            if ("ASSIGNED".equals(curStatus)) {
                ra.addFlashAttribute("flashError", "Đề này đã được duyệt và giao cho học sinh.");
                return redirectDetail(resolvedClassId, resolvedSubjectId, "lessons", cat);
            }
            if (curStatus.startsWith("PENDING")) {
                ra.addFlashAttribute("flashSuccess", "Đề này đã được gửi cho Academic, đang chờ duyệt.");
                return redirectDetail(resolvedClassId, resolvedSubjectId, "lessons", cat);
            }

            if (!"MIDTERM".equals(cat) && !"FINAL".equals(cat)) {
                entityManager.createNativeQuery(
                                "UPDATE teacher_class_exams SET approval_status = 'ACTIVE' WHERE id_exam = :eId"
                        )
                        .setParameter("eId", examId)
                        .executeUpdate();
                ra.addFlashAttribute("flashSuccess", "Bài kiểm tra 15 phút đã sẵn sàng để giao cho học sinh.");
                return redirectDetail(resolvedClassId, resolvedSubjectId, "lessons", cat);
            }

            entityManager.createNativeQuery(
                            "UPDATE teacher_class_exams SET approval_status = 'PENDING_ACADEMIC' WHERE id_exam = :eId"
                    )
                    .setParameter("eId", examId)
                    .executeUpdate();
            notifyAcademicApprovalRequest(resolvedClassId, resolvedSubjectId, cat);
            ra.addFlashAttribute(
                    "flashSuccess",
                    "Đã gửi yêu cầu duyệt " + categoryLabel(cat).toLowerCase(Locale.ROOT) + " cho Academic."
            );
        } catch (Exception ex) {
            ra.addFlashAttribute("flashError", "Không thể gửi yêu cầu duyệt đề thi: " + ex.getMessage());
        }
        return redirectDetail(resolvedClassId, resolvedSubjectId, "lessons", null);
    }

    @GetMapping("/class-detail/exams/{examId}/edit")
    public String editExamForm(@PathVariable("examId") String examIdRaw,
                               @RequestParam(value = "classId", required = false) Integer classId,
                               @RequestParam(value = "subjectId", required = false) Integer subjectId,
                               HttpSession session,
                               RedirectAttributes ra) {
        Long examId = parseNullableLong(examIdRaw);
        try {
            if (examId == null) {
                ra.addFlashAttribute("flashError", "Không tìm thấy bài kiểm tra cần sửa.");
                return redirectDetail(classId, subjectId, "lessons", null);
            }
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT id_exam, class_id, subject_id, exam_category, mcq_question_ids, fill_question_ids "
                                    + "FROM teacher_class_exams WHERE id_exam = :eId"
                    )
                    .setParameter("eId", examId)
                    .getResultList();
            if (rows == null || rows.isEmpty()) {
                ra.addFlashAttribute("flashError", "Không tìm thấy bài kiểm tra cần sửa.");
                return redirectDetail(classId, subjectId, "lessons", null);
            }
            Object[] r = (Object[]) rows.get(0);
            Integer resolvedClassId = classId != null ? classId : (r[1] != null ? ((Number) r[1]).intValue() : null);
            Integer resolvedSubjectId = subjectId != null ? subjectId : (r[2] != null ? ((Number) r[2]).intValue() : null);
            String cat = r[3] != null ? normalizeExamCategory(String.valueOf(r[3])) : "QUIZ_15M";
            if ("ASSIGNED".equals(loadExamStatus(examId))) {
                ra.addFlashAttribute("flashError", "Bài kiểm tra đã được giao cho học sinh nên không thể chỉnh sửa.");
                return redirectDetail(resolvedClassId, resolvedSubjectId, "lessons", cat);
            }
            String mcqCsv = r.length > 4 && r[4] != null ? String.valueOf(r[4]) : "";
            String fillCsv = r.length > 5 && r[5] != null ? String.valueOf(r[5]) : "";

            List<Integer> mergedIds = new ArrayList<>();
            Set<Integer> seen = new LinkedHashSet<>();
            for (String tok : parseCsvIds(mcqCsv)) {
                try {
                    int v = Integer.parseInt(tok);
                    if (seen.add(v)) mergedIds.add(v);
                } catch (NumberFormatException ignored) {
                }
            }
            if (!"QUIZ_15M".equals(cat)) {
                for (String tok : parseCsvIds(fillCsv)) {
                    try {
                        int v = Integer.parseInt(tok);
                        if (seen.add(v)) mergedIds.add(v);
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            setSessionSelectedQuestionIds(session, resolvedClassId, resolvedSubjectId, cat, mergedIds);

            StringBuilder sb = new StringBuilder("redirect:/teacher/class-detail?classId=").append(resolvedClassId);
            if (resolvedSubjectId != null) sb.append("&subjectId=").append(resolvedSubjectId);
            sb.append("&view=").append(viewNameForCategory(cat));
            sb.append("&examCategory=").append(cat);
            sb.append("&editExamId=").append(examId);
            return sb.toString();
        } catch (Exception ex) {
            ra.addFlashAttribute("flashError", "Không thể mở form sửa bài kiểm tra: " + ex.getMessage());
            return redirectDetail(classId, subjectId, "lessons", null);
        }
    }

    @PostMapping("/class-detail/exams/{examId}/update")
    @Transactional
    public String updateExam(@PathVariable("examId") String examIdRaw,
                             @RequestParam("classId") Integer classId,
                             @RequestParam(value = "subjectId", required = false) Integer subjectId,
                             @RequestParam(value = "title", required = false) String title,
                             @RequestParam(value = "examCategory", required = false) String examCategory,
                             @RequestParam(value = "durationMinutes", required = false) Integer durationMinutes,
                             @RequestParam(value = "dueDate", required = false) String dueDate,
                             @RequestParam(value = "notes", required = false) String notes,
                             @RequestParam(value = "displayOrder", required = false) Integer displayOrder,
                             @RequestParam(value = "mcqQuestionIds", required = false) String mcqQuestionIds,
                             @RequestParam(value = "fillQuestionIds", required = false) String fillQuestionIds,
                             @RequestParam(value = "submitForApproval", required = false, defaultValue = "false") boolean submitForApproval,
                             HttpSession session,
                             RedirectAttributes ra) {
        Long examId = parseNullableLong(examIdRaw);
        String cat = resolveCategoryFromTitleOrParam(title, examCategory);
        String targetView = viewNameForCategory(cat);

        if (examId == null) {
            ra.addFlashAttribute("flashError", "Thiếu mã bài kiểm tra cần cập nhật.");
            return redirectDetail(classId, subjectId, "lessons", cat);
        }
        if ("ASSIGNED".equals(loadExamStatus(examId))) {
            ra.addFlashAttribute("flashError", "Bài kiểm tra đã được giao cho học sinh nên không thể chỉnh sửa.");
            return redirectDetail(classId, subjectId, "lessons", cat);
        }

        if (hasExistingExamInCategory(classId, subjectId, cat, examId)) {
            ra.addFlashAttribute(
                    "flashError",
                    "Mỗi lớp/môn chỉ được phép có duy nhất 1 bài " + categoryLabel(cat).toLowerCase(Locale.ROOT) + "."
            );
            return redirectDetail(classId, subjectId, "lessons", cat);
        }

        if ("QUIZ_15M".equals(cat) && (dueDate == null || dueDate.isBlank())) {
            ra.addFlashAttribute("flashError", "Vui lòng chọn thời gian bắt đầu làm bài cho bài kiểm tra 15 phút.");
            return redirectDetail(classId, subjectId, targetView, cat);
        }

        List<String> mcqList = parseCsvIds(mcqQuestionIds);
        List<String> fillList = parseCsvIds(fillQuestionIds);
        String quotaErr = validateAndNormalizeQuestionCounts(cat, mcqList, fillList);
        if (quotaErr != null) {
            ra.addFlashAttribute("flashError", quotaErr);
            return redirectDetail(classId, subjectId, targetView, cat);
        }
        if ("QUIZ_15M".equals(cat)) {
            fillList = Collections.emptyList();
        }

        RowMap academicCfg = resolveAcademicExamConfig(classId, subjectId, cat);
        int resolvedDuration = "QUIZ_15M".equals(cat)
                ? 15
                : (Integer) academicCfg.getOrDefault("durationMinutes", defaultDuration(cat));
        if (!"QUIZ_15M".equals(cat) && durationMinutes != null && durationMinutes > 0 && academicCfg.get("scheduleRaw") == null) {
            resolvedDuration = durationMinutes;
        }

        String resolvedDue;
        if ("QUIZ_15M".equals(cat)) {
            resolvedDue = normalizeDateTimeString(dueDate);
        } else {
            String cfgSchedule = scheduleRawOf(academicCfg);
            if (cfgSchedule.isEmpty() && dueDate != null && !dueDate.isBlank()) {
                cfgSchedule = normalizeDateTimeString(dueDate);
            }
            resolvedDue = cfgSchedule;
        }

        boolean needsApproval = "MIDTERM".equals(cat) || "FINAL".equals(cat);
        String nextStatus = needsApproval ? (submitForApproval ? "PENDING_ACADEMIC" : "DRAFT") : "ACTIVE";
        String previousStatusForNotify = loadExamStatus(examId);
        String finalTitle = (title != null && !title.isBlank()) ? title.trim() : defaultExamTitle(cat, subjectId);

        try {
            int updated = entityManager.createNativeQuery(
                            "UPDATE teacher_class_exams "
                                    + "SET title = :title, exam_category = :cat, duration_minutes = :dur, "
                                    + "due_date = :due, notes = :notes, approval_status = :status, "
                                    + "display_order = COALESCE(NULLIF(:ord, 0), display_order), "
                                    + "mcq_question_ids = :mcqIds, fill_question_ids = :fillIds "
                                    + "WHERE id_exam = :eId"
                    )
                    .setParameter("title", finalTitle)
                    .setParameter("cat", cat)
                    .setParameter("dur", resolvedDuration)
                    .setParameter("due", resolvedDue)
                    .setParameter("notes", notes != null ? notes.trim() : "")
                    .setParameter("status", nextStatus)
                    .setParameter("ord", 0)
                    .setParameter("mcqIds", String.join(",", mcqList))
                    .setParameter("fillIds", String.join(",", fillList))
                    .setParameter("eId", examId)
                    .executeUpdate();

            if (session != null) {
                session.removeAttribute(examDraftSessionKey(classId, subjectId, cat));
            }

            if (updated > 0) {
                if (needsApproval && "PENDING_ACADEMIC".equals(nextStatus)) {
                    if (!"PENDING_ACADEMIC".equalsIgnoreCase(previousStatusForNotify)) {
                        notifyAcademicApprovalRequest(classId, subjectId, cat);
                    }
                    ra.addFlashAttribute("flashSuccess", "Đã cập nhật và gửi yêu cầu duyệt đề " + categoryLabel(cat).toLowerCase(Locale.ROOT) + " cho Academic.");
                } else {
                    ra.addFlashAttribute("flashSuccess", "Đã cập nhật " + categoryLabel(cat).toLowerCase(Locale.ROOT) + ".");
                }
            } else {
                ra.addFlashAttribute("flashError", "Không tìm thấy bài kiểm tra để cập nhật.");
            }
        } catch (Exception ex) {
            ra.addFlashAttribute("flashError", "Không thể cập nhật bài kiểm tra: " + ex.getMessage());
        }
        return redirectDetail(classId, subjectId, "lessons", cat);
    }

    @GetMapping("/class-detail/exams/{examId}/delete")
    public String deleteExamGetFallback(@PathVariable("examId") String examIdRaw,
                                        @RequestParam(value = "classId", required = false) Integer classId,
                                        @RequestParam(value = "subjectId", required = false) Integer subjectId,
                                        RedirectAttributes ra) {
        return performDeleteExam(parseNullableLong(examIdRaw), classId, subjectId, ra);
    }

    @PostMapping("/class-detail/exams/{examId}/delete")
    public String deleteExam(@PathVariable("examId") String examIdRaw,
                             @RequestParam(value = "classId", required = false) Integer classId,
                             @RequestParam(value = "subjectId", required = false) Integer subjectId,
                             RedirectAttributes ra) {
        return performDeleteExam(parseNullableLong(examIdRaw), classId, subjectId, ra);
    }

    private String performDeleteExam(Long examId,
                                     Integer classId,
                                     Integer subjectId,
                                     RedirectAttributes ra) {
        Integer resolvedClassId = classId;
        Integer resolvedSubjectId = subjectId;

        if (examId == null) {
            ra.addFlashAttribute("flashError", "Thiếu mã bài kiểm tra cần xóa.");
            return resolvedClassId != null
                    ? redirectDetail(resolvedClassId, resolvedSubjectId, "lessons", null)
                    : "redirect:/teacher/assessments";
        }

        try {
            if (resolvedClassId == null || resolvedSubjectId == null) {
                List<?> metaRows = entityManager.createNativeQuery(
                                "SELECT class_id, subject_id FROM teacher_class_exams WHERE id_exam = :eId"
                        )
                        .setParameter("eId", examId)
                        .getResultList();
                if (metaRows != null && !metaRows.isEmpty()) {
                    Object[] m = (Object[]) metaRows.get(0);
                    if (resolvedClassId == null && m[0] != null) resolvedClassId = ((Number) m[0]).intValue();
                    if (resolvedSubjectId == null && m.length > 1 && m[1] != null) resolvedSubjectId = ((Number) m[1]).intValue();
                }
            }

            deleteRelatedExamRowsInNewTx("student_class_exams", "exam_id", examId);
            deleteRelatedExamRowsInNewTx("teacher_exam_answers", "exam_id", examId);
            deleteRelatedExamRowsInNewTx("student_exam_answers", "exam_id", examId);
            deleteRelatedExamRowsInNewTx("teacher_exam_submissions", "exam_id", examId);
            deleteRelatedExamRowsInNewTx("teacher_exam_submissions", "id_exam", examId);
            deleteRelatedExamRowsInNewTx("student_exam_submissions", "exam_id", examId);
            deleteRelatedExamRowsInNewTx("student_exam_submissions", "id_exam", examId);
            deleteRelatedExamRowsInNewTx("exam_logs", "exam_id", examId);

            TransactionTemplate mainTx = new TransactionTemplate(transactionManager);
            mainTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            Integer deletedCount = mainTx.execute(status ->
                    entityManager.createNativeQuery("DELETE FROM teacher_class_exams WHERE id_exam = :eId")
                            .setParameter("eId", examId)
                            .executeUpdate()
            );

            if (deletedCount != null && deletedCount > 0) {
                ra.addFlashAttribute("flashSuccess", "Đã xóa bài kiểm tra khỏi danh sách.");
            } else {
                ra.addFlashAttribute("flashError", "Không tìm thấy bài kiểm tra cần xóa (mã #" + examId + ").");
            }
        } catch (Exception ex) {
            Throwable root = ex;
            while (root.getCause() != null) {
                root = root.getCause();
            }
            String msg = root.getMessage() != null ? root.getMessage() : String.valueOf(ex.getMessage());
            ra.addFlashAttribute("flashError", "Không thể xóa bài kiểm tra: " + msg);
        }

        if (resolvedClassId != null) {
            return redirectDetail(resolvedClassId, resolvedSubjectId, "lessons", null);
        }
        return "redirect:/teacher/assessments";
    }

    @GetMapping("/class-detail/exam/{examId}")
    public String examScoresView(@PathVariable("examId") String examIdRaw,
                                 @RequestParam(value = "classId", required = false) Integer classId,
                                 @RequestParam(value = "subjectId", required = false) Integer subjectId,
                                 @RequestParam(value = "editExamId", required = false) Long editExamId,
                                 Model model,
                                 Principal principal,
                                 RedirectAttributes ra) {
        Long examId = parseNullableLong(examIdRaw);
        if (examId == null) {
            return "redirect:/teacher/assessments";
        }
        TeacherInfo ctx = resolveTeacherInfo(principal);

        RowMap examInfo = new RowMap();
        Integer resolvedClassId = classId;
        Integer resolvedSubjectId = subjectId;
        int totalQuestions = 10;

        // Chỉ cho xem bảng điểm khi bài kiểm tra đã được giao
        try {
            List<?> stRows = entityManager.createNativeQuery(
                            "SELECT class_id, subject_id, exam_category, approval_status FROM teacher_class_exams WHERE id_exam = :eId"
                    )
                    .setParameter("eId", examId)
                    .getResultList();
            if (stRows != null && !stRows.isEmpty()) {
                Object[] sr = (Object[]) stRows.get(0);
                Integer cId = resolvedClassId != null ? resolvedClassId : (sr[0] != null ? ((Number) sr[0]).intValue() : null);
                Integer sId = resolvedSubjectId != null ? resolvedSubjectId : (sr[1] != null ? ((Number) sr[1]).intValue() : null);
                String st = sr[3] != null ? String.valueOf(sr[3]).trim().toUpperCase(Locale.ROOT) : "";
                if (!"ASSIGNED".equals(st)) {
                    ra.addFlashAttribute("flashError",
                            "Bài kiểm tra chưa được giao cho học sinh nên chưa thể xem bảng điểm. Vui lòng nhấn Giao bài trước.");
                    String cat = sr[2] != null ? normalizeExamCategory(String.valueOf(sr[2])) : null;
                    return cId != null ? redirectDetail(cId, sId, "lessons", cat) : "redirect:/teacher/assessments";
                }
            }
        } catch (Exception ignored) {
        }

        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT id_exam, class_id, subject_id, title, exam_category, duration_minutes, due_date, mcq_question_ids, fill_question_ids "
                                    + "FROM teacher_class_exams WHERE id_exam = :eId"
                    )
                    .setParameter("eId", examId)
                    .getResultList();
            if (rows != null && !rows.isEmpty()) {
                Object[] r = (Object[]) rows.get(0);
                if (resolvedClassId == null && r[1] != null) resolvedClassId = ((Number) r[1]).intValue();
                if (resolvedSubjectId == null && r[2] != null) resolvedSubjectId = ((Number) r[2]).intValue();
                String title = r[3] != null ? String.valueOf(r[3]) : "-";
                String cat = r[4] != null ? normalizeExamCategory(String.valueOf(r[4])) : "QUIZ_15M";
                int dur = r[5] != null ? ((Number) r[5]).intValue() : defaultDuration(cat);
                String due = r[6] != null && !String.valueOf(r[6]).isBlank() ? String.valueOf(r[6]) : "Không giới hạn";
                String mcqCsv = r.length > 7 && r[7] != null ? String.valueOf(r[7]) : "";
                String fillCsv = r.length > 8 && r[8] != null ? String.valueOf(r[8]) : "";

                int qCount = parseCsvIds(mcqCsv).size() + parseCsvIds(fillCsv).size();
                if (qCount <= 0) {
                    qCount = "FINAL".equals(cat) ? 60 : ("MIDTERM".equals(cat) ? 40 : 10);
                }
                totalQuestions = qCount;

                examInfo.put("id", ((Number) r[0]).longValue());
                examInfo.put("title", title);
                examInfo.put("examCategory", cat);
                examInfo.put("categoryLabel", categoryLabel(cat));
                examInfo.put("durationMinutes", dur);
                examInfo.put("dueDate", due);
                examInfo.put("totalQuestions", totalQuestions);
            }
        } catch (Exception ignored) {
        }

        if (examInfo.isEmpty()) {
            return "redirect:/teacher/assessments";
        }

        RowList students = loadStudentsByClassId(resolvedClassId);
        Map<Integer, Object[]> subByStudentId = loadExamSubmissionsMap(examId);

        RowList scoreRows = new RowList();
        int submittedCount = 0;
        int stt = 1;

        for (RowMap stu : students) {
            Integer stuId = (Integer) stu.get("studentId");
            Object[] sub = stuId != null ? subByStudentId.get(stuId) : null;

            Integer correctCount = null;
            Double scoreVal = null;
            String submittedAt = "-";
            boolean submitted = false;
            int violations = 0;

            if (sub != null) {
                if (sub[1] != null) correctCount = ((Number) sub[1]).intValue();
                if (sub[2] != null) scoreVal = ((Number) sub[2]).doubleValue();
                if (sub.length > 5 && sub[5] != null) violations = ((Number) sub[5]).intValue();
                if (sub[3] != null && !String.valueOf(sub[3]).isBlank()) submittedAt = String.valueOf(sub[3]);
                String st = sub.length > 4 && sub[4] != null ? String.valueOf(sub[4]).trim().toUpperCase(Locale.ROOT) : "";
                submitted = "SUBMITTED".equals(st)
                        || "COMPLETED".equals(st)
                        || correctCount != null
                        || !"-".equals(submittedAt.trim());
            }

            if (submitted) {
                submittedCount++;
            }

            // Điểm do giáo viên đã lưu được ưu tiên; nếu chưa có thì tính theo số câu đúng (thang 10)
            if (scoreVal == null && correctCount != null && totalQuestions > 0) {
                scoreVal = (correctCount * 10.0) / totalQuestions;
            }

            RowMap row = new RowMap();
            row.put("stt", stt++);
            row.put("studentId", stuId);
            row.put("username", stu.get("username"));
            row.put("studentName", stu.get("fullName"));
            row.put("status", submitted ? "Đã nộp bài" : "Chưa nộp");
            row.put("submitted", submitted);
            row.put("correctCount", correctCount);
            row.put("totalQuestions", totalQuestions);
            row.put("correctCountDisplay", submitted && correctCount != null ? (correctCount + "/" + totalQuestions) : "-");
            row.put("submittedAt", submitted ? displayDateTime(submittedAt.trim().replace(' ', 'T')) : "-");
            row.put("violationCount", violations);
            row.put("scoreDisplay", scoreVal != null ? formatScore(scoreVal) : "-");
            row.put("scoreInput", scoreVal != null ? formatScore(scoreVal) : "");
            scoreRows.add(row);
        }

        RowMap classInfo = buildClassInfo(ctx.teacherId, resolvedClassId, resolvedSubjectId);
        classInfo.put("studentCount", students.size());

        populateCommonModel(model, ctx, "assessments");
        model.addAttribute("activeClassId", resolvedClassId);
        model.addAttribute("activeSubjectId", resolvedSubjectId);
        model.addAttribute("activeView", "exam-scores");
        model.addAttribute("classInfo", classInfo);
        model.addAttribute("selectedExam", examInfo);
        model.addAttribute("editingExam", editExamId != null ? loadEditingExamMap(editExamId) : null);
        model.addAttribute("examScoreRows", scoreRows);
        // Trạng thái để khóa các nút tạo bài trên trang bảng điểm
        Map<String, String> statusByCat = loadStatusByCategory(resolvedClassId, resolvedSubjectId);
        model.addAttribute("quiz15Assigned", "ASSIGNED".equals(statusByCat.get("QUIZ_15M")));
        model.addAttribute("midtermAssigned", "ASSIGNED".equals(statusByCat.get("MIDTERM")));
        model.addAttribute("finalAssigned", "ASSIGNED".equals(statusByCat.get("FINAL")));
        model.addAttribute("hasLessons", countLessons(resolvedClassId, resolvedSubjectId) > 0);
        model.addAttribute("examSubmittedCount", submittedCount);
        model.addAttribute("examTotalStudents", students.size());

        model.addAttribute("nextLessonOrder", nextSequenceOrder(resolvedClassId, resolvedSubjectId));
        model.addAttribute("suggestedMidtermOrder", nextSequenceOrder(resolvedClassId, resolvedSubjectId));
        model.addAttribute("suggestedFinalOrder", nextSequenceOrder(resolvedClassId, resolvedSubjectId));
        model.addAttribute("initialExamCategory", String.valueOf(examInfo.get("examCategory")));
        model.addAttribute("draftMcqIdsCsv", "");
        model.addAttribute("draftFillIdsCsv", "");
        model.addAttribute("selectedMcqCount", 0);
        model.addAttribute("selectedFillCount", 0);
        model.addAttribute("reqMcqCount", 10);
        model.addAttribute("reqFillCount", 0);
        model.addAttribute("missingQuestionsWarning", false);
        model.addAttribute("overLimitQuestionsWarning", false);
        model.addAttribute("cfgQuiz15", resolveAcademicExamConfig(resolvedClassId, resolvedSubjectId, "QUIZ_15M"));
        model.addAttribute("cfgMidterm", resolveAcademicExamConfig(resolvedClassId, resolvedSubjectId, "MIDTERM"));
        model.addAttribute("cfgFinal", resolveAcademicExamConfig(resolvedClassId, resolvedSubjectId, "FINAL"));

        return "teacher/class-detail";
    }

    /**
     * Lưu điểm giáo viên nhập/sửa trong bảng kết quả bài kiểm tra.
     * Ô điểm có tên score_{studentId}; ô để trống thì giữ nguyên.
     */
    @PostMapping("/class-detail/exam/{examId}/scores")
    @Transactional
    public String saveExamScores(@PathVariable("examId") String examIdRaw,
                                 @RequestParam(value = "classId", required = false) Integer classId,
                                 @RequestParam(value = "subjectId", required = false) Integer subjectId,
                                 jakarta.servlet.http.HttpServletRequest request,
                                 Principal principal,
                                 RedirectAttributes ra) {
        Long examId = parseNullableLong(examIdRaw);
        String back = "redirect:/teacher/class-detail/exam/" + examIdRaw
                + "?classId=" + (classId != null ? classId : "")
                + (subjectId != null ? "&subjectId=" + subjectId : "");
        if (examId == null) {
            return "redirect:/teacher/assessments";
        }
        if (!"ASSIGNED".equals(loadExamStatus(examId))) {
            ra.addFlashAttribute("flashError", "Bài kiểm tra chưa được giao nên chưa thể lưu điểm.");
            return back;
        }
        Integer teacherId = resolveTeacherId(principal);

        // Tổng số câu của đề: dùng để quy đổi điểm ra số câu đúng (điểm 7/10 -> 7/10 câu đúng)
        int totalQuestions = 0;
        try {
            List<?> qRows = entityManager.createNativeQuery(
                            "SELECT mcq_question_ids, fill_question_ids, exam_category FROM teacher_class_exams WHERE id_exam = :eId")
                    .setParameter("eId", examId).getResultList();
            if (qRows != null && !qRows.isEmpty()) {
                Object[] q = (Object[]) qRows.get(0);
                totalQuestions = parseCsvIds(q[0] != null ? String.valueOf(q[0]) : "").size()
                        + parseCsvIds(q[1] != null ? String.valueOf(q[1]) : "").size();
                if (totalQuestions <= 0) {
                    String cat = q[2] != null ? normalizeExamCategory(String.valueOf(q[2])) : "QUIZ_15M";
                    totalQuestions = "FINAL".equals(cat) ? 60 : ("MIDTERM".equals(cat) ? 40 : 10);
                }
            }
        } catch (Exception ignored) {
        }

        int saved = 0;
        List<String> invalid = new ArrayList<>();
        for (Map.Entry<String, String[]> e : request.getParameterMap().entrySet()) {
            String key = e.getKey();
            if (!key.startsWith("score_")) continue;
            Integer studentId;
            try {
                studentId = Integer.valueOf(key.substring(6));
            } catch (NumberFormatException ex) {
                continue;
            }
            String raw = e.getValue() != null && e.getValue().length > 0 ? e.getValue()[0] : "";
            if (raw == null || raw.isBlank()) continue;
            double val;
            try {
                val = Double.parseDouble(raw.trim().replace(',', '.'));
            } catch (NumberFormatException ex) {
                invalid.add(raw);
                continue;
            }
            if (val < 0 || val > 10) {
                invalid.add(raw);
                continue;
            }
            val = Math.round(val * 100.0) / 100.0;
            entityManager.createNativeQuery(
                            "INSERT INTO teacher_exam_submissions (exam_id, student_id, score, status, graded_by, updated_at) "
                                    + "VALUES (:eId, :sId, :score, 'GRADED', :tId, NOW()) "
                                    + "ON DUPLICATE KEY UPDATE score = VALUES(score), graded_by = VALUES(graded_by), updated_at = NOW()"
                    )
                    .setParameter("eId", examId)
                    .setParameter("sId", studentId)
                    .setParameter("score", val)
                    .setParameter("tId", teacherId)
                    .executeUpdate();
            if (totalQuestions > 0) {
                int correctFromScore = (int) Math.round(val * totalQuestions / 10.0);
                try {
                    entityManager.createNativeQuery(
                                    "UPDATE teacher_exam_submissions SET correct_count = :cc WHERE exam_id = :eId AND student_id = :sId")
                            .setParameter("cc", correctFromScore).setParameter("eId", examId).setParameter("sId", studentId)
                            .executeUpdate();
                } catch (Exception ignored) {
                }
            }
            saved++;
        }

        if (!invalid.isEmpty()) {
            ra.addFlashAttribute("flashError", "Điểm phải là số từ 0 đến 10. Giá trị không hợp lệ: " + String.join(", ", invalid));
        }
        if (saved > 0) {
            ra.addFlashAttribute("flashSuccess", "Đã lưu điểm cho " + saved + " học sinh. Bảng điểm ở Danh sách học sinh đã được cập nhật.");
        }
        return back;
    }

    /**
     * Trả về trạng thái các bài kiểm tra + cấu hình lịch thi Academic cho trang class-detail
     * (giao diện gọi bằng fetch để hiển thị "Đã giao bài", chặn xem bảng điểm và tự điền thời gian).
     */
    @GetMapping("/class-detail/exams/status-map")
    @ResponseBody
    public Map<String, Object> examStatusMap(@RequestParam("classId") Integer classId,
                                             @RequestParam(value = "subjectId", required = false) Integer subjectId) {
        Map<String, Object> result = new LinkedHashMap<>();
        Map<String, Object> exams = new LinkedHashMap<>();
        int effSubj = subjectId != null ? subjectId : 0;
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT id_exam, exam_category, approval_status, duration_minutes, due_date "
                                    + "FROM teacher_class_exams WHERE class_id IN (:cIds) AND (:sId = 0 OR subject_id = :sId)"
                    )
                    .setParameter("cIds", siblingClassIds(classId, subjectId))
                    .setParameter("sId", effSubj)
                    .getResultList();
            for (Object raw : rows) {
                Object[] r = (Object[]) raw;
                long id = ((Number) r[0]).longValue();
                String cat = r[1] != null ? normalizeExamCategory(String.valueOf(r[1])) : "QUIZ_15M";
                String st = r[2] != null ? String.valueOf(r[2]).trim().toUpperCase(Locale.ROOT) : "";
                int dur = r[3] != null ? ((Number) r[3]).intValue() : defaultDuration(cat);
                String startLocal = r[4] != null ? String.valueOf(r[4]).trim().replace(' ', 'T') : "";
                if (startLocal.length() > 16) startLocal = startLocal.substring(0, 16);
                if ("null".equalsIgnoreCase(startLocal)) startLocal = "";
                String endLocal = plusMinutesLocal(startLocal, dur);

                RowMap m = new RowMap();
                m.put("id", id);
                m.put("category", cat);
                m.put("status", st);
                m.put("assigned", "ASSIGNED".equals(st));
                m.put("approved", isExamApprovedForAssign(st));
                m.put("pending", st.contains("PENDING"));
                m.put("durationMinutes", dur);
                m.put("startDisplay", displayDateTime(startLocal));
                m.put("endDisplay", displayDateTime(endLocal));
                exams.put(String.valueOf(id), m);
            }
        } catch (Exception ignored) {
        }
        result.put("exams", exams);

        Map<String, Object> academic = new LinkedHashMap<>();
        academic.put("QUIZ_15M", resolveAcademicExamConfig(classId, subjectId, "QUIZ_15M"));
        academic.put("MIDTERM", resolveAcademicExamConfig(classId, subjectId, "MIDTERM"));
        academic.put("FINAL", resolveAcademicExamConfig(classId, subjectId, "FINAL"));
        result.put("academic", academic);
        return result;
    }

    // ==================== HELPERS ====================

    private String defaultExamTitle(String cat, Integer subjectId) {
        String subj = findSubjectNameById(subjectId);
        return categoryLabel(cat) + ("-".equals(subj) ? "" : " - " + subj);
    }

    private String loadExamStatus(Long examId) {
        if (examId == null) return "";
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT approval_status FROM teacher_class_exams WHERE id_exam = :eId"
                    )
                    .setParameter("eId", examId)
                    .getResultList();
            if (rows != null && !rows.isEmpty() && rows.get(0) != null) {
                return String.valueOf(rows.get(0)).trim().toUpperCase(Locale.ROOT);
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    private String plusMinutesLocal(String localInput, int minutes) {
        if (localInput == null || localInput.length() < 16) return "";
        try {
            LocalDateTime start = LocalDateTime.parse(localInput.substring(0, 16), DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"));
            return start.plusMinutes(Math.max(minutes, 0)).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"));
        } catch (Exception ex) {
            return "";
        }
    }

    private String displayDateTime(String localInput) {
        if (localInput == null || localInput.length() < 16) return "";
        try {
            LocalDateTime dt = LocalDateTime.parse(localInput.substring(0, 16), DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"));
            return dt.format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"));
        } catch (Exception ex) {
            return localInput.replace('T', ' ');
        }
    }

    private RowMap loadEditingExamMap(Long editExamId) {
        if (editExamId == null) return null;
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT id_exam, title, exam_category, duration_minutes, due_date, notes, display_order, mcq_question_ids, fill_question_ids "
                                    + "FROM teacher_class_exams WHERE id_exam = :eId"
                    )
                    .setParameter("eId", editExamId)
                    .getResultList();
            if (rows != null && !rows.isEmpty()) {
                Object[] r = (Object[]) rows.get(0);
                String cat = r[2] != null ? normalizeExamCategory(String.valueOf(r[2])) : "QUIZ_15M";
                RowMap m = new RowMap();
                m.put("id", ((Number) r[0]).longValue());
                m.put("title", r[1] != null ? String.valueOf(r[1]) : categoryLabel(cat));
                m.put("examCategory", cat);
                m.put("categoryLabel", categoryLabel(cat));
                m.put("durationMinutes", r[3] != null ? ((Number) r[3]).intValue() : defaultDuration(cat));
                String dueRaw = r[4] != null ? String.valueOf(r[4]).trim().replace(' ', 'T') : "";
                m.put("dueDateInput", dueRaw.length() >= 16 ? dueRaw.substring(0, 16) : dueRaw);
                m.put("notes", r[5] != null ? String.valueOf(r[5]) : "");
                m.put("displayOrder", r[6] != null ? ((Number) r[6]).intValue() : 1);
                String mcqCsv = r.length > 7 && r[7] != null ? String.valueOf(r[7]) : "";
                String fillCsv = r.length > 8 && r[8] != null ? String.valueOf(r[8]) : "";
                m.put("mcqQuestionIds", mcqCsv);
                m.put("fillQuestionIds", fillCsv);
                m.put("mcqCount", parseCsvIds(mcqCsv).size());
                m.put("fillCount", parseCsvIds(fillCsv).size());
                return m;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private Map<Integer, Object[]> loadExamSubmissionsMap(Long examId) {
        Map<Integer, Object[]> map = new HashMap<>();
        if (examId == null) return map;

        String[] candidateQueries = new String[]{
                "SELECT student_id, correct_count, score, submitted_at, status, violation_count FROM teacher_exam_submissions WHERE exam_id = :eId",
                "SELECT student_id, correct_count, score, submitted_at, status FROM teacher_exam_submissions WHERE exam_id = :eId",
                "SELECT student_id, correct_count, score, submitted_at, status FROM student_exam_submissions WHERE exam_id = :eId",
                "SELECT student_id, correct_answers, score, submitted_at, status FROM teacher_exam_submissions WHERE exam_id = :eId"
        };

        for (String sql : candidateQueries) {
            try {
                List<?> subRows = entityManager.createNativeQuery(sql)
                        .setParameter("eId", examId)
                        .getResultList();
                if (subRows != null && !subRows.isEmpty()) {
                    for (Object raw : subRows) {
                        Object[] s = (Object[]) raw;
                        if (s[0] != null) {
                            map.put(((Number) s[0]).intValue(), s);
                        }
                    }
                    return map;
                }
            } catch (Exception ignored) {
            }
        }
        return map;
    }

    private void deleteRelatedExamRowsInNewTx(String tableName, String columnName, Long examId) {
        if (examId == null) return;
        try {
            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            tx.executeWithoutResult(status ->
                    entityManager.createNativeQuery("DELETE FROM " + tableName + " WHERE " + columnName + " = :eId")
                            .setParameter("eId", examId)
                            .executeUpdate()
            );
        } catch (Exception ignored) {
        }
    }

    private String validateExamOrder(Integer classId, Integer subjectId, String cat, Integer displayOrder) {
        if (displayOrder == null || displayOrder <= 0) return null;
        int maxQuiz15 = maxOrderByCategory(classId, subjectId, "QUIZ_15M");
        int maxMidterm = maxOrderByCategory(classId, subjectId, "MIDTERM");
        if ("MIDTERM".equals(cat) && maxQuiz15 > 0 && displayOrder <= maxQuiz15) {
            return "Thứ tự bài kiểm tra Giữa kỳ (" + displayOrder + ") phải lớn hơn thứ tự bài kiểm tra 15 phút (hiện tại tối đa " + maxQuiz15 + ").";
        }
        if ("FINAL".equals(cat)) {
            if (maxMidterm > 0 && displayOrder <= maxMidterm) {
                return "Thứ tự bài kiểm tra Cuối kỳ (" + displayOrder + ") phải lớn hơn thứ tự bài kiểm tra Giữa kỳ (hiện tại tối đa " + maxMidterm + ").";
            }
            if (maxQuiz15 > 0 && displayOrder <= maxQuiz15) {
                return "Thứ tự bài kiểm tra Cuối kỳ (" + displayOrder + ") phải lớn hơn thứ tự bài kiểm tra 15 phút (hiện tại tối đa " + maxQuiz15 + ").";
            }
        }
        return null;
    }

    private String validateAndNormalizeQuestionCounts(String cat, List<String> mcqList, List<String> fillList) {
        if ("QUIZ_15M".equals(cat) && mcqList.size() != 10) {
            return "Bài kiểm tra 15 phút yêu cầu đủ 10 câu trắc nghiệm (hiện có " + mcqList.size() + "/10 câu).";
        }
        if ("MIDTERM".equals(cat) && (mcqList.size() != 20 || fillList.size() != 20)) {
            return "Bài kiểm tra Giữa kỳ yêu cầu 20 câu trắc nghiệm và 20 câu điền đáp án (hiện có "
                    + mcqList.size() + " trắc nghiệm, " + fillList.size() + " điền đáp án).";
        }
        if ("FINAL".equals(cat) && (mcqList.size() != 20 || fillList.size() != 40)) {
            return "Bài kiểm tra Cuối kỳ yêu cầu 20 câu trắc nghiệm và 40 câu điền đáp án (hiện có "
                    + mcqList.size() + " trắc nghiệm, " + fillList.size() + " điền đáp án).";
        }
        return null;
    }

    private Integer resolveCourseIdByClassId(Integer classId) {
        if (classId == null) return null;
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT course_id FROM classes WHERE id_class = :cId AND course_id IS NOT NULL LIMIT 1"
                    )
                    .setParameter("cId", classId)
                    .getResultList();
            if (rows != null && !rows.isEmpty() && rows.get(0) != null) return ((Number) rows.get(0)).intValue();
        } catch (Exception ignored) {
        }
        return null;
    }

    private RowMap resolveAcademicExamConfig(Integer classId, Integer subjectId, String category) {
        String cat = normalizeExamCategory(category);
        int duration = "QUIZ_15M".equals(cat) ? 15 : ("MIDTERM".equals(cat) ? 60 : 90);
        String scheduleInput = "";
        String scheduleRaw = "";
        String endInput = "";
        Integer courseId = resolveCourseIdByClassId(classId);

        if (!"QUIZ_15M".equals(cat)) {
            Set<String> categoryTokens = new LinkedHashSet<>();
            categoryTokens.add(cat);
            if ("MIDTERM".equals(cat)) {
                categoryTokens.addAll(Arrays.asList("GIUA_KY", "GIỮA KỲ", "MIDTERM_EXAM", "MID"));
            } else if ("FINAL".equals(cat)) {
                categoryTokens.addAll(Arrays.asList("CUOI_KY", "CUỐI KỲ", "FINAL_EXAM", "END_TERM"));
            }

            List<String> candidateQueries = new ArrayList<>();

            // Truy vấn chuẩn xác theo cấu trúc bảng exam_schedules (course_id, subject_id, exam_type, duration_minutes, exam_date, start_time, end_time)
            if (subjectId != null && subjectId > 0 && courseId != null) {
                candidateQueries.add(
                        "SELECT exam_date, start_time, duration_minutes, end_time FROM exam_schedules "
                                + "WHERE course_id = :coId AND subject_id = :sId AND UPPER(TRIM(exam_type)) IN (:exTypes) "
                                + "ORDER BY id DESC LIMIT 1"
                );
            }
            if (subjectId != null && subjectId > 0) {
                candidateQueries.add(
                        "SELECT exam_date, start_time, duration_minutes, end_time FROM exam_schedules "
                                + "WHERE subject_id = :sId AND UPPER(TRIM(exam_type)) IN (:exTypes) "
                                + "ORDER BY id DESC LIMIT 1"
                );
            }
            if ((subjectId == null || subjectId <= 0) && courseId != null) {
                candidateQueries.add(
                        "SELECT exam_date, start_time, duration_minutes, end_time FROM exam_schedules "
                                + "WHERE course_id = :coId AND UPPER(TRIM(exam_type)) IN (:exTypes) "
                                + "ORDER BY id DESC LIMIT 1"
                );
            }


            for (String sql : candidateQueries) {
                try {
                    Query q = entityManager.createNativeQuery(sql)
                            .setParameter("exTypes", categoryTokens);
                    if (sql.contains(":sId") && subjectId != null && subjectId > 0) {
                        q.setParameter("sId", subjectId);
                    }
                    if (sql.contains(":coId") && courseId != null) {
                        q.setParameter("coId", courseId);
                    }

                    List<?> rows = q.getResultList();
                    if (rows != null && !rows.isEmpty()) {
                        Object[] r = (Object[]) rows.get(0);
                        if (r.length > 2 && r[2] != null && ((Number) r[2]).intValue() > 0) {
                            duration = ((Number) r[2]).intValue();
                        }
                        String dtLocal = formatExamScheduleDateTime(r[0], r.length > 1 ? r[1] : null);
                        if (!dtLocal.isEmpty()) {
                            scheduleInput = dtLocal;
                            scheduleRaw = dtLocal.replace('T', ' ') + ":00";
                            String endT = r.length > 3 ? formatTimeOnly(r[3]) : "";
                            if (!endT.isEmpty()) {
                                endInput = dtLocal.substring(0, 10) + "T" + endT;
                            }
                            break;
                        }
                    }
                } catch (Exception ignored) {
                }
            }
        }

        RowMap cfg = new RowMap();
        cfg.put("category", cat);
        cfg.put("durationMinutes", duration);
        cfg.put("scheduleInput", scheduleInput);
        cfg.put("startTimeInput", scheduleInput);
        cfg.put("startDateTime", scheduleInput);
        cfg.put("schedule", scheduleInput);
        cfg.put("startTime", scheduleInput);
        cfg.put("scheduleRaw", scheduleRaw.isEmpty() ? null : scheduleRaw);
        if (endInput.isEmpty() && !scheduleInput.isEmpty()) {
            endInput = plusMinutesLocal(scheduleInput, duration);
        }
        cfg.put("endTimeInput", endInput);
        cfg.put("configured", !scheduleInput.isEmpty());
        cfg.put("startDisplay", displayDateTime(scheduleInput));
        cfg.put("endDisplay", displayDateTime(endInput));
        return cfg;
    }

    /** Lịch Academic dạng chuỗi; trả về "" khi không có lịch (không để lọt chữ "null"). */
    private static String scheduleRawOf(Map<String, Object> cfg) {
        Object v = cfg != null ? cfg.get("scheduleRaw") : null;
        String s = v != null ? String.valueOf(v).trim() : "";
        return "null".equalsIgnoreCase(s) ? "" : s;
    }

    private String normalizeExamCategory(String raw) {
        if (raw == null || raw.isBlank()) return "QUIZ_15M";
        String c = raw.trim().toUpperCase(Locale.ROOT);
        if (c.contains("MIDTERM") || c.contains("GIUA_KY") || c.contains("GIỮA KỲ") || c.contains("GIUA KY")) {
            return "MIDTERM";
        }
        if (c.contains("FINAL") || c.contains("CUOI_KY") || c.contains("CUỐI KỲ") || c.contains("CUOI KY")) {
            return "FINAL";
        }
        return "QUIZ_15M";
    }

    private String normalizeDateTimeString(String raw) {
        if (raw == null) return "";
        String s = raw.trim().replace('T', ' ');
        if (s.length() == 16) {
            return s + ":00";
        }
        return s;
    }

    private String formatExamScheduleDateTime(Object examDateObj, Object startTimeObj) {
        if (examDateObj instanceof LocalDateTime ldt) {
            return ldt.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"));
        }
        if (examDateObj instanceof Timestamp ts) {
            return ts.toLocalDateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"));
        }
        String rawDateStr = examDateObj != null ? String.valueOf(examDateObj).trim() : "";
        if (!rawDateStr.isEmpty() && rawDateStr.contains("T") && rawDateStr.length() >= 16) {
            return rawDateStr.substring(0, 16);
        }
        if (!rawDateStr.isEmpty() && rawDateStr.contains(" ") && rawDateStr.length() >= 16) {
            return rawDateStr.substring(0, 16).replace(' ', 'T');
        }

        String dateStr = formatDateOnly(examDateObj);
        if (dateStr.isEmpty()) return "";
        String timeStr = formatTimeOnly(startTimeObj);
        if (timeStr.isEmpty()) timeStr = "08:00";
        return dateStr + "T" + timeStr;
    }

    private String formatDateOnly(Object dateObj) {
        if (dateObj == null) return "";
        if (dateObj instanceof LocalDate ld) return ld.format(DateTimeFormatter.ISO_LOCAL_DATE);
        if (dateObj instanceof LocalDateTime ldt) return ldt.toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE);
        if (dateObj instanceof Date d) return d.toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE);
        if (dateObj instanceof Timestamp ts) return ts.toLocalDateTime().toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE);
        String s = String.valueOf(dateObj).trim();
        if (s.isEmpty() || "-".equals(s) || "null".equalsIgnoreCase(s)) return "";
        return s.length() >= 10 ? s.substring(0, 10) : s;
    }

    private String formatTimeOnly(Object timeObj) {
        if (timeObj == null) return "";
        if (timeObj instanceof LocalTime lt) return lt.format(DateTimeFormatter.ofPattern("HH:mm"));
        if (timeObj instanceof LocalDateTime ldt) return ldt.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"));
        if (timeObj instanceof Time t) return t.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"));
        if (timeObj instanceof Timestamp ts) return ts.toLocalDateTime().toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"));
        String s = String.valueOf(timeObj).trim();
        if (s.isEmpty() || "-".equals(s) || "null".equalsIgnoreCase(s)) return "";
        if (s.contains("T") && s.length() >= 16) return s.substring(11, 16);
        if (s.contains(" ") && s.length() >= 16) return s.substring(11, 16);
        if (s.length() == 4 && s.charAt(1) == ':') return "0" + s;
        return s.length() >= 5 ? s.substring(0, 5) : s;
    }

    private List<String> parseCsvIds(String csv) {
        if (csv == null || csv.isBlank()) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String tok : csv.split(",")) {
            String t = tok != null ? tok.trim() : "";
            if (!t.isEmpty() && seen.add(t)) out.add(t);
        }
        return out;
    }

    private String resolveCategoryFromTitleOrParam(String title, String examCategory) {
        if (examCategory != null && !examCategory.isBlank()) {
            return normalizeExamCategory(examCategory);
        }
        String t = title != null ? title.trim().toLowerCase(Locale.ROOT) : "";
        if (t.contains("cuối kỳ") || t.contains("cuoi ky") || t.contains("final")) return "FINAL";
        if (t.contains("giữa kỳ") || t.contains("giua ky") || t.contains("midterm")) return "MIDTERM";
        return "QUIZ_15M";
    }

    private int maxOrderByCategory(Integer classId, Integer subjectId, String category) {
        if (classId == null || category == null || category.isBlank()) return 0;
        int effSubj = subjectId != null ? subjectId : 0;
        try {
            Object res = entityManager.createNativeQuery(
                            "SELECT COALESCE(MAX(display_order), 0) FROM teacher_class_exams "
                                    + "WHERE class_id IN (:cIds) AND (:sId = 0 OR subject_id = :sId) AND UPPER(TRIM(exam_category)) = :cat"
                    )
                    .setParameter("cIds", siblingClassIds(classId, subjectId))
                    .setParameter("sId", effSubj)
                    .setParameter("cat", category.trim().toUpperCase(Locale.ROOT))
                    .getSingleResult();
            return res != null ? ((Number) res).intValue() : 0;
        } catch (Exception ignored) {
            return 0;
        }
    }

    private Map<String, String> loadStatusByCategory(Integer classId, Integer subjectId) {
        Map<String, String> out = new HashMap<>();
        if (classId == null) return out;
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT exam_category, approval_status FROM teacher_class_exams "
                                    + "WHERE class_id IN (:cIds) AND (:sId = 0 OR subject_id = :sId)")
                    .setParameter("cIds", siblingClassIds(classId, subjectId))
                    .setParameter("sId", subjectId != null ? subjectId : 0)
                    .getResultList();
            for (Object raw : rows) {
                Object[] r = (Object[]) raw;
                String cat = r[0] != null ? normalizeExamCategory(String.valueOf(r[0])) : "QUIZ_15M";
                String st = r[1] != null ? String.valueOf(r[1]).trim().toUpperCase(Locale.ROOT) : "";
                if (!"ASSIGNED".equals(out.get(cat))) out.put(cat, st);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private int countLessons(Integer classId, Integer subjectId) {
        try {
            Object v = entityManager.createNativeQuery(
                            "SELECT COUNT(*) FROM teacher_lessons WHERE class_id IN (:cIds) AND (:sId = 0 OR subject_id = :sId)")
                    .setParameter("cIds", siblingClassIds(classId, subjectId))
                    .setParameter("sId", subjectId != null ? subjectId : 0)
                    .getSingleResult();
            return v != null ? ((Number) v).intValue() : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private int nextSequenceOrder(Integer classId, Integer subjectId) {
        int effSubj = subjectId != null ? subjectId : 0;
        int maxLesson = 0;
        int maxExam = 0;
        try {
            Object r1 = entityManager.createNativeQuery(
                    "SELECT COALESCE(MAX(lesson_order), 0) FROM teacher_lessons WHERE class_id IN (:cIds) AND (:sId = 0 OR subject_id = :sId)"
            ).setParameter("cIds", siblingClassIds(classId, subjectId)).setParameter("sId", effSubj).getSingleResult();
            if (r1 != null) maxLesson = ((Number) r1).intValue();
        } catch (Exception ignored) {
        }
        try {
            Object r2 = entityManager.createNativeQuery(
                    "SELECT COALESCE(MAX(display_order), 0) FROM teacher_class_exams WHERE class_id IN (:cIds) AND (:sId = 0 OR subject_id = :sId)"
            ).setParameter("cIds", siblingClassIds(classId, subjectId)).setParameter("sId", effSubj).getSingleResult();
            if (r2 != null) maxExam = ((Number) r2).intValue();
        } catch (Exception ignored) {
        }
        return Math.max(maxLesson, maxExam) + 1;
    }

    private boolean hasExistingExamInCategory(Integer classId, Integer subjectId, String category, Long excludeExamId) {
        if (classId == null || category == null || category.isBlank()) return false;
        int effSubj = subjectId != null ? subjectId : 0;
        try {
            String sql = "SELECT COUNT(*) FROM teacher_class_exams "
                    + "WHERE class_id IN (:cIds) AND (:sId = 0 OR subject_id = :sId) AND UPPER(TRIM(exam_category)) = :cat "
                    + (excludeExamId != null ? "AND id_exam <> :exId " : "");
            Query q = entityManager.createNativeQuery(sql)
                    .setParameter("cIds", siblingClassIds(classId, subjectId))
                    .setParameter("sId", effSubj)
                    .setParameter("cat", category.trim().toUpperCase(Locale.ROOT));
            if (excludeExamId != null) q.setParameter("exId", excludeExamId);
            Object res = q.getSingleResult();
            return res != null && ((Number) res).longValue() > 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    private String examDraftSessionKey(Integer classId, Integer subjectId, String category) {
        String c = (category != null && !category.isBlank()) ? category.trim().toUpperCase(Locale.ROOT) : "QUIZ_15M";
        return "EXAM_SELECTED_IDS_" + (classId != null ? classId : 0) + "_" + (subjectId != null ? subjectId : 0) + "_" + c;
    }

    private void setSessionSelectedQuestionIds(HttpSession session, Integer classId, Integer subjectId, String category, List<Integer> ids) {
        if (session == null) return;
        List<Integer> clean = new ArrayList<>();
        Set<Integer> seen = new LinkedHashSet<>();
        if (ids != null) {
            for (Integer id : ids) {
                if (id != null && seen.add(id)) clean.add(id);
            }
        }
        session.setAttribute(examDraftSessionKey(classId, subjectId, category), clean);
    }

    private String viewNameForCategory(String cat) {
        String c = cat != null ? cat.trim().toUpperCase(Locale.ROOT) : "QUIZ_15M";
        if ("MIDTERM".equals(c)) return "create-midterm";
        if ("FINAL".equals(c)) return "create-final";
        return "create-quiz15";
    }

    private int defaultDuration(String cat) {
        if ("MIDTERM".equals(cat)) return 60;
        if ("FINAL".equals(cat)) return 90;
        return 15;
    }

    private String categoryLabel(String cat) {
        if ("MIDTERM".equals(cat)) return "Kiểm tra giữa kỳ";
        if ("FINAL".equals(cat)) return "Kiểm tra cuối kỳ";
        return "Kiểm tra 15 phút";
    }

    private String redirectDetail(Integer classId, Integer subjectId, String view, String examCategory) {
        StringBuilder sb = new StringBuilder("redirect:/teacher/class-detail?classId=").append(classId);
        if (subjectId != null) sb.append("&subjectId=").append(subjectId);
        if (view != null && !view.isBlank()) sb.append("&view=").append(view);
        if (examCategory != null && !examCategory.isBlank()) sb.append("&examCategory=").append(examCategory);
        return sb.toString();
    }

    private String formatScore(Double val) {
        if (val == null) return "-";
        double r = Math.round(val * 100.0) / 100.0;
        return (r == Math.floor(r)) ? String.valueOf((int) r) : String.format(Locale.US, "%.2f", r);
    }

    private String findSubjectNameById(Integer subjectId) {
        if (subjectId == null) return "-";
        try {
            List<?> rows = entityManager.createNativeQuery("SELECT subject_name FROM subjects WHERE id_subject = :subjectId")
                    .setParameter("subjectId", subjectId).getResultList();
            if (rows != null && !rows.isEmpty() && rows.get(0) != null) return String.valueOf(rows.get(0));
        } catch (Exception ignored) {
        }
        return "-";
    }

    private String findClassNameById(Integer classId) {
        if (classId == null) return "-";
        try {
            List<?> rows = entityManager.createNativeQuery("SELECT class_name FROM classes WHERE id_class = :classId")
                    .setParameter("classId", classId).getResultList();
            if (rows != null && !rows.isEmpty() && rows.get(0) != null) return String.valueOf(rows.get(0));
        } catch (Exception ignored) {
        }
        return "-";
    }

    private RowMap buildClassInfo(Integer teacherId, Integer classId, Integer subjectId) {
        RowMap classInfo = new RowMap();
        classInfo.put("className", findClassNameById(classId));
        classInfo.put("subjectName", findSubjectNameById(subjectId));
        classInfo.put("courseName", "-");
        classInfo.put("period", "-");
        classInfo.put("studentCount", 0);
        if (teacherId != null && classId != null) {
            try {
                for (Object raw : assignmentRepository.findAssignedSubjectsByTeacherId(teacherId)) {
                    Object[] r = (Object[]) raw;
                    Integer cId = r[0] != null ? ((Number) r[0]).intValue() : null;
                    Integer sId = r[2] != null ? ((Number) r[2]).intValue() : null;
                    if (classId.equals(cId) && (subjectId == null || subjectId.equals(sId))) {
                        if (r[1] != null) classInfo.put("className", String.valueOf(r[1]));
                        if (r[3] != null) classInfo.put("subjectName", String.valueOf(r[3]));
                        if (r[4] != null) classInfo.put("courseName", String.valueOf(r[4]));
                        classInfo.put("period", (r[5] != null ? r[5] : "-") + " - " + (r[6] != null ? r[6] : "-"));
                        break;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return classInfo;
    }

    private RowList loadStudentsByClassId(Integer classId) {
        RowList students = new RowList();
        if (classId == null) return students;
        try {
            List<?> stuList = assignmentRepository.findStudentsByClassId(classId);
            if (stuList != null) {
                java.util.Set<Integer> seenIds = new java.util.HashSet<>();
                for (Object raw : stuList) {
                    Object[] r = (Object[]) raw;
                    Integer sid = r[0] != null ? ((Number) r[0]).intValue() : null;
                    if (sid != null && !seenIds.add(sid)) continue;
                    RowMap stu = new RowMap();
                    stu.put("studentId", sid);
                    stu.put("username", r[1] != null ? String.valueOf(r[1]) : "-");
                    stu.put("fullName", r[2] != null ? String.valueOf(r[2]) : "-");
                    stu.put("email", r[3] != null ? String.valueOf(r[3]) : "-");
                    stu.put("phone", r[4] != null ? String.valueOf(r[4]) : "-");
                    students.add(stu);
                }
            }
        } catch (Exception ignored) {
        }
        return students;
    }

    private Integer resolveTeacherId(Principal principal) {
        return resolveTeacherInfo(principal).teacherId;
    }

    private TeacherInfo resolveTeacherInfo(Principal principal) {
        String loginName = (principal != null && principal.getName() != null) ? principal.getName() : "teacher";
        Integer teacherId = null;
        String fullName = loginName;
        String email = "";
        String phone = "";
        String gender = "Nam";
        String avatar = "";
        try {
            List<?> userRows = assignmentRepository.findUserRowByLogin(loginName);
            if (userRows != null && !userRows.isEmpty()) {
                Object[] u = (Object[]) userRows.get(0);
                if (u.length > 0 && u[0] != null) teacherId = ((Number) u[0]).intValue();
                if (u.length > 2 && u[2] != null && !String.valueOf(u[2]).trim().isEmpty()) fullName = String.valueOf(u[2]);
                if (u.length > 3 && u[3] != null) email = String.valueOf(u[3]);
                if (u.length > 4 && u[4] != null) phone = String.valueOf(u[4]);
                if (u.length > 5 && u[5] != null && !String.valueOf(u[5]).trim().isEmpty()) gender = String.valueOf(u[5]);
                if (u.length > 6 && u[6] != null) avatar = String.valueOf(u[6]);
            }
        } catch (Exception ignored) {
        }
        String initial = fullName.trim().isEmpty() ? "T" : fullName.trim().substring(0, 1).toUpperCase(Locale.ROOT);
        return new TeacherInfo(loginName, fullName, initial, teacherId, email, phone, gender, avatar);
    }

    private void populateCommonModel(Model model, TeacherInfo ctx, String activeMenu) {
        model.addAttribute("currentUser", ctx.loginName);
        model.addAttribute("currentUserId", ctx.teacherId);
        model.addAttribute("currentUserFullName", ctx.fullName);
        model.addAttribute("currentUserEmail", ctx.email);
        model.addAttribute("currentUserPhone", ctx.phone);
        model.addAttribute("currentUserGender", ctx.gender);
        model.addAttribute("currentUserAvatar", ctx.avatar);
        model.addAttribute("currentUserRole", "TEACHER");
        model.addAttribute("currentUserRoleLabel", "Giáo viên");
        model.addAttribute("currentUserAvatarInitial", ctx.initial);
        model.addAttribute("activeMenu", activeMenu);
    }

    private static class RowMap extends LinkedHashMap<String, Object> {
    }

    private static class RowList extends ArrayList<RowMap> {
    }

    private static class TeacherInfo {
        final String loginName, fullName, initial, email, phone, gender, avatar;
        final Integer teacherId;

        TeacherInfo(String loginName, String fullName, String initial, Integer teacherId,
                    String email, String phone, String gender, String avatar) {
            this.loginName = loginName;
            this.fullName = fullName;
            this.initial = initial;
            this.teacherId = teacherId;
            this.email = email;
            this.phone = phone;
            this.gender = gender;
            this.avatar = avatar;
        }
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