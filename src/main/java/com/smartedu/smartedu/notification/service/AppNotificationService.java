package com.smartedu.smartedu.notification.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Ghi và đọc thông báo trong bảng notifications cho chuông thông báo
 * của Academic (yêu cầu xét duyệt) và giáo viên (đã duyệt / hủy xét duyệt).
 */
@Service
public class AppNotificationService {

    @PersistenceContext
    private EntityManager entityManager;

    /** Gửi 1 thông báo cho 1 người dùng. Lỗi không làm hỏng thao tác chính. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void notifyUser(Integer userId, String title, String content) {
        if (userId == null) return;
        try {
            entityManager.createNativeQuery(
                            "INSERT INTO notifications (user_id, title, content, is_read, created_at) "
                                    + "VALUES (:uId, :title, :content, 0, NOW())")
                    .setParameter("uId", userId)
                    .setParameter("title", cut(title, 150))
                    .setParameter("content", content != null ? content : "")
                    .executeUpdate();
        } catch (Exception ignored) {
        }
    }

    /** Gửi thông báo cho toàn bộ tài khoản phòng đào tạo (ACADEMIC_STAFF). */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void notifyAcademicStaff(String title, String content) {
        try {
            List<?> ids = entityManager.createNativeQuery(
                            "SELECT DISTINCT ur.users_id_user FROM user_roles ur "
                                    + "JOIN roles r ON r.id_roles = ur.roles_id_roles "
                                    + "WHERE UPPER(r.role_name) IN ('ACADEMIC_STAFF', 'ROLE_ACADEMIC_STAFF', 'ACADEMIC')")
                    .getResultList();
            for (Object id : ids) {
                if (id == null) continue;
                entityManager.createNativeQuery(
                                "INSERT INTO notifications (user_id, title, content, is_read, created_at) "
                                        + "VALUES (:uId, :title, :content, 0, NOW())")
                        .setParameter("uId", ((Number) id).intValue())
                        .setParameter("title", cut(title, 150))
                        .setParameter("content", content != null ? content : "")
                        .executeUpdate();
            }
        } catch (Exception ignored) {
        }
    }

    /** Tìm id người dùng theo tên đăng nhập. */
    public Integer findUserId(String username) {
        if (username == null || username.isBlank()) return null;
        try {
            List<?> rows = entityManager.createNativeQuery("SELECT id_user FROM users WHERE username = :u OR email = :u LIMIT 1")
                    .setParameter("u", username)
                    .getResultList();
            return rows.isEmpty() || rows.get(0) == null ? null : ((Number) rows.get(0)).intValue();
        } catch (Exception ignored) {
            return null;
        }
    }

