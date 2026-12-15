package com.smartedu.smartedu.teacher.controller;

import com.smartedu.smartedu.teacher.repository.AssignmentRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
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
@RequestMapping("/teacher")
public class TeacherController {

    private final AssignmentRepository assignmentRepository;

    @PersistenceContext
    private EntityManager entityManager;

    public TeacherController(AssignmentRepository assignmentRepository) {
        this.assignmentRepository = assignmentRepository;
    }

    @GetMapping({"", "/", "/dashboard"})
    public String dashboard(Model model, Principal principal) {
        TeacherContext ctx = resolveTeacherContext(principal);

        RowList homeroomClasses = new RowList();
        RowList assignedSubjects = new RowList();

        if (ctx.teacherId != null) {
            for (Object raw : assignmentRepository.findHomeroomClassesByTeacherId(ctx.teacherId)) {
                Object[] r = (Object[]) raw;
                RowMap item = new RowMap();
                item.put("classId", r[0] != null ? ((Number) r[0]).intValue() : null);
                item.put("className", r[1] != null ? String.valueOf(r[1]) : "-");
                item.put("courseName", r[4] != null ? String.valueOf(r[4]) : "-");
                item.put("totalStudents", r[5] != null ? ((Number) r[5]).intValue() : 0);
                item.put("period", (r[2] != null ? r[2] : "-") + " - " + (r[3] != null ? r[3] : "-"));
                homeroomClasses.add(item);
            }

            for (Object raw : assignmentRepository.findAssignedSubjectsByTeacherId(ctx.teacherId)) {
                Object[] r = (Object[]) raw;
                RowMap item = new RowMap();
                item.put("classId", r[0] != null ? ((Number) r[0]).intValue() : null);
                item.put("className", r[1] != null ? String.valueOf(r[1]) : "-");
                item.put("subjectId", r[2] != null ? ((Number) r[2]).intValue() : null);
                item.put("subjectName", r[3] != null ? String.valueOf(r[3]) : "-");
                item.put("courseName", r[4] != null ? String.valueOf(r[4]) : "-");
                item.put("period", (r[5] != null ? r[5] : "-") + " - " + (r[6] != null ? r[6] : "-"));
                assignedSubjects.add(item);
            }
        }

        int homeroomClassCount = 0;
        int subjectCount = 0;
        int assessmentCount = 0;

        if (ctx.teacherId != null) {
            Integer c1 = assignmentRepository.countHomeroomClassesByTeacher(ctx.teacherId);
            Integer c2 = assignmentRepository.countAssignedSubjectsByTeacher(ctx.teacherId);
            Integer c3 = assignmentRepository.countAssessmentsForTeacher(ctx.teacherId);
            homeroomClassCount = c1 != null ? c1 : 0;
            subjectCount = c2 != null ? c2 : 0;
            assessmentCount = c3 != null ? c3 : 0;
        }

        populateCommonModel(model, ctx, "dashboard");
        model.addAttribute("homeroomClassCount", homeroomClassCount);
        model.addAttribute("subjectCount", subjectCount);
        model.addAttribute("assessmentCount", assessmentCount);
        model.addAttribute("homeroomClasses", homeroomClasses);
        model.addAttribute("assignedSubjects", assignedSubjects);

        return "teacher/dashboard";
    }

    @GetMapping("/profile")
    public String profile(Model model, Principal principal) {
        TeacherContext ctx = resolveTeacherContext(principal);
        populateCommonModel(model, ctx, "profile");

        Map<String, Object> userMap = new LinkedHashMap<>();
        userMap.put("id", ctx.teacherId);
        userMap.put("idUser", ctx.teacherId);
        userMap.put("username", ctx.loginName);
        userMap.put("fullName", ctx.fullName);
        userMap.put("email", ctx.email);
        userMap.put("phone", ctx.phone);
        userMap.put("gender", ctx.gender);
        userMap.put("avatar", ctx.avatar);
        userMap.put("avatarUrl", ctx.avatar);
        userMap.put("role", "TEACHER");
        userMap.put("roleLabel", "Giáo viên");

        model.addAttribute("user", userMap);
        model.addAttribute("profile", userMap);
        model.addAttribute("teacher", userMap);
        model.addAttribute("backUrl", "/teacher/dashboard");
        model.addAttribute("dashboardUrl", "/teacher/dashboard");

        return "teacher/profile";
    }

