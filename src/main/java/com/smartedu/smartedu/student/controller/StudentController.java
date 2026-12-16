package com.smartedu.smartedu.student.controller;

import com.smartedu.smartedu.student.repository.EnrollmentRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.security.Principal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Controller
@RequestMapping("/student")
public class StudentController {

    private final EnrollmentRepository enrollmentRepository;

    @PersistenceContext
    private EntityManager entityManager;

    public StudentController(EnrollmentRepository enrollmentRepository) {
        this.enrollmentRepository = enrollmentRepository;
    }

    @GetMapping({"", "/", "/dashboard"})
    public String dashboard(Model model, Principal principal) {
        String loginName = (principal != null && principal.getName() != null)
                ? principal.getName()
                : "student";

        Integer studentId = null;
        String fullName = loginName;

        List<Object[]> userRows = enrollmentRepository.findUserRowByLogin(loginName);
        if (userRows != null && !userRows.isEmpty()) {
            Object[] u = userRows.get(0);
            if (u.length > 0 && u[0] != null) {
                studentId = ((Number) u[0]).intValue();
            }
            if (u.length > 2 && u[2] != null && !String.valueOf(u[2]).trim().isEmpty()) {
                fullName = String.valueOf(u[2]);
            }
        }

        String initial = fullName.trim().isEmpty()
                ? "S"
                : fullName.trim().substring(0, 1).toUpperCase(Locale.ROOT);

        var enrolledClasses = new ArrayList<>();
        var uniqueClassIds = new HashSet<Integer>();

        if (studentId != null) {
            List<Object[]> rows = enrollmentRepository.findEnrolledClassesByStudentId(studentId);
            for (Object[] r : rows) {
                Integer classId = r[0] != null ? ((Number) r[0]).intValue() : null;
                String className = r[1] != null ? String.valueOf(r[1]) : "-";
                String startDate = r[2] != null ? String.valueOf(r[2]) : "-";
                String endDate = r[3] != null ? String.valueOf(r[3]) : "-";
                String courseName = r[4] != null ? String.valueOf(r[4]) : "-";
                String teacherName = r[5] != null ? String.valueOf(r[5]) : "-";
                String enrolledAt = r[6] != null ? String.valueOf(r[6]) : "-";

                if (classId != null) {
                    uniqueClassIds.add(classId);
                }

                var item = new LinkedHashMap<String, Object>();
                item.put("classId", classId);
                item.put("className", className);
                item.put("courseName", courseName);
                item.put("teacherName", teacherName);
                item.put("period", startDate + " - " + endDate);
                item.put("enrolledAt", enrolledAt);
                enrolledClasses.add(item);
            }
        }

        int classCount = uniqueClassIds.size();
        int assessmentCount = 0;
        int submissionCount = 0;
        String avgScoreText = "-";

        if (studentId != null) {
            if (!uniqueClassIds.isEmpty()) {
                Set<Integer> classIdSet = uniqueClassIds;
                Integer asmTotal = enrollmentRepository.countAssessmentsInClasses(classIdSet);
                assessmentCount = asmTotal != null ? asmTotal : 0;
            }
            Integer subTotal = enrollmentRepository.countSubmissionsByStudent(studentId);
            submissionCount = subTotal != null ? subTotal : 0;

            Double avgScore = enrollmentRepository.findAverageScoreByStudent(studentId);
            if (avgScore != null) {
                avgScoreText = String.format(Locale.ROOT, "%.2f", avgScore);
            }
        }

        model.addAttribute("currentUser", loginName);
        model.addAttribute("currentUserFullName", fullName);
        model.addAttribute("currentUserRole", "STUDENT");
        model.addAttribute("currentUserRoleLabel", "Học sinh");
        model.addAttribute("currentUserAvatarInitial", initial);
        model.addAttribute("classCount", classCount);
        model.addAttribute("assessmentCount", assessmentCount);
        model.addAttribute("submissionCount", submissionCount);
        model.addAttribute("avgScoreText", avgScoreText);
        model.addAttribute("enrolledClasses", enrolledClasses);
        model.addAttribute("classSubjectGroups", buildClassSubjectGroups(enrolledClasses));
        model.addAttribute("headerNotifications", Collections.emptyList());
        model.addAttribute("unreadNotificationsCount", 0);

        return "student/dashboard";
    }

