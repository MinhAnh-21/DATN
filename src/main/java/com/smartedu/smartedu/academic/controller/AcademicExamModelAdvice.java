package com.smartedu.smartedu.academic.controller;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Cung cấp danh sách đề giữa kỳ / cuối kỳ đang chờ duyệt cho các trang Academic
 * (bảng "Danh sách kỳ thi chờ duyệt" trên dashboard).
 * Mỗi dòng: [mã đề, tên bài thi, lớp · môn · giáo viên, link xem đề]
 */
@ControllerAdvice(assignableTypes = {AcademicController.class, AcademicExamApprovalController.class})
public class AcademicExamModelAdvice {

    @PersistenceContext
    private EntityManager entityManager;

    @ModelAttribute("pendingExamRows")
    public List<Object[]> pendingExamRows() {
        List<Object[]> out = new ArrayList<>();
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT e.id_exam, e.title, e.exam_category, c.class_name, s.subject_name, u.full_name "
                                    + "FROM teacher_class_exams e "
                                    + "LEFT JOIN classes c ON c.id_class = e.class_id "
                                    + "LEFT JOIN subjects s ON s.id_subject = e.subject_id "
                                    + "LEFT JOIN users u ON u.id_user = e.teacher_id "
                                    + "WHERE UPPER(e.approval_status) LIKE 'PENDING%' "
                                    + "ORDER BY e.id_exam DESC")
                    .getResultList();
            for (Object raw : rows) {
                Object[] r = (Object[]) raw;
                long id = ((Number) r[0]).longValue();
                String cat = AcademicExamApprovalController.normalizeCategory(r[2] != null ? String.valueOf(r[2]) : "");
                String title = (r[1] != null ? String.valueOf(r[1]) : "-") + " (" + AcademicExamApprovalController.categoryLabel(cat) + ")";
                String where = (r[4] != null ? r[4] : "-") + " · GV: " + (r[5] != null ? r[5] : "-");
                out.add(new Object[]{id, title, where, "/academic/exams/review/" + id});
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** Danh sách đề giữa kỳ / cuối kỳ đã được Academic duyệt (thẻ "Kỳ thi đã duyệt" trên trang Kỳ thi). */
    @ModelAttribute("approvedExamRows")
    public List<Object[]> approvedExamRows() {
        List<Object[]> out = new ArrayList<>();
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT e.id_exam, e.title, e.exam_category, c.class_name, s.subject_name, u.full_name, e.due_date "
                                    + "FROM teacher_class_exams e "
                                    + "LEFT JOIN classes c ON c.id_class = e.class_id "
                                    + "LEFT JOIN subjects s ON s.id_subject = e.subject_id "
                                    + "LEFT JOIN users u ON u.id_user = e.teacher_id "
                                    + "WHERE UPPER(e.exam_category) IN ('MIDTERM', 'FINAL') "
                                    + "AND UPPER(e.approval_status) IN ('ASSIGNED', 'APPROVED', 'ACTIVE') "
                                    + "ORDER BY e.id_exam DESC")
                    .getResultList();
            for (Object raw : rows) {
                Object[] r = (Object[]) raw;
                long id = ((Number) r[0]).longValue();
                String cat = AcademicExamApprovalController.normalizeCategory(r[2] != null ? String.valueOf(r[2]) : "");
                String title = (r[1] != null ? String.valueOf(r[1]) : "-") + " (" + AcademicExamApprovalController.categoryLabel(cat) + ")";
                String where = (r[4] != null ? r[4] : "-") + " · GV: " + (r[5] != null ? r[5] : "-");
                java.time.LocalDateTime start = null;
                if (r[6] instanceof java.sql.Timestamp ts) start = ts.toLocalDateTime();
                else if (r[6] instanceof java.time.LocalDateTime ldt) start = ldt;
                else if (r[6] != null) {
                    String raw6 = String.valueOf(r[6]).trim().replace('T', ' ');
                    try {
                        start = java.time.LocalDateTime.parse(raw6.length() >= 16 ? raw6.substring(0, 16) : raw6,
                                java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
                    } catch (Exception ignoredParse) {
                    }
                }
                start = scheduledStart(r[0], start);
                boolean canUnapprove = AcademicExamApprovalController.canUnapprove(start);
                String lockNote = canUnapprove ? "" : "Không thể hủy: còn dưới "
                        + AcademicExamApprovalController.UNAPPROVE_LOCK_DAYS + " ngày đến giờ thi"
                        + (start != null ? " (" + start.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")) + ")" : "");
                out.add(new Object[]{id, title, where, "/academic/exams/review/" + id, canUnapprove, lockNote});
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** Giờ thi theo lịch Academic (exam_schedules) nếu có, giống trang xem bài. */
    private java.time.LocalDateTime scheduledStart(Object examIdObj, java.time.LocalDateTime fallback) {
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT es.exam_date, es.start_time FROM exam_schedules es "
                                    + "JOIN teacher_class_exams e ON e.subject_id = es.subject_id "
                                    + "AND UPPER(TRIM(es.exam_type)) = UPPER(TRIM(e.exam_category)) "
                                    + "WHERE e.id_exam = :eId "
                                    + "ORDER BY (es.course_id = (SELECT c.course_id FROM classes c WHERE c.id_class = e.class_id)) DESC, es.id DESC LIMIT 1")
                    .setParameter("eId", examIdObj)
                    .getResultList();
            if (rows.isEmpty()) return fallback;
            Object[] sr = (Object[]) rows.get(0);
            if (sr[0] == null) return fallback;
            String d = String.valueOf(sr[0]).trim();
            String t = sr[1] != null ? String.valueOf(sr[1]).trim() : "00:00";
            if (t.length() >= 5) t = t.substring(0, 5);
            return java.time.LocalDateTime.parse(d.substring(0, 10) + " " + t,
                    java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        } catch (Exception ignored) {
            return fallback;
        }
    }

    /** Số kỳ thi giữa kỳ / cuối kỳ đã được Academic duyệt (thẻ "Kỳ thi đang hoạt động"). */
    @ModelAttribute("approvedExamCount")
    public long approvedExamCount() {
        try {
            Object n = entityManager.createNativeQuery(
                            "SELECT COUNT(*) FROM teacher_class_exams "
                                    + "WHERE UPPER(exam_category) IN ('MIDTERM', 'FINAL') "
                                    + "AND UPPER(approval_status) IN ('ASSIGNED', 'APPROVED', 'ACTIVE')")
                    .getSingleResult();
            return n != null ? ((Number) n).longValue() : 0L;
        } catch (Exception ignored) {
            return 0L;
        }
    }

    /** Số môn học của từng Khoa / Bộ môn (cột "Số môn học" trên trang tổng quan). Khóa là id khoa dạng chuỗi. */
    @ModelAttribute("deptSubjectCounts")
    public Map<String, Long> deptSubjectCounts() {
        Map<String, Long> out = new HashMap<>();
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT department_id, COUNT(*) FROM subjects WHERE department_id IS NOT NULL GROUP BY department_id")
                    .getResultList();
            for (Object raw : rows) {
                Object[] r = (Object[]) raw;
                if (r[0] != null) out.put(String.valueOf(r[0]).trim(), ((Number) r[1]).longValue());
            }
        } catch (Exception ignored) {
        }
        return out;
    }
}