    @GetMapping("/classes")
    public String classesAndStudents(@RequestParam(value = "classId", required = false) Integer selectedClassId,
                                     @RequestParam(value = "subjectId", required = false) Integer selectedSubjectId,
                                     @RequestParam(value = "showGrades", required = false, defaultValue = "false") boolean showGrades,
                                     Model model,
                                     Principal principal) {
        TeacherContext ctx = resolveTeacherContext(principal);

        RowList homeroomClasses = new RowList();
        Integer activeClassId = selectedClassId;

        if (ctx.teacherId != null) {
            for (Object raw : assignmentRepository.findHomeroomClassesByTeacherId(ctx.teacherId)) {
                Object[] r = (Object[]) raw;
                Integer classId = r[0] != null ? ((Number) r[0]).intValue() : null;
                RowMap item = new RowMap();
                item.put("classId", classId);
                item.put("className", r[1] != null ? String.valueOf(r[1]) : "-");
                item.put("courseName", r[4] != null ? String.valueOf(r[4]) : "-");
                item.put("totalStudents", r[5] != null ? ((Number) r[5]).intValue() : 0);
                item.put("period", (r[2] != null ? r[2] : "-") + " - " + (r[3] != null ? r[3] : "-"));
                homeroomClasses.add(item);

                if (activeClassId == null && classId != null) activeClassId = classId;
            }
        }

        String activeClassName = "-";
        for (RowMap cls : homeroomClasses) {
            if (activeClassId != null && activeClassId.equals(cls.get("classId"))) {
                activeClassName = String.valueOf(cls.get("className"));
                break;
            }
        }
        if ("-".equals(activeClassName) && activeClassId != null) {
            activeClassName = findClassNameById(activeClassId);
        }

        RowList students = loadStudentsByClassId(activeClassId);
        RowList classSubjects = new RowList();
        Integer activeSubjectId = selectedSubjectId;
        String activeSubjectName = "Chưa có môn học";

        if (activeClassId != null) {
            for (Object raw : findSubjectsByClassId(activeClassId)) {
                Object[] r = (Object[]) raw;
                Integer sId = r[0] != null ? ((Number) r[0]).intValue() : null;
                String sName = r[1] != null ? String.valueOf(r[1]) : "-";
                RowMap sMap = new RowMap();
                sMap.put("subjectId", sId);
                sMap.put("subjectName", sName);
                classSubjects.add(sMap);
                if (activeSubjectId == null && sId != null) activeSubjectId = sId;
            }
        }

        if (!classSubjects.isEmpty()) {
            boolean foundSelected = false;
            for (RowMap sm : classSubjects) {
                if (activeSubjectId != null && activeSubjectId.equals(sm.get("subjectId"))) {
                    activeSubjectName = String.valueOf(sm.get("subjectName"));
                    foundSelected = true;
                    break;
                }
            }
            if (!foundSelected) {
                RowMap first = classSubjects.get(0);
                activeSubjectId = (Integer) first.get("subjectId");
                activeSubjectName = String.valueOf(first.get("subjectName"));
            }
        }

        populateCommonModel(model, ctx, "classes");
        model.addAttribute("homeroomClasses", homeroomClasses);
        model.addAttribute("activeClassId", activeClassId);
        model.addAttribute("activeClassName", activeClassName);
        model.addAttribute("students", students);
        model.addAttribute("classSubjects", classSubjects);
        model.addAttribute("activeSubjectId", activeSubjectId);
        model.addAttribute("activeSubjectName", activeSubjectName);
        model.addAttribute("showGrades", showGrades);

        return "teacher/classes";
    }