    @GetMapping("/profile")
    public String profile(Model model, Principal principal) {
        String loginName = (principal != null && principal.getName() != null)
                ? principal.getName()
                : "student";

        Integer studentId = null;
        String fullName = loginName;
        String email = "";
        String phone = "";
        String gender = "Nam";
        String avatar = "";
        String studentClass = "Chưa cập nhật";

        List<Object[]> userRows = enrollmentRepository.findUserRowByLogin(loginName);
        if (userRows != null && !userRows.isEmpty()) {
            Object[] u = userRows.get(0);
            if (u.length > 0 && u[0] != null) {
                studentId = ((Number) u[0]).intValue();
            }
            if (u.length > 2 && u[2] != null && !String.valueOf(u[2]).trim().isEmpty()) {
                fullName = String.valueOf(u[2]);
            }
            if (u.length > 3 && u[3] != null) {
                email = String.valueOf(u[3]);
            }
            if (u.length > 4 && u[4] != null) {
                phone = String.valueOf(u[4]);
            }
            if (u.length > 5 && u[5] != null && !String.valueOf(u[5]).trim().isEmpty()) {
                gender = String.valueOf(u[5]);
            }
            if (u.length > 6 && u[6] != null) {
                avatar = String.valueOf(u[6]);
            }
        }

        if (studentId != null) {
            List<Object[]> rows = enrollmentRepository.findEnrolledClassesByStudentId(studentId);
            if (rows != null && !rows.isEmpty()) {
                List<String> classNames = new ArrayList<>();
                for (Object[] r : rows) {
                    if (r.length > 1 && r[1] != null) {
                        String cName = String.valueOf(r[1]).trim();
                        if (!cName.isEmpty() && !classNames.contains(cName)) {
                            classNames.add(cName);
                        }
                    }
                }
                if (!classNames.isEmpty()) {
                    studentClass = String.join(", ", classNames);
                }
            }
        }

        String initial = fullName.trim().isEmpty()
                ? "HS"
                : fullName.trim().substring(0, 1).toUpperCase(Locale.ROOT);

        model.addAttribute("activeMenu", "profile");
        model.addAttribute("currentUser", loginName);
        model.addAttribute("currentUserId", studentId);
        model.addAttribute("currentUserFullName", fullName);
        model.addAttribute("currentUserEmail", email);
        model.addAttribute("currentUserPhone", phone);
        model.addAttribute("currentUserGender", gender);
        model.addAttribute("currentUserAvatar", avatar);
        model.addAttribute("currentStudentClass", studentClass);
        model.addAttribute("currentUserRole", "STUDENT");
        model.addAttribute("currentUserRoleLabel", "Học sinh");
        model.addAttribute("currentUserAvatarInitial", initial);
        model.addAttribute("headerNotifications", Collections.emptyList());
        model.addAttribute("unreadNotificationsCount", 0);
        model.addAttribute("toastAutoHideSeconds", 4);

        return "student/profile";
    }

    /**
     * Mỗi lớp học sinh đã tham gia -> danh sách môn học của lớp đó
     * (lấy từ phân công môn của lớp, môn của lớp và môn của khóa học).
     */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> buildClassSubjectGroups(List<?> enrolledClasses) {
        List<Map<String, Object>> groups = new ArrayList<>();
        Set<Integer> seenClass = new HashSet<>();
        for (Object o : enrolledClasses) {
            if (!(o instanceof Map)) continue;
            Map<String, Object> cls = (Map<String, Object>) o;
            Object cidObj = cls.get("classId");
            if (!(cidObj instanceof Number)) continue;
            int classId = ((Number) cidObj).intValue();
            if (!seenClass.add(classId)) continue;

            List<Map<String, Object>> subjects = new ArrayList<>();
            try {
                List<Object[]> rows = entityManager.createNativeQuery(
                                "SELECT s.id_subject, s.subject_name, d.department_name, "
                                        + "(SELECT GROUP_CONCAT(DISTINCT u.full_name SEPARATOR ', ') "
                                        + "   FROM class_subject_teachers cst JOIN users u ON u.id_user = cst.teacher_id "
                                        + "  WHERE cst.class_id = :cId AND cst.subject_id = s.id_subject) AS teachers, "
                                        + "(SELECT COUNT(*) FROM teacher_lessons tl WHERE tl.class_id IN (SELECT c2.class_id FROM class_subject_teachers c1 JOIN class_subject_teachers c2 ON c2.teacher_id = c1.teacher_id AND c2.subject_id = c1.subject_id WHERE c1.class_id = :cId AND c1.subject_id = s.id_subject UNION SELECT :cId) AND tl.subject_id = s.id_subject) AS lessonCount, "
                                        + "(SELECT COUNT(*) FROM teacher_class_exams e WHERE e.class_id IN (SELECT c2.class_id FROM class_subject_teachers c1 JOIN class_subject_teachers c2 ON c2.teacher_id = c1.teacher_id AND c2.subject_id = c1.subject_id WHERE c1.class_id = :cId AND c1.subject_id = s.id_subject UNION SELECT :cId) AND e.subject_id = s.id_subject "
                                        + "    AND UPPER(e.approval_status) = 'ASSIGNED') AS examCount "
                                        + "FROM subjects s "
                                        + "LEFT JOIN departments d ON d.id_department = s.department_id "
                                        + "WHERE s.id_subject IN ( "
                                        + "   SELECT cst.subject_id FROM class_subject_teachers cst WHERE cst.class_id = :cId "
                                        + "   UNION SELECT cs.subject_id FROM class_subjects cs WHERE cs.class_id = :cId "
                                        + "   UNION SELECT csj.subject_id FROM course_subjects csj "
                                        + "         JOIN classes c ON c.course_id = csj.course_id WHERE c.id_class = :cId ) "
                                        + "ORDER BY s.subject_name")
                        .setParameter("cId", classId)
                        .getResultList();
                for (Object[] r : rows) {
                    Map<String, Object> sub = new LinkedHashMap<>();
                    sub.put("subjectId", r[0] != null ? ((Number) r[0]).intValue() : null);
                    sub.put("subjectName", r[1] != null ? String.valueOf(r[1]) : "-");
                    sub.put("departmentName", r[2] != null ? String.valueOf(r[2]) : "-");
                    Object teacher = r[3] != null ? r[3] : cls.get("teacherName");
                    sub.put("teacherName", teacher != null ? String.valueOf(teacher) : "-");
                    sub.put("lessonCount", r[4] != null ? ((Number) r[4]).intValue() : 0);
                    sub.put("examCount", r[5] != null ? ((Number) r[5]).intValue() : 0);
                    subjects.add(sub);
                }
            } catch (Exception ignored) {
            }

            Map<String, Object> group = new LinkedHashMap<>();
            group.put("classId", classId);
            group.put("className", cls.get("className"));
            group.put("courseName", cls.get("courseName"));
            group.put("subjects", subjects);
            groups.add(group);
        }
        return groups;
    }
}