    /**
     * 10 thông báo mới nhất của người dùng. Mỗi phần tử: id, title, content, message (tiêu đề - nội dung),
     * time (dd/MM HH:mm), unread, type.
     */
    public List<Map<String, Object>> latestFor(Integer userId) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (userId == null) return out;
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT id_notification, title, content, is_read, created_at FROM notifications "
                                    + "WHERE user_id = :uId ORDER BY id_notification DESC LIMIT 10")
                    .setParameter("uId", userId)
                    .getResultList();
            DateTimeFormatter fmt = DateTimeFormatter.ofPattern("dd/MM HH:mm");
            for (Object raw : rows) {
                Object[] r = (Object[]) raw;
                Map<String, Object> m = new LinkedHashMap<>();
                String title = r[1] != null ? r[1].toString() : "Thông báo";
                String content = r[2] != null ? r[2].toString().replaceAll("\\s*\\[Mã đề #\\d+\\]", "").replaceAll("\\s*\\[Link:[^\\]]*\\]", "") : "";
                boolean unread = r[3] == null || ((Number) r[3]).intValue() == 0;
                String time = "";
                if (r[4] instanceof Timestamp ts) time = ts.toLocalDateTime().format(fmt);
                else if (r[4] instanceof LocalDateTime ldt) time = ldt.format(fmt);
                m.put("id", ((Number) r[0]).longValue());
                m.put("title", title);
                m.put("content", content);
                m.put("summary", content);
                m.put("message", content.isBlank() ? title : title + ": " + content);
                m.put("time", time);
                m.put("unread", unread);
                m.put("type", "NOTIFICATION");
                out.add(m);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** Đánh dấu đã đọc toàn bộ thông báo của người dùng (gọi sau khi đã hiển thị). */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markAllRead(Integer userId) {
        if (userId == null) return;
        try {
            entityManager.createNativeQuery("UPDATE notifications SET is_read = 1 WHERE user_id = :uId AND (is_read IS NULL OR is_read = 0)")
                    .setParameter("uId", userId)
                    .executeUpdate();
        } catch (Exception ignored) {
        }
    }

    /** Đánh dấu đã đọc 1 thông báo của người dùng, trả về [title, content] hoặc null nếu không thuộc người dùng. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public String[] openForUser(Long notificationId, Integer userId) {
        if (notificationId == null || userId == null) return null;
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT title, content FROM notifications WHERE id_notification = :nId AND user_id = :uId")
                    .setParameter("nId", notificationId)
                    .setParameter("uId", userId)
                    .getResultList();
            if (rows.isEmpty()) return null;
            Object[] r = (Object[]) rows.get(0);
            entityManager.createNativeQuery("UPDATE notifications SET is_read = 1 WHERE id_notification = :nId AND user_id = :uId")
                    .setParameter("nId", notificationId)
                    .setParameter("uId", userId)
                    .executeUpdate();
            return new String[]{r[0] != null ? r[0].toString() : "", r[1] != null ? r[1].toString() : ""};
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Lấy mã đề ghi trong nội dung thông báo dạng "[Mã đề #16]". */
    public static Long examIdOf(String text) {
        if (text == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("Mã đề #(\\d+)").matcher(text);
        return m.find() ? Long.valueOf(m.group(1)) : null;
    }

    /** Thông tin đề để điều hướng: [class_id, subject_id, exam_category, approval_status]. */
    public Object[] examRoute(Long examId) {
        if (examId == null) return null;
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT class_id, subject_id, exam_category, approval_status FROM teacher_class_exams WHERE id_exam = :eId")
                    .setParameter("eId", examId)
                    .getResultList();
            return rows.isEmpty() ? null : (Object[]) rows.get(0);
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Tìm đề gần nhất khớp tiêu đề (dùng cho thông báo cũ chưa ghi mã đề). */
    public Long findExamIdByTitle(String examTitle) {
        if (examTitle == null || examTitle.isBlank()) return null;
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT id_exam FROM teacher_class_exams WHERE title = :t ORDER BY id_exam DESC LIMIT 1")
                    .setParameter("t", examTitle.trim())
                    .getResultList();
            return rows.isEmpty() || rows.get(0) == null ? null : ((Number) rows.get(0)).longValue();
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Ghi đường dẫn mở khi nhấn thông báo, dạng "[Link:/student/lesson?lessonId=9]" (không hiển thị). */
    public static String withLink(String content, String link) {
        return (content != null ? content : "") + (link != null && !link.isBlank() ? " [Link:" + link + "]" : "");
    }

    /** Lấy đường dẫn đã ghi trong thông báo; chỉ nhận đường dẫn nội bộ bắt đầu bằng prefix (ví dụ /student/). */
    public static String linkOf(String text, String prefix) {
        if (text == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\[Link:([^\\]\\s]+)\\]").matcher(text);
        if (!m.find()) return null;
        String link = m.group(1);
        return link.startsWith(prefix) && !link.startsWith("//") && !link.contains("..") ? link : null;
    }

    /** Gửi thông báo cho mọi học sinh đang học các lớp trong danh sách. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void notifyStudentsOfClasses(java.util.Collection<Integer> classIds, String title, String content) {
        if (classIds == null || classIds.isEmpty()) return;
        try {
            List<?> ids = entityManager.createNativeQuery(
                            "SELECT DISTINCT student_id FROM class_enrollments WHERE class_id IN (:cIds) AND student_id IS NOT NULL")
                    .setParameter("cIds", classIds)
                    .getResultList();
            for (Object id : ids) {
                if (id == null) continue;
                entityManager.createNativeQuery(
                                "INSERT INTO notifications (user_id, title, content, is_read, created_at) "
                                        + "VALUES (:uId, :title, :content, 0, NOW())")
                        .setParameter("uId", ((Number) id).intValue())
                        .setParameter("title", cut(title, 150))
                        .setParameter("content", content != null ? content : "")
                        .executeUpdate();
            }
        } catch (Exception ignored) {
        }
    }

    /** Gửi thông báo cho giáo viên dạy môn ở lớp (theo phân công class_subject_teachers). */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void notifyTeachersOfClassSubject(Integer classId, Integer subjectId, String title, String content) {
        if (classId == null) return;
        try {
            List<?> ids = entityManager.createNativeQuery(
                            "SELECT DISTINCT teacher_id FROM class_subject_teachers WHERE class_id = :cId "
                                    + "AND (:sId = 0 OR subject_id = :sId) AND teacher_id IS NOT NULL")
                    .setParameter("cId", classId)
                    .setParameter("sId", subjectId != null ? subjectId : 0)
                    .getResultList();
            for (Object id : ids) {
                if (id == null) continue;
                entityManager.createNativeQuery(
                                "INSERT INTO notifications (user_id, title, content, is_read, created_at) "
                                        + "VALUES (:uId, :title, :content, 0, NOW())")
                        .setParameter("uId", ((Number) id).intValue())
                        .setParameter("title", cut(title, 150))
                        .setParameter("content", content != null ? content : "")
                        .executeUpdate();
            }
        } catch (Exception ignored) {
        }
    }

    private static String cut(String s, int max) {
        if (s == null) return "Thông báo";
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