    @GetMapping("/class-detail/homework-files/{fileId}/view")
    public ResponseEntity<Resource> viewHomeworkFile(@PathVariable("fileId") Long fileId) {
        return viewStoredFile(
                "SELECT file_name, stored_file_name FROM teacher_lesson_homework_files WHERE id_hw_file = :id",
                fileId,
                "homework-file"
        );
    }

    @GetMapping("/class-detail/submissions/{submissionId}/view")
    public ResponseEntity<Resource> viewSubmission(@PathVariable("submissionId") Long submissionId) {
        return viewStoredFile(
                "SELECT file_name, stored_file_name FROM teacher_homework_submissions WHERE id_submission = :id",
                submissionId,
                "submission"
        );
    }

    @GetMapping("/class-detail/materials/{id}/view")
    public ResponseEntity<Resource> viewMaterial(@PathVariable("id") Long materialId) {
        return viewStoredFile(
                "SELECT file_name, stored_file_name FROM teacher_lesson_materials WHERE id_material = :id",
                materialId,
                "file"
        );
    }

    @GetMapping("/assessments")
    public String assessments(Model model, Principal principal) {
        TeacherContext ctx = resolveTeacherContext(principal);

        RowList assignedSubjects = new RowList();
        RowList assessments = new RowList();
        Set<Integer> relatedClassIds = new HashSet<>();

        if (ctx.teacherId != null) {
            for (Object raw : assignmentRepository.findAssignedSubjectsByTeacherId(ctx.teacherId)) {
                Object[] r = (Object[]) raw;
                Integer classId = r[0] != null ? ((Number) r[0]).intValue() : null;
                RowMap item = new RowMap();
                item.put("classId", classId);
                item.put("className", r[1] != null ? String.valueOf(r[1]) : "-");
                item.put("subjectId", r[2] != null ? ((Number) r[2]).intValue() : null);
                item.put("subjectName", r[3] != null ? String.valueOf(r[3]) : "-");
                item.put("courseName", r[4] != null ? String.valueOf(r[4]) : "-");
                item.put("period", (r[5] != null ? r[5] : "-") + " - " + (r[6] != null ? r[6] : "-"));
                assignedSubjects.add(item);

                if (classId != null) relatedClassIds.add(classId);
            }

            for (Object raw : assignmentRepository.findHomeroomClassesByTeacherId(ctx.teacherId)) {
                Object[] r = (Object[]) raw;
                if (r[0] != null) relatedClassIds.add(((Number) r[0]).intValue());
            }

            List rows = relatedClassIds.isEmpty()
                    ? assignmentRepository.findAssessmentsByTeacherOnly(ctx.teacherId)
                    : assignmentRepository.findAssessmentsByTeacherAndClasses(ctx.teacherId, relatedClassIds);

            for (Object raw : rows) {
                Object[] r = (Object[]) raw;
                RowMap item = new RowMap();
                item.put("idAssessment", r[0] != null ? ((Number) r[0]).intValue() : null);
                item.put("title", r[1] != null ? String.valueOf(r[1]) : "-");
                item.put("type", r[2] != null ? String.valueOf(r[2]) : "-");
                item.put("durationMinutes", r[3] != null ? ((Number) r[3]).intValue() : 0);
                item.put("dueDate", r[4] != null ? String.valueOf(r[4]) : "-");
                item.put("className", r[5] != null ? String.valueOf(r[5]) : "-");
                item.put("submissionCount", r[6] != null ? ((Number) r[6]).intValue() : 0);
                item.put("avgScore", r[7] != null ? String.valueOf(r[7]) : "-");
                assessments.add(item);
            }
        }

        populateCommonModel(model, ctx, "assessments");
        model.addAttribute("assignedSubjects", assignedSubjects);
        model.addAttribute("assessments", assessments);

        return "teacher/assessments";
    }

