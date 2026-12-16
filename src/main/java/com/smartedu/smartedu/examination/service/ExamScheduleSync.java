package com.smartedu.smartedu.examination.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Đồng bộ giờ thi giữa kỳ / cuối kỳ từ lịch Academic (exam_schedules)
 * sang bài thi của giáo viên (teacher_class_exams) và bài thi của học sinh (student_class_exams).
 *
 * Lịch được chọn cho mỗi bài thi: ưu tiên lịch cùng khóa học với lớp của bài thi,
 * nếu không có thì lấy lịch mới nhất của môn đó (giống cách các trang đang đọc lịch).
 */
@Component
public class ExamScheduleSync {

    @PersistenceContext
    private EntityManager entityManager;

    private final TransactionTemplate tx;

    public ExamScheduleSync(PlatformTransactionManager transactionManager) {
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Câu chọn id lịch thi cho bài thi có alias e. */
    public static final String PICK_SCHEDULE_ID =
            "(SELECT s2.id FROM exam_schedules s2 "
                    + "WHERE s2.subject_id = e.subject_id AND UPPER(TRIM(s2.exam_type)) = UPPER(TRIM(e.exam_category)) "
                    + "ORDER BY (s2.course_id = (SELECT c.course_id FROM classes c WHERE c.id_class = e.class_id)) DESC, s2.id DESC "
                    + "LIMIT 1)";

    /** Chạy đồng bộ ngay, trong giao dịch riêng. Lỗi không làm hỏng thao tác đang làm. */
    public void syncNow() {
        try {
            tx.executeWithoutResult(status -> entityManager.createNativeQuery(
                            "UPDATE teacher_class_exams e "
                                    + "JOIN exam_schedules s ON s.id = " + PICK_SCHEDULE_ID + " "
                                    + "SET e.due_date = TIMESTAMP(s.exam_date, s.start_time), "
                                    + "e.duration_minutes = s.duration_minutes "
                                    + "WHERE UPPER(TRIM(e.exam_category)) IN ('MIDTERM', 'FINAL') "
                                    + "AND (e.due_date IS NULL OR e.due_date <> TIMESTAMP(s.exam_date, s.start_time) "
                                    + "OR e.duration_minutes IS NULL OR e.duration_minutes <> s.duration_minutes)")
                    .executeUpdate());
        } catch (Exception ignored) {
        }
        try {
            tx.executeWithoutResult(status -> entityManager.createNativeQuery(
                            "UPDATE student_class_exams sce "
                                    + "JOIN teacher_class_exams e ON e.id_exam = sce.exam_id "
                                    + "SET sce.due_date = e.due_date "
                                    + "WHERE UPPER(TRIM(e.exam_category)) IN ('MIDTERM', 'FINAL') "
                                    + "AND e.due_date IS NOT NULL AND (sce.due_date IS NULL OR sce.due_date <> e.due_date)")
                    .executeUpdate());
        } catch (Exception ignored) {
        }
    }

    /**
     * Đồng bộ sau khi giao dịch hiện tại lưu xong (để thấy lịch vừa lưu và không bị khóa chéo).
     * Nếu không có giao dịch thì chạy ngay.
     */
    public void syncAfterCommit() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    syncNow();
                }
            });
        } else {
            syncNow();
        }
    }
}