    private ResponseEntity<Resource> viewStoredFile(String sql, Long id, String fallbackName) {
        try {
            List rows = entityManager.createNativeQuery(sql).setParameter("id", id).getResultList();
            if (rows == null || rows.isEmpty()) return ResponseEntity.notFound().build();
            Object[] r = (Object[]) rows.get(0);
            String origName = r[0] != null ? String.valueOf(r[0]) : fallbackName;
            String storedName = r[1] != null ? String.valueOf(r[1]) : "";
            if (storedName.isBlank()) return ResponseEntity.notFound().build();
            Path filePath = Paths.get(System.getProperty("java.io.tmpdir"), "smartedu-materials").resolve(storedName).normalize();
            if (!Files.exists(filePath)) return ResponseEntity.notFound().build();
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

    private String findClassNameById(Integer classId) {
        if (classId == null) return "-";
        try {
            List rows = entityManager.createNativeQuery("SELECT class_name FROM classes WHERE id_class = :classId")
                    .setParameter("classId", classId).getResultList();
            if (rows != null && !rows.isEmpty() && rows.get(0) != null) return String.valueOf(rows.get(0));
        } catch (Exception ignored) {
        }
        return "-";
    }

    private List findSubjectsByClassId(Integer classId) {
        try {
            List rows = entityManager.createNativeQuery(
                            "SELECT DISTINCT s.id_subject, s.subject_name "
                                    + "FROM subjects s "
                                    + "WHERE s.id_subject IN ( "
                                    + "   SELECT cst.subject_id FROM class_subject_teachers cst WHERE cst.class_id = :classId AND cst.subject_id IS NOT NULL "
                                    + "   UNION "
                                    + "   SELECT cs.subject_id FROM course_subjects cs "
                                    + "   JOIN classes c ON c.course_id = cs.course_id "
                                    + "   WHERE c.id_class = :classId AND cs.subject_id IS NOT NULL "
                                    + ") "
                                    + "ORDER BY s.subject_name ASC, s.id_subject ASC"
                    )
                    .setParameter("classId", classId)
                    .getResultList();
            if (rows != null && !rows.isEmpty()) return rows;
        } catch (Exception ignored) {
        }
        return Collections.emptyList();
    }

    private RowList loadStudentsByClassId(Integer classId) {
        RowList students = new RowList();
        if (classId == null) return students;
        try {
            List stuList = assignmentRepository.findStudentsByClassId(classId);
            if (stuList != null) {
                for (Object raw : stuList) {
                    Object[] r = (Object[]) raw;
                    RowMap stu = new RowMap();
                    stu.put("studentId", r[0] != null ? ((Number) r[0]).intValue() : null);
                    stu.put("username", r[1] != null ? String.valueOf(r[1]) : "-");
                    stu.put("fullName", r[2] != null ? String.valueOf(r[2]) : "-");
                    stu.put("email", r[3] != null ? String.valueOf(r[3]) : "-");
                    stu.put("phone", r[4] != null ? String.valueOf(r[4]) : "-");
                    stu.put("enrolledAt", r[5] != null ? String.valueOf(r[5]) : "-");
                    students.add(stu);
                }
            }
        } catch (Exception ignored) {
        }
        return students;
    }

    private TeacherContext resolveTeacherContext(Principal principal) {
        String loginName = (principal != null && principal.getName() != null) ? principal.getName() : "teacher";
        Integer teacherId = null;
        String fullName = loginName;
        String email = "";
        String phone = "";
        String gender = "Nam";
        String avatar = "";
        try {
            List userRows = assignmentRepository.findUserRowByLogin(loginName);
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
        return new TeacherContext(loginName, fullName, initial, teacherId, email, phone, gender, avatar);
    }

    private void populateCommonModel(Model model, TeacherContext ctx, String activeMenu) {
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

    private static class TeacherContext {
        final String loginName, fullName, initial, email, phone, gender, avatar;
        final Integer teacherId;

        TeacherContext(String loginName, String fullName, String initial, Integer teacherId,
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
}