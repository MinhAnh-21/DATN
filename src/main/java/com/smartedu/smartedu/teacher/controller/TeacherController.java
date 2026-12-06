package com.smartedu.smartedu.teacher.controller;

import com.smartedu.smartedu.teacher.repository.AssignmentRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.servlet.http.HttpSession;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.Principal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Controller
@RequestMapping("/teacher")
public class TeacherController {

    private final AssignmentRepository assignmentRepository;

    @PersistenceContext
    private EntityManager entityManager;

    public TeacherController(AssignmentRepository assignmentRepository) {
        this.assignmentRepository = assignmentRepository;
    }

    private Path getUploadDirectory() throws Exception {
        Path uploadDir = Paths.get(System.getProperty("java.io.tmpdir"), "smartedu-materials");
        Files.createDirectories(uploadDir);
        return uploadDir;
    }

    private String formatExamScheduleDateTime(Object examDateObj, Object startTimeObj) {
        if (examDateObj == null) {
            return "";
        }
        String dateStr = String.valueOf(examDateObj).trim();
        if (dateStr.isEmpty() || "-".equals(dateStr)) {
            return "";
        }
        if (dateStr.length() > 10) {
            dateStr = dateStr.substring(0, 10);
        }
        String timeStr = startTimeObj != null ? String.valueOf(startTimeObj).trim() : "";
        if (timeStr.isEmpty() || "-".equals(timeStr)) {
            timeStr = "08:00";
        }
        try {
            LocalDate d = LocalDate.parse(dateStr);
            String normalizedTime = timeStr.length() == 4 && timeStr.charAt(1) == ':' ? "0" + timeStr : timeStr;
            LocalTime t;
            if (normalizedTime.length() >= 5) {
                t = LocalTime.parse(normalizedTime.substring(0, 5), DateTimeFormatter.ofPattern("HH:mm"));
            } else {
                t = LocalTime.of(8, 0);
            }
            return LocalDateTime.of(d, t).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"));
        } catch (Exception ignored) {
            return dateStr + "T08:00";
        }
    }

    private Integer resolveCourseIdByClassId(Integer classId) {
        if (classId == null) {
            return null;
        }
        try {
            List rows = entityManager.createNativeQuery(
                            "SELECT course_id FROM classes WHERE id_class = :cId AND course_id IS NOT NULL LIMIT 1"
                    )
                    .setParameter("cId", classId)
                    .getResultList();
            if (rows != null && !rows.isEmpty() && rows.get(0) != null) {
                return ((Number) rows.get(0)).intValue();
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private RowMap resolveAcademicExamConfig(Integer classId, Integer subjectId, String category) {
        String cat = category != null ? category.trim().toUpperCase(Locale.ROOT) : "QUIZ_15M";
        int duration = "MIDTERM".equals(cat) ? 60 : ("FINAL".equals(cat) ? 90 : 15);
        String scheduleInput = "";
        String scheduleRaw = "";

        Integer courseId = resolveCourseIdByClassId(classId);

        if (subjectId != null && subjectId > 0 && ("MIDTERM".equals(cat) || "FINAL".equals(cat))) {
            try {
                String sql = "SELECT exam_date, start_time, duration_minutes "
                        + "FROM exam_schedules "
                        + "WHERE subject_id = :sId AND UPPER(TRIM(exam_type)) = :exType "
                        + (courseId != null ? "AND (:coId IS NULL OR course_id = :coId) " : "")
                        + "ORDER BY " + (courseId != null ? "CASE WHEN course_id = :coId THEN 0 ELSE 1 END, " : "")
                        + "id DESC LIMIT 1";

                jakarta.persistence.Query q = entityManager.createNativeQuery(sql)
                        .setParameter("sId", subjectId)
                        .setParameter("exType", cat);
                if (courseId != null) {
                    q.setParameter("coId", courseId);
                }

                List rows = q.getResultList();
                if (rows != null && !rows.isEmpty()) {
                    Object[] r = (Object[]) rows.get(0);
                    if (r.length > 2 && r[2] != null) {
                        int dVal = ((Number) r[2]).intValue();
                        if (dVal > 0) {
                            duration = dVal;
                        }
                    }
                    String dtLocal = formatExamScheduleDateTime(r[0], r.length > 1 ? r[1] : null);
                    if (!dtLocal.isEmpty()) {
                        scheduleInput = dtLocal;
                        scheduleRaw = dtLocal.replace('T', ' ');
                    }
                }
            } catch (Exception ignored) {
            }
        }

        RowMap cfg = new RowMap();
        cfg.put("category", cat);
        cfg.put("durationMinutes", duration);
        cfg.put("scheduleInput", scheduleInput);
        cfg.put("scheduleRaw", scheduleRaw);
        return cfg;
    }

    private int maxMcqForCategory(String cat) {
        String c = cat != null ? cat.trim().toUpperCase(Locale.ROOT) : "QUIZ_15M";
        if ("MIDTERM".equals(c) || "FINAL".equals(c)) {
            return 20;
        }
        return 10;
    }

    private int maxFillForCategory(String cat) {
        String c = cat != null ? cat.trim().toUpperCase(Locale.ROOT) : "QUIZ_15M";
        if ("FINAL".equals(c)) {
            return 40;
        }
        if ("MIDTERM".equals(c)) {
            return 20;
        }
        return 0;
    }

    private String examDraftSessionKey(Integer classId, Integer subjectId, String category) {
        String c = (category != null && !category.isBlank()) ? category.trim().toUpperCase(Locale.ROOT) : "QUIZ_15M";
        return "EXAM_SELECTED_IDS_" + (classId != null ? classId : 0) + "_" + (subjectId != null ? subjectId : 0) + "_" + c;
    }

    @SuppressWarnings("unchecked")
    private List<Integer> getSessionSelectedQuestionIds(HttpSession session, Integer classId, Integer subjectId, String category) {
        if (session == null) {
            return Collections.emptyList();
        }
        Object raw = session.getAttribute(examDraftSessionKey(classId, subjectId, category));
        if (raw instanceof List<?> list) {
            List<Integer> out = new ArrayList<>();
            Set<Integer> seen = new LinkedHashSet<>();
            for (Object item : list) {
                if (item instanceof Number n && seen.add(n.intValue())) {
                    out.add(n.intValue());
                } else if (item != null) {
                    try {
                        int val = Integer.parseInt(String.valueOf(item).trim());
                        if (seen.add(val)) {
                            out.add(val);
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            return out;
        }
        return Collections.emptyList();
    }

    private void setSessionSelectedQuestionIds(HttpSession session, Integer classId, Integer subjectId, String category, List<Integer> ids) {
        if (session == null) {
            return;
        }
        List<Integer> clean = new ArrayList<>();
        Set<Integer> seen = new LinkedHashSet<>();
        if (ids != null) {
            for (Integer id : ids) {
                if (id != null && seen.add(id)) {
                    clean.add(id);
                }
            }
        }
        session.setAttribute(examDraftSessionKey(classId, subjectId, category), clean);
    }

    @GetMapping({"", "/", "/dashboard"})
    public String dashboard(Model model, Principal principal) {
        TeacherContext ctx = resolveTeacherContext(principal);

        RowList homeroomClasses = new RowList();
        RowList assignedSubjects = new RowList();

        if (ctx.teacherId != null) {
            List homoRows = assignmentRepository.findHomeroomClassesByTeacherId(ctx.teacherId);
            for (Object raw : homoRows) {
                Object[] r = (Object[]) raw;
                String startDate = r[2] != null ? String.valueOf(r[2]) : "-";
                String endDate = r[3] != null ? String.valueOf(r[3]) : "-";

                RowMap item = new RowMap();
                item.put("classId", r[0] != null ? ((Number) r[0]).intValue() : null);
                item.put("className", r[1] != null ? String.valueOf(r[1]) : "-");
                item.put("courseName", r[4] != null ? String.valueOf(r[4]) : "-");
                item.put("totalStudents", r[5] != null ? ((Number) r[5]).intValue() : 0);
                item.put("period", startDate + " - " + endDate);
                homeroomClasses.add(item);
            }

            List subjRows = assignmentRepository.findAssignedSubjectsByTeacherId(ctx.teacherId);
            for (Object raw : subjRows) {
                Object[] r = (Object[]) raw;
                String startDate = r[5] != null ? String.valueOf(r[5]) : "-";
                String endDate = r[6] != null ? String.valueOf(r[6]) : "-";

                RowMap item = new RowMap();
                item.put("classId", r[0] != null ? ((Number) r[0]).intValue() : null);
                item.put("className", r[1] != null ? String.valueOf(r[1]) : "-");
                item.put("subjectId", r[2] != null ? ((Number) r[2]).intValue() : null);
                item.put("subjectName", r[3] != null ? String.valueOf(r[3]) : "-");
                item.put("courseName", r[4] != null ? String.valueOf(r[4]) : "-");
                item.put("period", startDate + " - " + endDate);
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
            List homoRows = assignmentRepository.findHomeroomClassesByTeacherId(ctx.teacherId);
            for (Object raw : homoRows) {
                Object[] r = (Object[]) raw;
                Integer classId = r[0] != null ? ((Number) r[0]).intValue() : null;
                String startDate = r[2] != null ? String.valueOf(r[2]) : "-";
                String endDate = r[3] != null ? String.valueOf(r[3]) : "-";

                RowMap item = new RowMap();
                item.put("classId", classId);
                item.put("className", r[1] != null ? String.valueOf(r[1]) : "-");
                item.put("courseName", r[4] != null ? String.valueOf(r[4]) : "-");
                item.put("totalStudents", r[5] != null ? ((Number) r[5]).intValue() : 0);
                item.put("period", startDate + " - " + endDate);
                homeroomClasses.add(item);

                if (activeClassId == null && classId != null) {
                    activeClassId = classId;
                }
            }
        }

        RowList students = new RowList();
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

        RowList classSubjects = new RowList();
        Integer activeSubjectId = selectedSubjectId;
        String activeSubjectName = "Chưa có môn học";

        if (activeClassId != null) {
            List stuRows = assignmentRepository.findStudentsByClassId(activeClassId);
            for (Object raw : stuRows) {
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

            List subjRows = findSubjectsByClassId(activeClassId);
            for (Object raw : subjRows) {
                Object[] r = (Object[]) raw;
                Integer sId = r[0] != null ? ((Number) r[0]).intValue() : null;
                String sName = r[1] != null ? String.valueOf(r[1]) : "-";
                RowMap sMap = new RowMap();
                sMap.put("subjectId", sId);
                sMap.put("subjectName", sName);
                classSubjects.add(sMap);
                if (activeSubjectId == null && sId != null) {
                    activeSubjectId = sId;
                }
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

        RowList gradebookRows = new RowList();
        if (activeClassId != null) {
            gradebookRows = buildGradebookForClass(activeClassId, students);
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
        model.addAttribute("gradebookRows", gradebookRows);

        return "teacher/classes";
    }

    @GetMapping("/class-detail")
    public String classDetail(@RequestParam(value = "classId", required = false) Integer classId,
                              @RequestParam(value = "subjectId", required = false) Integer subjectId,
                              @RequestParam(value = "view", required = false, defaultValue = "lessons") String view,
                              @RequestParam(value = "examCategory", required = false) String examCategory,
                              @RequestParam(value = "editLessonId", required = false) Long editLessonId,
                              HttpSession session,
                              Model model,
                              Principal principal) {
        TeacherContext ctx = resolveTeacherContext(principal);

        RowMap classInfo = buildClassInfo(ctx, classId, subjectId);
        RowList students = loadStudentsByClassId(classId);
        classInfo.put("studentCount", students.size());

        RowList studentScoresList = new RowList();
        if (classId != null) {
            studentScoresList = buildGradebookForClass(classId, students);
        }

        RowList lessons = new RowList();
        RowList exams = new RowList();
        RowList curriculumItems = new RowList();
        RowMap editingLesson = null;
        int nextLessonOrder = 1;

        int maxQuiz15Order = 0;
        int maxMidtermOrder = 0;

        if (ctx.teacherId != null && classId != null) {
            Integer effSubjectId = subjectId != null ? subjectId : 0;
            nextLessonOrder = nextSequenceOrder(classId, subjectId);

            List<Object[]> matRows = new ArrayList<>();
            List<Object[]> hwRows = new ArrayList<>();
            List<Object[]> hwFileRows = new ArrayList<>();
            try {
                List rawMats = entityManager.createNativeQuery(
                        "SELECT id_material, lesson_id, material_type, title, content_or_url, file_name, stored_file_name "
                                + "FROM teacher_lesson_materials ORDER BY id_material ASC"
                ).getResultList();
                for (Object o : rawMats) matRows.add((Object[]) o);
            } catch (Exception ignored) {
            }

            try {
                List rawHws = entityManager.createNativeQuery(
                        "SELECT id_homework, lesson_id, title, description, due_date "
                                + "FROM teacher_lesson_homeworks WHERE class_id = :classId ORDER BY id_homework ASC"
                ).setParameter("classId", classId).getResultList();
                for (Object o : rawHws) hwRows.add((Object[]) o);
            } catch (Exception ignored) {
            }

            try {
                List rawHwFiles = entityManager.createNativeQuery(
                        "SELECT f.id_hw_file, f.homework_id, f.file_name, f.stored_file_name "
                                + "FROM teacher_lesson_homework_files f "
                                + "JOIN teacher_lesson_homeworks h ON h.id_homework = f.homework_id "
                                + "WHERE h.class_id = :classId ORDER BY f.id_hw_file ASC"
                ).setParameter("classId", classId).getResultList();
                for (Object o : rawHwFiles) hwFileRows.add((Object[]) o);
            } catch (Exception ignored) {
            }

            Map<Long, RowList> hwFilesByHwId = new HashMap<>();
            for (Object[] f : hwFileRows) {
                if (f[1] == null) continue;
                long hwId = ((Number) f[1]).longValue();
                long fId = ((Number) f[0]).longValue();
                String fStored = f[3] != null ? String.valueOf(f[3]) : "";
                RowMap fItem = new RowMap();
                fItem.put("id", fId);
                fItem.put("fileName", f[2] != null ? String.valueOf(f[2]) : "");
                fItem.put("hasFile", !fStored.isBlank());
                fItem.put("viewUrl", "/teacher/class-detail/homework-files/" + fId + "/view");
                hwFilesByHwId.computeIfAbsent(hwId, k -> new RowList()).add(fItem);
            }

            Map<Long, RowList> videosByLesson = new HashMap<>();
            Map<Long, RowList> docsByLesson = new HashMap<>();
            for (Object[] m : matRows) {
                if (m[1] == null) continue;
                long lId = ((Number) m[1]).longValue();
                long mId = ((Number) m[0]).longValue();
                String mType = m[2] != null ? String.valueOf(m[2]) : "DOCUMENT";
                String storedFile = m.length > 6 && m[6] != null ? String.valueOf(m[6]) : "";
                RowMap item = new RowMap();
                item.put("id", mId);
                item.put("materialType", mType);
                item.put("title", m[3] != null ? String.valueOf(m[3]) : "-");
                item.put("contentOrUrl", m[4] != null ? String.valueOf(m[4]) : "");
                item.put("fileName", m[5] != null ? String.valueOf(m[5]) : "");
                item.put("storedFileName", storedFile);
                item.put("hasFile", !storedFile.isBlank());
                item.put("viewUrl", "/teacher/class-detail/materials/" + mId + "/view");
                if ("VIDEO".equalsIgnoreCase(mType)) {
                    videosByLesson.computeIfAbsent(lId, k -> new RowList()).add(item);
                } else {
                    docsByLesson.computeIfAbsent(lId, k -> new RowList()).add(item);
                }
            }

            Map<Long, RowList> hwsByLesson = new HashMap<>();
            for (Object[] h : hwRows) {
                if (h[1] == null) continue;
                long lId = ((Number) h[1]).longValue();
                long hwId = ((Number) h[0]).longValue();
                String rawDue = h[4] != null ? String.valueOf(h[4]).trim() : "";
                String inputDue = rawDue.isBlank() ? "" : rawDue.replace(" ", "T");
                if (inputDue.length() > 16) inputDue = inputDue.substring(0, 16);
                RowMap item = new RowMap();
                item.put("id", hwId);
                item.put("title", h[2] != null ? String.valueOf(h[2]) : "-");
                item.put("description", h[3] != null ? String.valueOf(h[3]) : "");
                item.put("dueDate", !rawDue.isBlank() ? rawDue : "Không giới hạn");
                item.put("dueDateInput", inputDue);
                item.put("files", hwFilesByHwId.getOrDefault(hwId, new RowList()));
                hwsByLesson.computeIfAbsent(lId, k -> new RowList()).add(item);
            }

            try {
                List rawLessons = entityManager.createNativeQuery(
                        "SELECT id_lesson, lesson_order, title, summary, content "
                                + "FROM teacher_lessons "
                                + "WHERE class_id = :classId AND (:subjId = 0 OR subject_id = :subjId) "
                                + "ORDER BY lesson_order ASC, id_lesson ASC"
                ).setParameter("classId", classId).setParameter("subjId", effSubjectId).getResultList();

                for (Object raw : rawLessons) {
                    Object[] r = (Object[]) raw;
                    long lId = ((Number) r[0]).longValue();
                    int ord = r[1] != null ? ((Number) r[1]).intValue() : 1;
                    String title = r[2] != null ? String.valueOf(r[2]) : "-";
                    String summary = r[3] != null ? String.valueOf(r[3]) : "";
                    String content = r.length > 4 && r[4] != null ? String.valueOf(r[4]) : "";

                    RowList lVideos = videosByLesson.getOrDefault(lId, new RowList());
                    RowList lDocs = docsByLesson.getOrDefault(lId, new RowList());
                    RowList lHws = hwsByLesson.getOrDefault(lId, new RowList());

                    RowMap lesson = new RowMap();
                    lesson.put("id", lId);
                    lesson.put("lessonOrder", ord);
                    lesson.put("title", title);
                    lesson.put("summary", summary);
                    lesson.put("content", content);
                    lesson.put("videos", lVideos);
                    lesson.put("documents", lDocs);
                    lesson.put("homeworks", lHws);
                    lesson.put("videoCount", lVideos.size());
                    lesson.put("docCount", lDocs.size());
                    lesson.put("hwCount", lHws.size());
                    lesson.put("detailUrl", "/teacher/class-detail/lesson/" + lId + "?classId=" + classId + (subjectId != null ? "&subjectId=" + subjectId : ""));
                    lesson.put("editUrl", "/teacher/class-detail?classId=" + classId + (subjectId != null ? "&subjectId=" + subjectId : "") + "&view=lessons&editLessonId=" + lId);
                    lessons.add(lesson);

                    if (editLessonId != null && editLessonId.equals(lId)) {
                        editingLesson = lesson;
                    }

                    RowMap cItem = new RowMap();
                    cItem.put("kind", "LESSON");
                    cItem.put("sortOrder", ord);
                    cItem.put("seqId", lId);
                    cItem.put("badge", "Bài học #" + ord);
                    cItem.put("title", "Bài " + ord + ": " + title);
                    cItem.put("meta", !summary.isBlank() ? summary : "Bài giảng & tài liệu");
                    cItem.put("statusLabel", "Bài học");
                    cItem.put("lessonRef", lesson);
                    curriculumItems.add(cItem);
                }
            } catch (Exception ignored) {
            }

            try {
                List rawExams = entityManager.createNativeQuery(
                        "SELECT id_exam, title, exam_category, duration_minutes, due_date, approval_status, display_order "
                                + "FROM teacher_class_exams "
                                + "WHERE class_id = :classId AND (:subjId = 0 OR subject_id = :subjId) "
                                + "ORDER BY CASE WHEN display_order > 0 THEN display_order ELSE id_exam END ASC, id_exam ASC"
                ).setParameter("classId", classId).setParameter("subjId", effSubjectId).getResultList();

                for (Object raw : rawExams) {
                    Object[] r = (Object[]) raw;
                    long eId = ((Number) r[0]).longValue();
                    String cat = r[2] != null ? String.valueOf(r[2]) : "QUIZ_15M";
                    int dur = r[3] != null ? ((Number) r[3]).intValue() : 15;
                    String due = r[4] != null && !String.valueOf(r[4]).isBlank() ? String.valueOf(r[4]) : "-";
                    String status = r[5] != null ? String.valueOf(r[5]) : "DRAFT";
                    int dispOrder = r[6] != null ? ((Number) r[6]).intValue() : 0;
                    int effectiveOrder = dispOrder > 0 ? dispOrder : (int) eId;
                    boolean needsApproval = "MIDTERM".equals(cat) || "FINAL".equals(cat);

                    if ("QUIZ_15M".equals(cat)) {
                        maxQuiz15Order = Math.max(maxQuiz15Order, effectiveOrder);
                    } else if ("MIDTERM".equals(cat)) {
                        maxMidtermOrder = Math.max(maxMidtermOrder, effectiveOrder);
                    }

                    RowMap ex = new RowMap();
                    ex.put("id", eId);
                    ex.put("title", r[1] != null ? String.valueOf(r[1]) : "-");
                    ex.put("examCategory", cat);
                    ex.put("categoryLabel", categoryLabel(cat));
                    ex.put("durationMinutes", dur);
                    ex.put("dueDate", due);
                    ex.put("displayOrder", effectiveOrder);
                    ex.put("approvalStatus", status);
                    ex.put("approvalStatusLabel", approvalStatusLabel(cat, status));
                    ex.put("requiresAcademicApproval", needsApproval);
                    exams.add(ex);

                    boolean visibleInLessonList = !needsApproval
                            || "APPROVED".equalsIgnoreCase(status)
                            || "ACTIVE".equalsIgnoreCase(status);

                    if (visibleInLessonList) {
                        RowMap cItem = new RowMap();
                        cItem.put("kind", "EXAM");
                        cItem.put("sortOrder", effectiveOrder);
                        cItem.put("seqId", eId);
                        cItem.put("badge", categoryLabel(cat));
                        cItem.put("title", String.valueOf(ex.get("title")));
                        cItem.put("meta", "Thời lượng: " + dur + " phút · Hạn nộp: " + due);
                        cItem.put("statusLabel", approvalStatusLabel(cat, status));
                        cItem.put("examRef", ex);
                        curriculumItems.add(cItem);
                    }
                }
            } catch (Exception ignored) {
            }

            curriculumItems.sort(Comparator
                    .comparingInt((RowMap m) -> (Integer) m.getOrDefault("sortOrder", Integer.MAX_VALUE))
                    .thenComparingLong(m -> (Long) m.getOrDefault("seqId", 0L)));
        }

        String normalizedView = (view != null && !view.isBlank()) ? view.trim().toLowerCase(Locale.ROOT) : "lessons";
        String initialCategory = (examCategory != null && !examCategory.isBlank())
                ? examCategory.trim().toUpperCase(Locale.ROOT)
                : ("create-midterm".equals(normalizedView) ? "MIDTERM"
                : ("create-final".equals(normalizedView) ? "FINAL" : "QUIZ_15M"));

        RowMap cfgQuiz15 = resolveAcademicExamConfig(classId, subjectId, "QUIZ_15M");
        RowMap cfgMidterm = resolveAcademicExamConfig(classId, subjectId, "MIDTERM");
        RowMap cfgFinal = resolveAcademicExamConfig(classId, subjectId, "FINAL");

        int suggestedMidtermOrder = Math.max(nextLessonOrder, maxQuiz15Order) + 1;
        int suggestedFinalOrder = Math.max(suggestedMidtermOrder, maxMidtermOrder) + 1;

        List<Integer> draftSelectedIds = getSessionSelectedQuestionIds(session, classId, subjectId, initialCategory);
        List<String> draftMcqIds = new ArrayList<>();
        List<String> draftFillIds = new ArrayList<>();
        if (!draftSelectedIds.isEmpty()) {
            try {
                List qRows = entityManager.createNativeQuery(
                                "SELECT id_question, question_type FROM questions WHERE id_question IN (:ids) ORDER BY id_question ASC"
                        )
                        .setParameter("ids", draftSelectedIds)
                        .getResultList();
                for (Object raw : qRows) {
                    Object[] r = (Object[]) raw;
                    String idStr = String.valueOf(((Number) r[0]).intValue());
                    String qType = r[1] != null ? String.valueOf(r[1]).trim().toUpperCase(Locale.ROOT) : "MULTIPLE_CHOICE";
                    if ("FILL_BLANK".equals(qType)) {
                        draftFillIds.add(idStr);
                    } else {
                        draftMcqIds.add(idStr);
                    }
                }
            } catch (Exception ignored) {
            }
        }

        int reqMcqCount = maxMcqForCategory(initialCategory);
        int reqFillCount = maxFillForCategory(initialCategory);
        int selectedMcqCount = draftMcqIds.size();
        int selectedFillCount = draftFillIds.size();
        boolean missingQuestionsWarning = (selectedMcqCount < reqMcqCount) || (selectedFillCount < reqFillCount);
        boolean overLimitQuestionsWarning = (selectedMcqCount > reqMcqCount) || (selectedFillCount > reqFillCount);

        populateCommonModel(model, ctx, "assessments");
        model.addAttribute("activeClassId", classId);
        model.addAttribute("activeSubjectId", subjectId);
        model.addAttribute("activeView", normalizedView);
        model.addAttribute("initialExamCategory", initialCategory);
        model.addAttribute("nextLessonOrder", nextLessonOrder);
        model.addAttribute("maxQuiz15Order", maxQuiz15Order);
        model.addAttribute("maxMidtermOrder", maxMidtermOrder);
        model.addAttribute("suggestedMidtermOrder", suggestedMidtermOrder);
        model.addAttribute("suggestedFinalOrder", suggestedFinalOrder);
        model.addAttribute("cfgQuiz15", cfgQuiz15);
        model.addAttribute("cfgMidterm", cfgMidterm);
        model.addAttribute("cfgFinal", cfgFinal);
        model.addAttribute("editingLesson", editingLesson);
        model.addAttribute("classInfo", classInfo);
        model.addAttribute("students", students);
        model.addAttribute("studentScoresList", studentScoresList);
        model.addAttribute("lessons", lessons);
        model.addAttribute("exams", exams);
        model.addAttribute("curriculumItems", curriculumItems);
        model.addAttribute("draftSelectedQuestionIds", draftSelectedIds);
        model.addAttribute("draftMcqIdsCsv", String.join(",", draftMcqIds));
        model.addAttribute("draftFillIdsCsv", String.join(",", draftFillIds));
        model.addAttribute("selectedMcqCount", selectedMcqCount);
        model.addAttribute("selectedFillCount", selectedFillCount);
        model.addAttribute("reqMcqCount", reqMcqCount);
        model.addAttribute("reqFillCount", reqFillCount);
        model.addAttribute("missingQuestionsWarning", missingQuestionsWarning);
        model.addAttribute("overLimitQuestionsWarning", overLimitQuestionsWarning);

        return "teacher/class-detail";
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
                             HttpSession session,
                             Principal principal,
                             RedirectAttributes ra) {
        TeacherContext ctx = resolveTeacherContext(principal);

        String cat = resolveCategoryFromTitleOrParam(title, examCategory);
        RowMap academicCfg = resolveAcademicExamConfig(classId, subjectId, cat);

        int resolvedDuration = "QUIZ_15M".equals(cat)
                ? 15
                : (durationMinutes != null && durationMinutes > 0
                ? durationMinutes
                : (Integer) academicCfg.getOrDefault("durationMinutes", defaultDuration(cat)));

        String resolvedDueDate = (dueDate != null && !dueDate.isBlank())
                ? dueDate.replace('T', ' ').trim()
                : String.valueOf(academicCfg.getOrDefault("scheduleRaw", ""));

        int resolvedOrder = (displayOrder != null && displayOrder > 0)
                ? displayOrder
                : nextSequenceOrder(classId, subjectId);

        int maxQuiz15 = maxOrderByCategory(classId, subjectId, "QUIZ_15M");
        int maxMidterm = maxOrderByCategory(classId, subjectId, "MIDTERM");

        if ("MIDTERM".equals(cat) && maxQuiz15 > 0 && resolvedOrder <= maxQuiz15) {
            ra.addFlashAttribute(
                    "flashError",
                    "Thứ tự bài kiểm tra Giữa kỳ (" + resolvedOrder + ") phải lớn hơn thứ tự bài kiểm tra 15 phút (hiện tại tối đa " + maxQuiz15 + ")."
            );
            return redirectDetail(classId, subjectId, "create-midterm", "MIDTERM");
        }

        if ("FINAL".equals(cat)) {
            if (maxMidterm > 0 && resolvedOrder <= maxMidterm) {
                ra.addFlashAttribute(
                        "flashError",
                        "Thứ tự bài kiểm tra Cuối kỳ (" + resolvedOrder + ") phải lớn hơn thứ tự bài kiểm tra Giữa kỳ (hiện tại tối đa " + maxMidterm + ")."
                );
                return redirectDetail(classId, subjectId, "create-final", "FINAL");
            }
            if (maxQuiz15 > 0 && resolvedOrder <= maxQuiz15) {
                ra.addFlashAttribute(
                        "flashError",
                        "Thứ tự bài kiểm tra Cuối kỳ (" + resolvedOrder + ") phải lớn hơn thứ tự bài kiểm tra 15 phút (hiện tại tối đa " + maxQuiz15 + ")."
                );
                return redirectDetail(classId, subjectId, "create-final", "FINAL");
            }
        }

        List<String> mcqList = parseCsvIds(mcqQuestionIds);
        List<String> fillList = parseCsvIds(fillQuestionIds);

        if ("QUIZ_15M".equals(cat)) {
            if (mcqList.size() > 10) {
                ra.addFlashAttribute(
                        "flashError",
                        "Bài kiểm tra 15 phút chỉ được chọn tối đa 10 câu trắc nghiệm (hiện đã chọn " + mcqList.size() + " câu)."
                );
                return redirectDetail(classId, subjectId, "create-quiz15", "QUIZ_15M");
            }
            if (mcqList.size() != 10) {
                ra.addFlashAttribute(
                        "flashError",
                        "Thiếu câu hỏi: bài kiểm tra 15 phút yêu cầu đủ 10 câu trắc nghiệm (hiện mới có " + mcqList.size() + "/10 câu)."
                );
                return redirectDetail(classId, subjectId, "create-quiz15", "QUIZ_15M");
            }
            fillList = Collections.emptyList();
        } else if ("MIDTERM".equals(cat)) {
            if (mcqList.size() > 20 || fillList.size() > 20) {
                ra.addFlashAttribute(
                        "flashError",
                        "Bài kiểm tra Giữa kỳ chỉ được chọn tối đa 20 câu trắc nghiệm và 20 câu điền đáp án (hiện có "
                                + mcqList.size() + " trắc nghiệm, " + fillList.size() + " điền đáp án)."
                );
                return redirectDetail(classId, subjectId, "create-midterm", "MIDTERM");
            }
            if (mcqList.size() != 20 || fillList.size() != 20) {
                ra.addFlashAttribute(
                        "flashError",
                        "Thiếu câu hỏi: bài kiểm tra Giữa kỳ yêu cầu 20 câu trắc nghiệm và 20 câu điền đáp án (hiện có "
                                + mcqList.size() + " trắc nghiệm, " + fillList.size() + " điền đáp án)."
                );
                return redirectDetail(classId, subjectId, "create-midterm", "MIDTERM");
            }
        } else if ("FINAL".equals(cat)) {
            if (mcqList.size() > 20 || fillList.size() > 40) {
                ra.addFlashAttribute(
                        "flashError",
                        "Bài kiểm tra Cuối kỳ chỉ được chọn tối đa 20 câu trắc nghiệm và 40 câu điền đáp án (hiện có "
                                + mcqList.size() + " trắc nghiệm, " + fillList.size() + " điền đáp án)."
                );
                return redirectDetail(classId, subjectId, "create-final", "FINAL");
            }
            if (mcqList.size() != 20 || fillList.size() != 40) {
                ra.addFlashAttribute(
                        "flashError",
                        "Thiếu câu hỏi: bài kiểm tra Cuối kỳ yêu cầu 20 câu trắc nghiệm và 40 câu điền đáp án (hiện có "
                                + mcqList.size() + " trắc nghiệm, " + fillList.size() + " điền đáp án)."
                );
                return redirectDetail(classId, subjectId, "create-final", "FINAL");
            }
        }

        boolean needsApproval = "MIDTERM".equals(cat) || "FINAL".equals(cat);
        String initialStatus = needsApproval ? "PENDING_ACADEMIC" : "ACTIVE";

        String subjectName = findSubjectNameById(subjectId);
        String finalTitle = (title != null && !title.isBlank())
                ? title.trim()
                : (categoryLabel(cat) + (!"-".equals(subjectName) ? " - " + subjectName : ""));

        try {
            entityManager.createNativeQuery(
                            "INSERT INTO teacher_class_exams ("
                                    + "teacher_id, class_id, subject_id, title, exam_category, duration_minutes, "
                                    + "due_date, notes, display_order, approval_status, mcq_question_ids, fill_question_ids) "
                                    + "VALUES (:tId, :cId, :sId, :title, :cat, :dur, :due, :notes, :ord, :status, :mcqIds, :fillIds)"
                    )
                    .setParameter("tId", ctx.teacherId != null ? ctx.teacherId : 0)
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

            if (needsApproval) {
                ra.addFlashAttribute(
                        "flashSuccess",
                        "Đã gửi yêu cầu duyệt " + categoryLabel(cat).toLowerCase(Locale.ROOT)
                                + " tới Academic. Bài sẽ hiển thị vào danh sách bài học sau khi được duyệt."
                );
            } else {
                ra.addFlashAttribute("flashSuccess", "Đã lưu bài kiểm tra 15 phút (10 câu trắc nghiệm).");
            }
        } catch (Exception ex) {
            ra.addFlashAttribute("flashError", "Không thể lưu bài kiểm tra: " + ex.getMessage());
        }
        return redirectDetail(classId, subjectId, "lessons", cat);
    }

    private String resolveCategoryFromTitleOrParam(String title, String examCategory) {
        if (title != null && !title.isBlank()) {
            String lower = title.trim().toLowerCase(Locale.ROOT);
            if (lower.contains("cuối kỳ") || lower.contains("cuoi ky") || lower.contains("final")) {
                return "FINAL";
            }
            if (lower.contains("giữa kỳ") || lower.contains("giua ky") || lower.contains("midterm")) {
                return "MIDTERM";
            }
            if (lower.contains("15 phút") || lower.contains("15 phut") || lower.contains("quiz")) {
                return "QUIZ_15M";
            }
        }
        if (examCategory != null && !examCategory.isBlank()) {
            String up = examCategory.trim().toUpperCase(Locale.ROOT);
            if ("MIDTERM".equals(up) || "FINAL".equals(up) || "QUIZ_15M".equals(up)) {
                return up;
            }
        }
        return "QUIZ_15M";
    }

    private int maxOrderByCategory(Integer classId, Integer subjectId, String category) {
        if (classId == null) return 0;
        int effSubj = subjectId != null ? subjectId : 0;
        try {
            Object res = entityManager.createNativeQuery(
                            "SELECT COALESCE(MAX(CASE WHEN display_order > 0 THEN display_order ELSE id_exam END), 0) "
                                    + "FROM teacher_class_exams "
                                    + "WHERE class_id = :cId AND (:sId = 0 OR subject_id = :sId) AND exam_category = :cat"
                    )
                    .setParameter("cId", classId)
                    .setParameter("sId", effSubj)
                    .setParameter("cat", category)
                    .getSingleResult();
            return res != null ? ((Number) res).intValue() : 0;
        } catch (Exception ignored) {
            return 0;
        }
    }

    private List<String> parseCsvIds(String rawCsv) {
        List<String> result = new ArrayList<>();
        if (rawCsv == null || rawCsv.isBlank()) {
            return result;
        }
        Set<String> seen = new HashSet<>();
        for (String token : rawCsv.split(",")) {
            String trimmed = token.trim();
            if (!trimmed.isEmpty() && seen.add(trimmed)) {
                result.add(trimmed);
            }
        }
        return result;
    }

    @GetMapping("/class-detail/lesson/{lessonId}")
    public String lessonDetail(@PathVariable("lessonId") Long lessonId,
                               @RequestParam(value = "classId", required = false) Integer classId,
                               @RequestParam(value = "subjectId", required = false) Integer subjectId,
                               Model model,
                               Principal principal) {
        TeacherContext ctx = resolveTeacherContext(principal);

        RowMap lesson = new RowMap();
        Integer resolvedClassId = classId;
        Integer resolvedSubjectId = subjectId;

        try {
            List rows = entityManager.createNativeQuery(
                            "SELECT id_lesson, class_id, subject_id, lesson_order, title, summary, content "
                                    + "FROM teacher_lessons WHERE id_lesson = :lId"
                    )
                    .setParameter("lId", lessonId)
                    .getResultList();
            if (rows != null && !rows.isEmpty()) {
                Object[] r = (Object[]) rows.get(0);
                if (resolvedClassId == null && r[1] != null) resolvedClassId = ((Number) r[1]).intValue();
                if (resolvedSubjectId == null && r[2] != null) resolvedSubjectId = ((Number) r[2]).intValue();
                int ord = r[3] != null ? ((Number) r[3]).intValue() : 1;
                lesson.put("id", ((Number) r[0]).longValue());
                lesson.put("lessonOrder", ord);
                lesson.put("title", r[4] != null ? String.valueOf(r[4]) : "-");
                lesson.put("fullTitle", "Bài " + ord + ": " + (r[4] != null ? String.valueOf(r[4]) : "-"));
                lesson.put("summary", r[5] != null ? String.valueOf(r[5]) : "");
                lesson.put("content", r[6] != null ? String.valueOf(r[6]) : "");
            }
        } catch (Exception ignored) {
        }

        if (lesson.isEmpty()) {
            return "redirect:/teacher/assessments";
        }

        RowList videos = new RowList();
        RowList documents = new RowList();
        try {
            List rawMats = entityManager.createNativeQuery(
                            "SELECT id_material, material_type, title, content_or_url, file_name, stored_file_name "
                                    + "FROM teacher_lesson_materials WHERE lesson_id = :lId ORDER BY id_material ASC"
                    )
                    .setParameter("lId", lessonId)
                    .getResultList();
            for (Object raw : rawMats) {
                Object[] m = (Object[]) raw;
                long mId = ((Number) m[0]).longValue();
                String type = m[1] != null ? String.valueOf(m[1]) : "DOCUMENT";
                String stored = m[5] != null ? String.valueOf(m[5]) : "";
                RowMap item = new RowMap();
                item.put("id", mId);
                item.put("materialType", type);
                item.put("title", m[2] != null ? String.valueOf(m[2]) : "-");
                item.put("contentOrUrl", m[3] != null ? String.valueOf(m[3]) : "");
                item.put("fileName", m[4] != null ? String.valueOf(m[4]) : "");
                item.put("hasFile", !stored.isBlank());
                item.put("viewUrl", "/teacher/class-detail/materials/" + mId + "/view");
                if ("VIDEO".equalsIgnoreCase(type)) {
                    videos.add(item);
                } else {
                    documents.add(item);
                }
            }
        } catch (Exception ignored) {
        }

        RowList homeworks = new RowList();
        try {
            List rawHws = entityManager.createNativeQuery(
                            "SELECT id_homework, title, description, due_date "
                                    + "FROM teacher_lesson_homeworks WHERE lesson_id = :lId ORDER BY id_homework ASC"
                    )
                    .setParameter("lId", lessonId)
                    .getResultList();
            for (Object raw : rawHws) {
                Object[] h = (Object[]) raw;
                long hwId = ((Number) h[0]).longValue();
                RowList hwFiles = new RowList();
                try {
                    List rawFiles = entityManager.createNativeQuery(
                                    "SELECT id_hw_file, file_name, stored_file_name "
                                            + "FROM teacher_lesson_homework_files WHERE homework_id = :hwId ORDER BY id_hw_file ASC"
                            )
                            .setParameter("hwId", hwId)
                            .getResultList();
                    for (Object fRaw : rawFiles) {
                        Object[] fm = (Object[]) fRaw;
                        long fId = ((Number) fm[0]).longValue();
                        String fStored = fm[2] != null ? String.valueOf(fm[2]) : "";
                        RowMap fItem = new RowMap();
                        fItem.put("id", fId);
                        fItem.put("fileName", fm[1] != null ? String.valueOf(fm[1]) : "");
                        fItem.put("hasFile", !fStored.isBlank());
                        fItem.put("viewUrl", "/teacher/class-detail/homework-files/" + fId + "/view");
                        hwFiles.add(fItem);
                    }
                } catch (Exception ignored) {
                }

                RowMap item = new RowMap();
                item.put("id", hwId);
                item.put("title", h[1] != null ? String.valueOf(h[1]) : "-");
                item.put("description", h[2] != null ? String.valueOf(h[2]) : "");
                item.put("dueDate", h[3] != null && !String.valueOf(h[3]).isBlank() ? String.valueOf(h[3]) : "Không giới hạn");
                item.put("files", hwFiles);
                homeworks.add(item);
            }
        } catch (Exception ignored) {
        }

        RowList students = loadStudentsByClassId(resolvedClassId);

        Map<String, Object[]> subByKey = new HashMap<>();
        try {
            List rawSubs = entityManager.createNativeQuery(
                            "SELECT id_submission, homework_id, student_id, submission_note, file_name, stored_file_name, score, feedback, submitted_at "
                                    + "FROM teacher_homework_submissions WHERE lesson_id = :lId"
                    )
                    .setParameter("lId", lessonId)
                    .getResultList();
            for (Object raw : rawSubs) {
                Object[] s = (Object[]) raw;
                String key = s[1] + "_" + s[2];
                subByKey.put(key, s);
            }
        } catch (Exception ignored) {
        }

        RowList homeworkGroups = new RowList();
        for (RowMap hw : homeworks) {
            Long hwId = (Long) hw.get("id");
            RowList studentSubmissions = new RowList();
            int submittedCount = 0;

            for (RowMap stu : students) {
                Integer stuId = (Integer) stu.get("studentId");
                Object[] sub = subByKey.get(hwId + "_" + stuId);

                Long subId = sub != null && sub[0] != null ? ((Number) sub[0]).longValue() : null;
                String note = sub != null && sub[3] != null ? String.valueOf(sub[3]) : "";
                String fileName = sub != null && sub[4] != null ? String.valueOf(sub[4]) : "";
                String storedFile = sub != null && sub[5] != null ? String.valueOf(sub[5]) : "";
                Double scoreVal = sub != null && sub[6] != null ? ((Number) sub[6]).doubleValue() : null;
                String feedback = sub != null && sub[7] != null ? String.valueOf(sub[7]) : "";
                String submittedAt = sub != null && sub[8] != null ? String.valueOf(sub[8]) : "";

                boolean hasSubmitted = sub != null && (!fileName.isBlank() || !note.isBlank() || !submittedAt.isBlank());
                if (hasSubmitted) {
                    submittedCount++;
                }

                RowMap row = new RowMap();
                row.put("submissionId", subId);
                row.put("studentId", stuId);
                row.put("username", stu.get("username"));
                row.put("fullName", stu.get("fullName"));
                row.put("email", stu.get("email"));
                row.put("hasSubmitted", hasSubmitted);
                row.put("submissionStatus", hasSubmitted ? "Đã nộp bài" : "Chưa nộp");
                row.put("fileName", !fileName.isBlank() ? fileName : "Chưa có tệp");
                row.put("hasFile", !storedFile.isBlank());
                row.put("viewUrl", subId != null ? "/teacher/class-detail/submissions/" + subId + "/view" : "");
                row.put("submissionNote", note);
                row.put("score", scoreVal != null ? formatScore(scoreVal) : "");
                row.put("feedback", feedback);
                row.put("submittedAt", !submittedAt.isBlank() ? submittedAt : "-");
                studentSubmissions.add(row);
            }

            RowMap group = new RowMap();
            group.put("homework", hw);
            group.put("submittedCount", submittedCount);
            group.put("totalStudents", students.size());
            group.put("submissions", studentSubmissions);
            homeworkGroups.add(group);
        }

        RowMap classInfo = buildClassInfo(ctx, resolvedClassId, resolvedSubjectId);
        classInfo.put("studentCount", students.size());

        String backToClassDetailUrl = "/teacher/class-detail?classId=" + resolvedClassId
                + (resolvedSubjectId != null ? "&subjectId=" + resolvedSubjectId : "")
                + "&view=lessons";

        populateCommonModel(model, ctx, "assessments");
        model.addAttribute("activeClassId", resolvedClassId);
        model.addAttribute("activeSubjectId", resolvedSubjectId);
        model.addAttribute("classInfo", classInfo);
        model.addAttribute("lesson", lesson);
        model.addAttribute("videos", videos);
        model.addAttribute("documents", documents);
        model.addAttribute("homeworks", homeworks);
        model.addAttribute("homeworkGroups", homeworkGroups);
        model.addAttribute("backToClassDetailUrl", backToClassDetailUrl);

        return "teacher/lesson-detail";
    }

    @PostMapping("/class-detail/lessons")
    @Transactional
    public String createLesson(@RequestParam("classId") Integer classId,
                               @RequestParam(value = "subjectId", required = false) Integer subjectId,
                               @RequestParam("title") String title,
                               @RequestParam(value = "lessonOrder", required = false) Integer lessonOrder,
                               @RequestParam(value = "summary", required = false) String summary,
                               @RequestParam(value = "content", required = false) String content,
                               @RequestParam(value = "videoTitles", required = false) List<String> videoTitles,
                               @RequestParam(value = "videoUrls", required = false) List<String> videoUrls,
                               @RequestParam(value = "docNotes", required = false) List<String> docNotes,
                               @RequestParam(value = "docFileCounts", required = false) List<Integer> docFileCounts,
                               @RequestParam(value = "docFiles", required = false) List<MultipartFile> docFiles,
                               @RequestParam(value = "hwTitles", required = false) List<String> hwTitles,
                               @RequestParam(value = "hwDueDates", required = false) List<String> hwDueDates,
                               @RequestParam(value = "hwDescriptions", required = false) List<String> hwDescriptions,
                               @RequestParam(value = "hwFileCounts", required = false) List<Integer> hwFileCounts,
                               @RequestParam(value = "hwFiles", required = false) List<MultipartFile> hwFiles,
                               Principal principal,
                               RedirectAttributes ra) {
        TeacherContext ctx = resolveTeacherContext(principal);

        List<String> validVideos = new ArrayList<>();
        List<String> validVideoTitles = new ArrayList<>();
        int vSize = Math.max(videoTitles != null ? videoTitles.size() : 0, videoUrls != null ? videoUrls.size() : 0);
        for (int i = 0; i < vSize; i++) {
            String vTitle = (videoTitles != null && i < videoTitles.size() && videoTitles.get(i) != null)
                    ? videoTitles.get(i).trim() : "";
            String vUrl = (videoUrls != null && i < videoUrls.size() && videoUrls.get(i) != null)
                    ? videoUrls.get(i).trim() : "";
            if (!vTitle.isBlank() || !vUrl.isBlank()) {
                validVideoTitles.add(!vTitle.isBlank() ? vTitle : vUrl);
                validVideos.add(vUrl);
            }
        }

        List<MultipartFile> allDocFiles = docFiles != null ? docFiles : Collections.emptyList();
        int docCountGroups = Math.max(docFileCounts != null ? docFileCounts.size() : 0, docNotes != null ? docNotes.size() : 0);
        int totalSavedDocs = 0;
        int docFileCursor = 0;
        for (int g = 0; g < docCountGroups; g++) {
            int fCnt = (docFileCounts != null && g < docFileCounts.size() && docFileCounts.get(g) != null)
                    ? Math.max(0, docFileCounts.get(g)) : 0;
            String note = (docNotes != null && g < docNotes.size() && docNotes.get(g) != null)
                    ? docNotes.get(g).trim() : "";
            int addedInGroup = 0;
            for (int k = 0; k < fCnt && docFileCursor < allDocFiles.size(); k++, docFileCursor++) {
                MultipartFile mf = allDocFiles.get(docFileCursor);
                if (mf != null && !mf.isEmpty()) {
                    totalSavedDocs++;
                    addedInGroup++;
                }
            }
            if (addedInGroup == 0 && !note.isBlank()) {
                totalSavedDocs++;
            }
        }

        List<MultipartFile> allHwFiles = hwFiles != null ? hwFiles : Collections.emptyList();
        int hwCountGroups = Math.max(
                hwTitles != null ? hwTitles.size() : 0,
                Math.max(hwDescriptions != null ? hwDescriptions.size() : 0, hwFileCounts != null ? hwFileCounts.size() : 0)
        );
        int totalSavedHws = 0;
        int hwFileProbeCursor = 0;
        for (int h = 0; h < hwCountGroups; h++) {
            String hTitle = (hwTitles != null && h < hwTitles.size() && hwTitles.get(h) != null)
                    ? hwTitles.get(h).trim() : "";
            String hDesc = (hwDescriptions != null && h < hwDescriptions.size() && hwDescriptions.get(h) != null)
                    ? hwDescriptions.get(h).trim() : "";
            int fCnt = (hwFileCounts != null && h < hwFileCounts.size() && hwFileCounts.get(h) != null)
                    ? Math.max(0, hwFileCounts.get(h)) : 0;
            int validFilesInHw = 0;
            for (int k = 0; k < fCnt && hwFileProbeCursor < allHwFiles.size(); k++, hwFileProbeCursor++) {
                MultipartFile mf = allHwFiles.get(hwFileProbeCursor);
                if (mf != null && !mf.isEmpty()) {
                    validFilesInHw++;
                }
            }
            if (!hTitle.isBlank() || !hDesc.isBlank() || validFilesInHw > 0) {
                totalSavedHws++;
            }
        }

        if (totalSavedHws == 0) {
            ra.addFlashAttribute("flashError", "Mỗi bài học bắt buộc phải có ít nhất 1 bài tập về nhà.");
            return redirectDetail(classId, subjectId, "lessons", null);
        }
        if (validVideos.isEmpty() && totalSavedDocs == 0) {
            ra.addFlashAttribute("flashError", "Mỗi bài học phải có ít nhất 1 trong 2: video bài học hoặc tài liệu bài học.");
            return redirectDetail(classId, subjectId, "lessons", null);
        }

        int resolvedOrder = (lessonOrder != null && lessonOrder > 0)
                ? lessonOrder
                : nextSequenceOrder(classId, subjectId);

        try {
            entityManager.createNativeQuery(
                            "INSERT INTO teacher_lessons (teacher_id, class_id, subject_id, lesson_order, title, summary, content) "
                                    + "VALUES (:tId, :cId, :sId, :ord, :title, :summary, :content)"
                    )
                    .setParameter("tId", ctx.teacherId != null ? ctx.teacherId : 0)
                    .setParameter("cId", classId)
                    .setParameter("sId", subjectId != null ? subjectId : 0)
                    .setParameter("ord", resolvedOrder)
                    .setParameter("title", title.trim())
                    .setParameter("summary", summary != null ? summary.trim() : "")
                    .setParameter("content", content != null ? content.trim() : "")
                    .executeUpdate();

            Object idObj = entityManager.createNativeQuery("SELECT LAST_INSERT_ID()").getSingleResult();
            long lessonId = ((Number) idObj).longValue();

            saveLessonAttachments(lessonId, classId, subjectId,
                    validVideoTitles, validVideos,
                    docNotes, docFileCounts, allDocFiles,
                    hwTitles, hwDueDates, hwDescriptions, hwFileCounts, allHwFiles);

            ra.addFlashAttribute("flashSuccess", "Đã tạo bài học và lưu video, tài liệu, bài tập theo thứ tự đăng tải.");
        } catch (Exception ex) {
            ra.addFlashAttribute("flashError", "Không thể tạo bài học: " + ex.getMessage());
        }
        return redirectDetail(classId, subjectId, "lessons", null);
    }

    @PostMapping("/class-detail/lessons/{lessonId}/update")
    @Transactional
    public String updateLesson(@PathVariable("lessonId") Long lessonId,
                               @RequestParam("classId") Integer classId,
                               @RequestParam(value = "subjectId", required = false) Integer subjectId,
                               @RequestParam("title") String title,
                               @RequestParam(value = "lessonOrder", required = false) Integer lessonOrder,
                               @RequestParam(value = "summary", required = false) String summary,
                               @RequestParam(value = "content", required = false) String content,
                               @RequestParam(value = "keepMaterialIds", required = false) List<Long> keepMaterialIds,
                               @RequestParam(value = "keepHomeworkIds", required = false) List<Long> keepHomeworkIds,
                               @RequestParam(value = "videoTitles", required = false) List<String> videoTitles,
                               @RequestParam(value = "videoUrls", required = false) List<String> videoUrls,
                               @RequestParam(value = "docNotes", required = false) List<String> docNotes,
                               @RequestParam(value = "docFileCounts", required = false) List<Integer> docFileCounts,
                               @RequestParam(value = "docFiles", required = false) List<MultipartFile> docFiles,
                               @RequestParam(value = "hwTitles", required = false) List<String> hwTitles,
                               @RequestParam(value = "hwDueDates", required = false) List<String> hwDueDates,
                               @RequestParam(value = "hwDescriptions", required = false) List<String> hwDescriptions,
                               @RequestParam(value = "hwFileCounts", required = false) List<Integer> hwFileCounts,
                               @RequestParam(value = "hwFiles", required = false) List<MultipartFile> hwFiles,
                               RedirectAttributes ra) {
        try {
            entityManager.createNativeQuery(
                            "UPDATE teacher_lessons "
                                    + "SET title = :title, lesson_order = :ord, summary = :summary, content = :content "
                                    + "WHERE id_lesson = :lId"
                    )
                    .setParameter("title", title.trim())
                    .setParameter("ord", lessonOrder != null && lessonOrder > 0 ? lessonOrder : 1)
                    .setParameter("summary", summary != null ? summary.trim() : "")
                    .setParameter("content", content != null ? content.trim() : "")
                    .setParameter("lId", lessonId)
                    .executeUpdate();

            if (keepMaterialIds == null || keepMaterialIds.isEmpty()) {
                entityManager.createNativeQuery("DELETE FROM teacher_lesson_materials WHERE lesson_id = :lId")
                        .setParameter("lId", lessonId).executeUpdate();
            } else {
                entityManager.createNativeQuery(
                                "DELETE FROM teacher_lesson_materials WHERE lesson_id = :lId AND id_material NOT IN (:keepIds)"
                        )
                        .setParameter("lId", lessonId)
                        .setParameter("keepIds", keepMaterialIds)
                        .executeUpdate();
            }

            if (keepHomeworkIds == null || keepHomeworkIds.isEmpty()) {
                entityManager.createNativeQuery(
                                "DELETE FROM teacher_homework_submissions WHERE homework_id IN ("
                                        + "SELECT id_homework FROM teacher_lesson_homeworks WHERE lesson_id = :lId)"
                        )
                        .setParameter("lId", lessonId).executeUpdate();
                entityManager.createNativeQuery(
                                "DELETE FROM teacher_lesson_homework_files WHERE homework_id IN ("
                                        + "SELECT id_homework FROM teacher_lesson_homeworks WHERE lesson_id = :lId)"
                        )
                        .setParameter("lId", lessonId).executeUpdate();
                entityManager.createNativeQuery("DELETE FROM teacher_lesson_homeworks WHERE lesson_id = :lId")
                        .setParameter("lId", lessonId).executeUpdate();
            } else {
                entityManager.createNativeQuery(
                                "DELETE FROM teacher_homework_submissions WHERE lesson_id = :lId AND homework_id NOT IN (:keepHwIds)"
                        )
                        .setParameter("lId", lessonId)
                        .setParameter("keepHwIds", keepHomeworkIds)
                        .executeUpdate();
                entityManager.createNativeQuery(
                                "DELETE FROM teacher_lesson_homework_files WHERE homework_id IN ("
                                        + "SELECT id_homework FROM teacher_lesson_homeworks WHERE lesson_id = :lId AND id_homework NOT IN (:keepHwIds))"
                        )
                        .setParameter("lId", lessonId)
                        .setParameter("keepHwIds", keepHomeworkIds)
                        .executeUpdate();
                entityManager.createNativeQuery(
                                "DELETE FROM teacher_lesson_homeworks WHERE lesson_id = :lId AND id_homework NOT IN (:keepHwIds)"
                        )
                        .setParameter("lId", lessonId)
                        .setParameter("keepHwIds", keepHomeworkIds)
                        .executeUpdate();
            }

            List<String> validVideos = new ArrayList<>();
            List<String> validVideoTitles = new ArrayList<>();
            int vSize = Math.max(videoTitles != null ? videoTitles.size() : 0, videoUrls != null ? videoUrls.size() : 0);
            for (int i = 0; i < vSize; i++) {
                String vTitle = (videoTitles != null && i < videoTitles.size() && videoTitles.get(i) != null)
                        ? videoTitles.get(i).trim() : "";
                String vUrl = (videoUrls != null && i < videoUrls.size() && videoUrls.get(i) != null)
                        ? videoUrls.get(i).trim() : "";
                if (!vTitle.isBlank() || !vUrl.isBlank()) {
                    validVideoTitles.add(!vTitle.isBlank() ? vTitle : vUrl);
                    validVideos.add(vUrl);
                }
            }

            List<MultipartFile> allDocFiles = docFiles != null ? docFiles : Collections.emptyList();
            List<MultipartFile> allHwFiles = hwFiles != null ? hwFiles : Collections.emptyList();

            saveLessonAttachments(lessonId, classId, subjectId,
                    validVideoTitles, validVideos,
                    docNotes, docFileCounts, allDocFiles,
                    hwTitles, hwDueDates, hwDescriptions, hwFileCounts, allHwFiles);

            long remainingHws = ((Number) entityManager.createNativeQuery(
                    "SELECT COUNT(*) FROM teacher_lesson_homeworks WHERE lesson_id = :lId"
            ).setParameter("lId", lessonId).getSingleResult()).longValue();
            long remainingMats = ((Number) entityManager.createNativeQuery(
                    "SELECT COUNT(*) FROM teacher_lesson_materials WHERE lesson_id = :lId"
            ).setParameter("lId", lessonId).getSingleResult()).longValue();

            if (remainingHws == 0) {
                throw new IllegalStateException("Mỗi bài học bắt buộc phải có ít nhất 1 bài tập về nhà.");
            }
            if (remainingMats == 0) {
                throw new IllegalStateException("Mỗi bài học phải có ít nhất 1 trong 2: video bài học hoặc tài liệu bài học.");
            }

            ra.addFlashAttribute("flashSuccess", "Đã cập nhật đầy đủ thông tin, tệp và nội dung bài học.");
        } catch (Exception ex) {
            ra.addFlashAttribute("flashError", "Không thể cập nhật bài học: " + ex.getMessage());
        }
        return redirectDetail(classId, subjectId, "lessons", null);
    }

    private void saveLessonAttachments(long lessonId,
                                       Integer classId,
                                       Integer subjectId,
                                       List<String> validVideoTitles,
                                       List<String> validVideos,
                                       List<String> docNotes,
                                       List<Integer> docFileCounts,
                                       List<MultipartFile> allDocFiles,
                                       List<String> hwTitles,
                                       List<String> hwDueDates,
                                       List<String> hwDescriptions,
                                       List<Integer> hwFileCounts,
                                       List<MultipartFile> allHwFiles) throws Exception {
        for (int i = 0; i < validVideos.size(); i++) {
            entityManager.createNativeQuery(
                            "INSERT INTO teacher_lesson_materials (lesson_id, material_type, title, content_or_url, file_name, stored_file_name) "
                                    + "VALUES (:lId, 'VIDEO', :title, :url, '', '')"
                    )
                    .setParameter("lId", lessonId)
                    .setParameter("title", validVideoTitles.get(i))
                    .setParameter("url", validVideos.get(i))
                    .executeUpdate();
        }

        Path uploadDir = getUploadDirectory();
        int docCountGroups = Math.max(docFileCounts != null ? docFileCounts.size() : 0, docNotes != null ? docNotes.size() : 0);
        int docFileCursor = 0;
        for (int g = 0; g < docCountGroups; g++) {
            int fCnt = (docFileCounts != null && g < docFileCounts.size() && docFileCounts.get(g) != null)
                    ? Math.max(0, docFileCounts.get(g)) : 0;
            String note = (docNotes != null && g < docNotes.size() && docNotes.get(g) != null)
                    ? docNotes.get(g).trim() : "";

            List<MultipartFile> groupFiles = new ArrayList<>();
            for (int k = 0; k < fCnt && docFileCursor < allDocFiles.size(); k++, docFileCursor++) {
                MultipartFile mf = allDocFiles.get(docFileCursor);
                if (mf != null && !mf.isEmpty()) {
                    groupFiles.add(mf);
                }
            }

            if (!groupFiles.isEmpty()) {
                for (MultipartFile mf : groupFiles) {
                    String orig = mf.getOriginalFilename() != null
                            ? Paths.get(mf.getOriginalFilename()).getFileName().toString()
                            : "document";
                    String storedFileName = UUID.randomUUID() + "_" + orig;
                    Files.copy(mf.getInputStream(), uploadDir.resolve(storedFileName), StandardCopyOption.REPLACE_EXISTING);

                    entityManager.createNativeQuery(
                                    "INSERT INTO teacher_lesson_materials (lesson_id, material_type, title, content_or_url, file_name, stored_file_name) "
                                            + "VALUES (:lId, 'DOCUMENT', :title, :note, :fileName, :storedFileName)"
                            )
                            .setParameter("lId", lessonId)
                            .setParameter("title", orig)
                            .setParameter("note", note)
                            .setParameter("fileName", orig)
                            .setParameter("storedFileName", storedFileName)
                            .executeUpdate();
                }
            } else if (!note.isBlank()) {
                entityManager.createNativeQuery(
                                "INSERT INTO teacher_lesson_materials (lesson_id, material_type, title, content_or_url, file_name, stored_file_name) "
                                        + "VALUES (:lId, 'DOCUMENT', :title, :note, '', '')"
                        )
                        .setParameter("lId", lessonId)
                        .setParameter("title", note)
                        .setParameter("note", note)
                        .executeUpdate();
            }
        }

        int hwCountGroups = Math.max(
                hwTitles != null ? hwTitles.size() : 0,
                Math.max(hwDescriptions != null ? hwDescriptions.size() : 0, hwFileCounts != null ? hwFileCounts.size() : 0)
        );
        int hwFileCursor = 0;
        for (int h = 0; h < hwCountGroups; h++) {
            String hTitle = (hwTitles != null && h < hwTitles.size() && hwTitles.get(h) != null)
                    ? hwTitles.get(h).trim() : "";
            String hDue = (hwDueDates != null && h < hwDueDates.size() && hwDueDates.get(h) != null)
                    ? hwDueDates.get(h).replace('T', ' ').trim() : "";
            String hDesc = (hwDescriptions != null && h < hwDescriptions.size() && hwDescriptions.get(h) != null)
                    ? hwDescriptions.get(h).trim() : "";
            int fCnt = (hwFileCounts != null && h < hwFileCounts.size() && hwFileCounts.get(h) != null)
                    ? Math.max(0, hwFileCounts.get(h)) : 0;

            List<MultipartFile> groupFiles = new ArrayList<>();
            for (int k = 0; k < fCnt && hwFileCursor < allHwFiles.size(); k++, hwFileCursor++) {
                MultipartFile mf = allHwFiles.get(hwFileCursor);
                if (mf != null && !mf.isEmpty()) {
                    groupFiles.add(mf);
                }
            }

            if (!hTitle.isBlank() || !hDesc.isBlank() || !groupFiles.isEmpty()) {
                String finalTitle = !hTitle.isBlank() ? hTitle : "Bài tập về nhà";
                entityManager.createNativeQuery(
                                "INSERT INTO teacher_lesson_homeworks (lesson_id, class_id, subject_id, title, description, due_date) "
                                        + "VALUES (:lId, :cId, :sId, :title, :desc, :due)"
                        )
                        .setParameter("lId", lessonId)
                        .setParameter("cId", classId)
                        .setParameter("sId", subjectId != null ? subjectId : 0)
                        .setParameter("title", finalTitle)
                        .setParameter("desc", hDesc)
                        .setParameter("due", hDue)
                        .executeUpdate();

                Object hwIdObj = entityManager.createNativeQuery("SELECT LAST_INSERT_ID()").getSingleResult();
                long homeworkId = ((Number) hwIdObj).longValue();

                for (MultipartFile mf : groupFiles) {
                    String orig = mf.getOriginalFilename() != null
                            ? Paths.get(mf.getOriginalFilename()).getFileName().toString()
                            : "homework-file";
                    String storedFileName = UUID.randomUUID() + "_" + orig;
                    Files.copy(mf.getInputStream(), uploadDir.resolve(storedFileName), StandardCopyOption.REPLACE_EXISTING);

                    entityManager.createNativeQuery(
                                    "INSERT INTO teacher_lesson_homework_files (homework_id, file_name, stored_file_name) "
                                            + "VALUES (:hwId, :fileName, :storedFileName)"
                            )
                            .setParameter("hwId", homeworkId)
                            .setParameter("fileName", orig)
                            .setParameter("storedFileName", storedFileName)
                            .executeUpdate();
                }
            }
        }
    }

    @PostMapping("/class-detail/lessons/{lessonId}/delete")
    @Transactional
    public String deleteLesson(@PathVariable("lessonId") Long lessonId,
                               @RequestParam("classId") Integer classId,
                               @RequestParam(value = "subjectId", required = false) Integer subjectId,
                               RedirectAttributes ra) {
        try {
            entityManager.createNativeQuery("DELETE FROM teacher_homework_submissions WHERE lesson_id = :lId")
                    .setParameter("lId", lessonId).executeUpdate();
            entityManager.createNativeQuery(
                            "DELETE FROM teacher_lesson_homework_files WHERE homework_id IN ("
                                    + "SELECT id_homework FROM teacher_lesson_homeworks WHERE lesson_id = :lId)"
                    )
                    .setParameter("lId", lessonId).executeUpdate();
            entityManager.createNativeQuery("DELETE FROM teacher_lesson_homeworks WHERE lesson_id = :lId")
                    .setParameter("lId", lessonId).executeUpdate();
            entityManager.createNativeQuery("DELETE FROM teacher_lesson_materials WHERE lesson_id = :lId")
                    .setParameter("lId", lessonId).executeUpdate();
            int deleted = entityManager.createNativeQuery("DELETE FROM teacher_lessons WHERE id_lesson = :lId")
                    .setParameter("lId", lessonId).executeUpdate();
            if (deleted > 0) {
                ra.addFlashAttribute("flashSuccess", "Đã xóa bài học khỏi danh sách.");
            } else {
                ra.addFlashAttribute("flashError", "Không tìm thấy bài học cần xóa.");
            }
        } catch (Exception ex) {
            ra.addFlashAttribute("flashError", "Không thể xóa bài học: " + ex.getMessage());
        }
        return redirectDetail(classId, subjectId, "lessons", null);
    }

    @GetMapping("/class-detail/homework-files/{fileId}/view")
    public ResponseEntity<Resource> viewHomeworkFile(@PathVariable("fileId") Long fileId) {
        try {
            List rows = entityManager.createNativeQuery(
                            "SELECT file_name, stored_file_name FROM teacher_lesson_homework_files WHERE id_hw_file = :id"
                    )
                    .setParameter("id", fileId)
                    .getResultList();
            if (rows == null || rows.isEmpty()) {
                return ResponseEntity.notFound().build();
            }
            Object[] r = (Object[]) rows.get(0);
            String origName = r[0] != null ? String.valueOf(r[0]) : "homework-file";
            String storedName = r[1] != null ? String.valueOf(r[1]) : "";
            return serveInlineFile(origName, storedName);
        } catch (Exception ex) {
            return ResponseEntity.internalServerError().build();
        }
    }

    @PostMapping("/class-detail/submissions/batch-grade")
    @Transactional
    public String batchGradeSubmissions(@RequestParam("lessonId") Long lessonId,
                                        @RequestParam("classId") Integer classId,
                                        @RequestParam(value = "subjectId", required = false) Integer subjectId,
                                        @RequestParam(value = "submissionIds", required = false) List<Long> submissionIds,
                                        @RequestParam(value = "scores", required = false) List<String> scores,
                                        @RequestParam(value = "feedbacks", required = false) List<String> feedbacks,
                                        RedirectAttributes ra) {
        try {
            int updatedCount = 0;
            if (submissionIds != null && !submissionIds.isEmpty()) {
                for (int i = 0; i < submissionIds.size(); i++) {
                    Long subId = submissionIds.get(i);
                    if (subId == null) continue;
                    String rawScore = (scores != null && i < scores.size() && scores.get(i) != null)
                            ? scores.get(i).trim().replace(',', '.') : "";
                    String fb = (feedbacks != null && i < feedbacks.size() && feedbacks.get(i) != null)
                            ? feedbacks.get(i).trim() : "";

                    if (!rawScore.isBlank()) {
                        double val = Double.parseDouble(rawScore);
                        double clamped = Math.max(0.0, Math.min(10.0, val));
                        entityManager.createNativeQuery(
                                        "UPDATE teacher_homework_submissions SET score = :score, feedback = :feedback WHERE id_submission = :id"
                                )
                                .setParameter("score", clamped)
                                .setParameter("feedback", fb)
                                .setParameter("id", subId)
                                .executeUpdate();
                        updatedCount++;
                    } else if (!fb.isBlank()) {
                        entityManager.createNativeQuery(
                                        "UPDATE teacher_homework_submissions SET feedback = :feedback WHERE id_submission = :id"
                                )
                                .setParameter("feedback", fb)
                                .setParameter("id", subId)
                                .executeUpdate();
                        updatedCount++;
                    }
                }
            }
            ra.addFlashAttribute("flashSuccess", "Đã lưu điểm cho " + updatedCount + " bài nộp của học sinh.");
        } catch (Exception ex) {
            ra.addFlashAttribute("flashError", "Không thể lưu điểm: " + ex.getMessage());
        }
        return "redirect:/teacher/class-detail/lesson/" + lessonId + "?classId=" + classId
                + (subjectId != null ? "&subjectId=" + subjectId : "");
    }

    @GetMapping("/class-detail/submissions/{submissionId}/view")
    public ResponseEntity<Resource> viewSubmission(@PathVariable("submissionId") Long submissionId) {
        try {
            List rows = entityManager.createNativeQuery(
                            "SELECT file_name, stored_file_name FROM teacher_homework_submissions WHERE id_submission = :id"
                    )
                    .setParameter("id", submissionId)
                    .getResultList();
            if (rows == null || rows.isEmpty()) {
                return ResponseEntity.notFound().build();
            }
            Object[] r = (Object[]) rows.get(0);
            String origName = r[0] != null ? String.valueOf(r[0]) : "submission";
            String storedName = r[1] != null ? String.valueOf(r[1]) : "";
            return serveInlineFile(origName, storedName);
        } catch (Exception ex) {
            return ResponseEntity.internalServerError().build();
        }
    }

    @GetMapping("/class-detail/materials/{id}/view")
    public ResponseEntity<Resource> viewMaterial(@PathVariable("id") Long materialId) {
        try {
            List rows = entityManager.createNativeQuery(
                            "SELECT file_name, stored_file_name FROM teacher_lesson_materials WHERE id_material = :id"
                    )
                    .setParameter("id", materialId)
                    .getResultList();
            if (rows == null || rows.isEmpty()) {
                return ResponseEntity.notFound().build();
            }
            Object[] r = (Object[]) rows.get(0);
            String origName = r[0] != null ? String.valueOf(r[0]) : "file";
            String storedName = r[1] != null ? String.valueOf(r[1]) : "";
            return serveInlineFile(origName, storedName);
        } catch (Exception ex) {
            return ResponseEntity.internalServerError().build();
        }
    }

    private ResponseEntity<Resource> serveInlineFile(String origName, String storedName) throws Exception {
        if (storedName == null || storedName.isBlank()) {
            return ResponseEntity.notFound().build();
        }
        Path filePath = getUploadDirectory().resolve(storedName).normalize();
        if (!Files.exists(filePath)) {
            return ResponseEntity.notFound().build();
        }
        Resource resource = new UrlResource(filePath.toUri());
        MediaType mediaType = MediaTypeFactory.getMediaType(origName)
                .orElse(MediaType.APPLICATION_OCTET_STREAM);

        return ResponseEntity.ok()
                .contentType(mediaType)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + origName.replace("\"", "_") + "\"")
                .body(resource);
    }

    private RowMap buildClassInfo(TeacherContext ctx, Integer classId, Integer subjectId) {
        RowMap classInfo = new RowMap();
        classInfo.put("className", findClassNameById(classId));
        classInfo.put("subjectName", findSubjectNameById(subjectId));
        classInfo.put("courseName", "-");
        classInfo.put("period", "-");
        classInfo.put("studentCount", 0);

        if (ctx.teacherId != null && classId != null) {
            try {
                List subjRows = assignmentRepository.findAssignedSubjectsByTeacherId(ctx.teacherId);
                for (Object raw : subjRows) {
                    Object[] r = (Object[]) raw;
                    Integer cId = r[0] != null ? ((Number) r[0]).intValue() : null;
                    Integer sId = r[2] != null ? ((Number) r[2]).intValue() : null;
                    if (classId.equals(cId) && (subjectId == null || subjectId.equals(sId))) {
                        if (r[1] != null) classInfo.put("className", String.valueOf(r[1]));
                        if (r[3] != null) classInfo.put("subjectName", String.valueOf(r[3]));
                        if (r[4] != null) classInfo.put("courseName", String.valueOf(r[4]));
                        String sd = r[5] != null ? String.valueOf(r[5]) : "-";
                        String ed = r[6] != null ? String.valueOf(r[6]) : "-";
                        classInfo.put("period", sd + " - " + ed);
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
        if (classId == null) {
            return students;
        }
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

    private int nextSequenceOrder(Integer classId, Integer subjectId) {
        int effSubj = subjectId != null ? subjectId : 0;
        int maxLesson = 0;
        int maxExam = 0;
        try {
            Object r1 = entityManager.createNativeQuery(
                    "SELECT COALESCE(MAX(lesson_order), 0) FROM teacher_lessons WHERE class_id = :cId AND (:sId = 0 OR subject_id = :sId)"
            ).setParameter("cId", classId).setParameter("sId", effSubj).getSingleResult();
            if (r1 != null) maxLesson = ((Number) r1).intValue();
        } catch (Exception ignored) {
        }
        try {
            Object r2 = entityManager.createNativeQuery(
                    "SELECT COALESCE(MAX(display_order), 0) FROM teacher_class_exams WHERE class_id = :cId AND (:sId = 0 OR subject_id = :sId)"
            ).setParameter("cId", classId).setParameter("sId", effSubj).getSingleResult();
            if (r2 != null) maxExam = ((Number) r2).intValue();
        } catch (Exception ignored) {
        }
        return Math.max(maxLesson, maxExam) + 1;
    }

    private int defaultDuration(String cat) {
        if ("MIDTERM".equals(cat)) return 60;
        if ("FINAL".equals(cat)) return 90;
        return 15;
    }

    private String redirectDetail(Integer classId, Integer subjectId, String view, String examCategory) {
        StringBuilder sb = new StringBuilder("redirect:/teacher/class-detail?classId=").append(classId);
        if (subjectId != null) {
            sb.append("&subjectId=").append(subjectId);
        }
        if (view != null && !view.isBlank()) {
            sb.append("&view=").append(view);
        }
        if (examCategory != null && !examCategory.isBlank()) {
            sb.append("&examCategory=").append(examCategory);
        }
        return sb.toString();
    }

    private String categoryLabel(String cat) {
        if ("MIDTERM".equals(cat)) return "Kiểm tra giữa kỳ";
        if ("FINAL".equals(cat)) return "Kiểm tra cuối kỳ";
        return "Kiểm tra 15 phút";
    }

    private String approvalStatusLabel(String cat, String status) {
        if ("PENDING_ACADEMIC".equals(status)) return "Chờ Academic duyệt";
        if ("APPROVED".equals(status)) return "Academic đã duyệt";
        if ("MIDTERM".equals(cat) || "FINAL".equals(cat)) return "Nháp (Chưa gửi duyệt)";
        return "Đã kích hoạt";
    }

    private String findSubjectNameById(Integer subjectId) {
        if (subjectId == null) return "-";
        try {
            List rows = entityManager.createNativeQuery(
                            "SELECT subject_name FROM subjects WHERE id_subject = :subjectId"
                    )
                    .setParameter("subjectId", subjectId)
                    .getResultList();
            if (rows != null && !rows.isEmpty() && rows.get(0) != null) {
                return String.valueOf(rows.get(0));
            }
        } catch (Exception ignored) {
        }
        return "-";
    }

    private String findClassNameById(Integer classId) {
        if (classId == null) {
            return "-";
        }
        try {
            List rows = entityManager.createNativeQuery(
                            "SELECT class_name FROM classes WHERE id_class = :classId"
                    )
                    .setParameter("classId", classId)
                    .getResultList();
            if (rows != null && !rows.isEmpty() && rows.get(0) != null) {
                return String.valueOf(rows.get(0));
            }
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
            if (rows != null && !rows.isEmpty()) {
                return rows;
            }
        } catch (Exception ignored) {
        }

        try {
            List fallback = entityManager.createNativeQuery(
                            "SELECT id_subject, subject_name FROM subjects ORDER BY subject_name ASC, id_subject ASC"
                    )
                    .getResultList();
            return fallback != null ? fallback : Collections.emptyList();
        } catch (Exception ex) {
            return Collections.emptyList();
        }
    }

    private RowList buildGradebookForClass(Integer classId, RowList students) {
        RowList list = new RowList();
        for (RowMap stu : students) {
            Integer studentId = (Integer) stu.get("studentId");
            Double b1 = null;
            Double b2 = null;
            Double b3 = null;
            Double gk = null;
            Double ck = null;

            if (studentId != null) {
                try {
                    String sql = "SELECT sg.score_value, a.assessment_type, a.assessment_title "
                            + "FROM student_grades sg "
                            + "JOIN student_submissions ss ON ss.id_submission = sg.submission_id "
                            + "JOIN assessments a ON a.id_assessment = ss.assessment_id "
                            + "WHERE ss.student_id = :studentId AND a.class_id = :classId "
                            + "ORDER BY ss.submitted_at ASC, sg.id_grade ASC";

                    List scoreRows = entityManager.createNativeQuery(sql)
                            .setParameter("studentId", studentId)
                            .setParameter("classId", classId)
                            .getResultList();

                    List<Double> hwScores = new ArrayList<>();
                    for (Object raw : scoreRows) {
                        Object[] sr = (Object[]) raw;
                        if (sr[0] == null) {
                            continue;
                        }
                        double val = ((Number) sr[0]).doubleValue();
                        String type = sr[1] != null ? String.valueOf(sr[1]).trim().toUpperCase(Locale.ROOT) : "";
                        String title = sr[2] != null ? String.valueOf(sr[2]).trim().toUpperCase(Locale.ROOT) : "";

                        if (type.contains("MIDTERM") || type.contains("GK") || title.contains("GIỮA KỲ") || title.contains("GIUA KY") || title.contains("GK")) {
                            if (gk == null) {
                                gk = val;
                            }
                        } else if (type.contains("FINAL") || type.contains("CK") || title.contains("CUỐI KỲ") || title.contains("CUOI KY") || title.contains("CK")) {
                            if (ck == null) {
                                ck = val;
                            }
                        } else {
                            hwScores.add(val);
                        }
                    }

                    if (!hwScores.isEmpty()) {
                        b1 = hwScores.get(0);
                    }
                    if (hwScores.size() > 1) {
                        b2 = hwScores.get(1);
                    }
                    if (hwScores.size() > 2) {
                        b3 = hwScores.get(2);
                    }
                } catch (Exception ignored) {
                }
            }

            double vB1 = b1 != null ? b1 : 0.0;
            double vB2 = b2 != null ? b2 : 0.0;
            double vB3 = b3 != null ? b3 : 0.0;
            double vGk = gk != null ? gk : 0.0;
            double vCk = ck != null ? ck : 0.0;

            double avg = vB1 * 0.05 + vB2 * 0.05 + vB3 * 0.05 + vGk * 0.35 + vCk * 0.50;
            double roundedAvg = Math.round(avg * 100.0) / 100.0;

            RowMap row = new RowMap();
            row.put("username", stu.get("username"));
            row.put("fullName", stu.get("fullName"));
            row.put("email", stu.get("email"));
            row.put("phone", stu.get("phone"));
            row.put("b1", b1 != null ? formatScore(b1) : "-");
            row.put("b2", b2 != null ? formatScore(b2) : "-");
            row.put("b3", b3 != null ? formatScore(b3) : "-");
            row.put("gk", gk != null ? formatScore(gk) : "-");
            row.put("ck", ck != null ? formatScore(ck) : "-");
            row.put("avg", String.format(Locale.US, "%.2f", roundedAvg));
            list.add(row);
        }
        return list;
    }

    private String formatScore(Double val) {
        if (val == null) {
            return "-";
        }
        double r = Math.round(val * 100.0) / 100.0;
        if (r == Math.floor(r)) {
            return String.valueOf((int) r);
        }
        return String.format(Locale.US, "%.2f", r);
    }

    @GetMapping("/assessments")
    public String assessments(Model model, Principal principal) {
        TeacherContext ctx = resolveTeacherContext(principal);

        RowList assignedSubjects = new RowList();
        RowList assessments = new RowList();
        Set<Integer> relatedClassIds = new HashSet<>();

        if (ctx.teacherId != null) {
            List subjRows = assignmentRepository.findAssignedSubjectsByTeacherId(ctx.teacherId);
            for (Object raw : subjRows) {
                Object[] r = (Object[]) raw;
                Integer classId = r[0] != null ? ((Number) r[0]).intValue() : null;
                String startDate = r[5] != null ? String.valueOf(r[5]) : "-";
                String endDate = r[6] != null ? String.valueOf(r[6]) : "-";

                RowMap item = new RowMap();
                item.put("classId", classId);
                item.put("className", r[1] != null ? String.valueOf(r[1]) : "-");
                item.put("subjectId", r[2] != null ? ((Number) r[2]).intValue() : null);
                item.put("subjectName", r[3] != null ? String.valueOf(r[3]) : "-");
                item.put("courseName", r[4] != null ? String.valueOf(r[4]) : "-");
                item.put("period", startDate + " - " + endDate);
                assignedSubjects.add(item);

                if (classId != null) {
                    relatedClassIds.add(classId);
                }
            }

            for (Object raw : assignmentRepository.findHomeroomClassesByTeacherId(ctx.teacherId)) {
                Object[] r = (Object[]) raw;
                if (r[0] != null) {
                    relatedClassIds.add(((Number) r[0]).intValue());
                }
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

    private static class DraftQuestionRow {
        final String content;
        final String questionType;
        final String difficultyLevel;
        final String correctAnswer;

        DraftQuestionRow(String content, String questionType, String difficultyLevel, String correctAnswer) {
            this.content = content;
            this.questionType = questionType;
            this.difficultyLevel = difficultyLevel;
            this.correctAnswer = correctAnswer;
        }
    }

    private String mapGetString(Map<?, ?> map, String key, String defaultValue) {
        if (map == null || !map.containsKey(key) || map.get(key) == null) {
            return defaultValue;
        }
        return String.valueOf(map.get(key));
    }

    /**
     * Chuẩn hóa nội dung câu hỏi để so sánh trùng lặp nhất quán.
     */
    private String normalizeQuestionKey(String content, String questionType) {
        if (content == null) {
            return "";
        }
        String normContent = content.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        String normType = questionType != null ? questionType.trim().toUpperCase(Locale.ROOT) : "";
        return normType + "::" + normContent;
    }

    @GetMapping("/questions")
    public String questions(@RequestParam(value = "subjectId", required = false) Integer subjectId,
                            @RequestParam(value = "viewBank", required = false, defaultValue = "false") boolean viewBank,
                            @RequestParam(value = "mode", required = false, defaultValue = "VIEW") String mode,
                            @RequestParam(value = "classId", required = false) Integer classId,
                            @RequestParam(value = "examCategory", required = false) String examCategory,
                            @RequestParam(value = "selectedIds", required = false) String selectedIdsParam,
                            HttpSession session,
                            Model model,
                            Principal principal) {
        TeacherContext ctx = resolveTeacherContext(principal);

        RowList allQuestions = new RowList();
        Map<Integer, Integer> countBySubject = new HashMap<>();
        Set<Integer> seenQuestionIds = new LinkedHashSet<>();
        Set<String> seenBankQuestionKeys = new HashSet<>();

        if (ctx.teacherId != null) {
            List rows = Collections.emptyList();
            try {
                rows = entityManager.createNativeQuery(
                        "SELECT DISTINCT q.id_question, q.content, q.question_type, q.difficulty_level, "
                                + "q.correct_answer, COALESCE(s.subject_name, '-'), q.subject_id "
                                + "FROM questions q "
                                + "LEFT JOIN subjects s ON s.id_subject = q.subject_id "
                                + "WHERE q.created_by = :tId OR q.subject_id IN ("
                                + "  SELECT DISTINCT cst.subject_id FROM class_subject_teachers cst "
                                + "  WHERE cst.teacher_id = :tId AND cst.subject_id IS NOT NULL"
                                + ") "
                                + "ORDER BY q.id_question ASC"
                ).setParameter("tId", ctx.teacherId).getResultList();
            } catch (Exception ignored) {
                rows = assignmentRepository.findQuestionsForTeacher(ctx.teacherId);
            }

            List<Object[]> normalizedRows = new ArrayList<>();
            for (Object raw : rows) {
                Object[] r = (Object[]) raw;
                Integer qId = r[0] != null ? ((Number) r[0]).intValue() : null;
                if (qId != null && !seenQuestionIds.add(qId)) {
                    continue;
                }
                normalizedRows.add(r);
            }

            normalizedRows.sort(Comparator.comparingInt(r -> r[0] != null ? ((Number) r[0]).intValue() : Integer.MAX_VALUE));

            for (Object[] r : normalizedRows) {
                Integer qId = r[0] != null ? ((Number) r[0]).intValue() : null;
                String content = r[1] != null ? String.valueOf(r[1]).trim().replaceAll("\\s+", " ") : "-";
                String qType = r[2] != null ? String.valueOf(r[2]).trim() : "-";
                String diff = r[3] != null ? String.valueOf(r[3]).trim() : "-";
                String ans = r[4] != null ? String.valueOf(r[4]).trim() : "-";
                String subjName = r[5] != null ? String.valueOf(r[5]).trim() : "-";
                Integer qSubjId = (r.length > 6 && r[6] != null) ? ((Number) r[6]).intValue() : null;

                // Khử trùng lặp (cùng môn, cùng loại, cùng nội dung) trước khi đếm số lượng câu hỏi của môn
                String dedupKey = (qSubjId != null ? qSubjId : 0) + "|" + normalizeQuestionKey(content, qType);
                if (!seenBankQuestionKeys.add(dedupKey)) {
                    continue;
                }

                if (qSubjId != null) {
                    countBySubject.merge(qSubjId, 1, Integer::sum);
                }

                RowMap item = new RowMap();
                item.put("idQuestion", qId);
                item.put("content", content);
                item.put("questionType", qType);
                item.put("difficultyLevel", diff);
                item.put("correctAnswer", ans);
                item.put("subjectName", subjName);
                item.put("subjectId", qSubjId);
                allQuestions.add(item);
            }
        }

        Map<Integer, String> uniqueSubjects = new LinkedHashMap<>();
        if (ctx.teacherId != null) {
            List subjRows = assignmentRepository.findAssignedSubjectsByTeacherId(ctx.teacherId);
            for (Object raw : subjRows) {
                Object[] r = (Object[]) raw;
                Integer sId = r[2] != null ? ((Number) r[2]).intValue() : null;
                String sName = r[3] != null ? String.valueOf(r[3]) : "-";
                if (sId != null) {
                    uniqueSubjects.putIfAbsent(sId, sName);
                }
            }
        }

        if (uniqueSubjects.isEmpty()) {
            try {
                List fallbackSubjs = entityManager.createNativeQuery(
                        "SELECT id_subject, subject_name FROM subjects ORDER BY subject_name ASC, id_subject ASC"
                ).getResultList();
                for (Object raw : fallbackSubjs) {
                    Object[] r = (Object[]) raw;
                    if (r[0] != null) {
                        uniqueSubjects.put(((Number) r[0]).intValue(), r[1] != null ? String.valueOf(r[1]) : "-");
                    }
                }
            } catch (Exception ignored) {
            }
        }

        RowList subjectOptions = new RowList();
        for (Map.Entry<Integer, String> entry : uniqueSubjects.entrySet()) {
            RowMap opt = new RowMap();
            opt.put("subjectId", entry.getKey());
            opt.put("subjectName", entry.getValue());
            opt.put("questionCount", countBySubject.getOrDefault(entry.getKey(), 0));
            subjectOptions.add(opt);
        }

        boolean showGeneratedList = Boolean.TRUE.equals(session.getAttribute("QUESTION_BANK_SHOW_GENERATED"));
        List<?> draftQuestions = (List<?>) session.getAttribute("QUESTION_BANK_DRAFT_LIST");
        Integer draftSubjectId = (Integer) session.getAttribute("QUESTION_BANK_DRAFT_SUBJECT_ID");
        String draftDifficulty = (String) session.getAttribute("QUESTION_BANK_DRAFT_DIFFICULTY");

        RowList displayQuestions = new RowList();
        RowList bankQuestions = new RowList();
        boolean isBankMode = false;

        String normalizedMode = (mode != null) ? mode.trim().toUpperCase(Locale.ROOT) : "VIEW";
        boolean isSelectForExamMode = "EXAM".equals(normalizedMode)
                || (examCategory != null && !examCategory.isBlank());

        String normalizedExamCategory = examCategory != null ? examCategory.trim().toUpperCase(Locale.ROOT) : "QUIZ_15M";

        List<Integer> preselectedIds = new ArrayList<>();
        Set<Integer> preselectedIdSet = new LinkedHashSet<>();
        if (isSelectForExamMode) {
            List<Integer> sessionIds = getSessionSelectedQuestionIds(session, classId, subjectId, normalizedExamCategory);
            preselectedIds.addAll(sessionIds);
            preselectedIdSet.addAll(sessionIds);

            if (selectedIdsParam != null && !selectedIdsParam.isBlank()) {
                for (String tok : selectedIdsParam.split(",")) {
                    try {
                        int idVal = Integer.parseInt(tok.trim());
                        if (preselectedIdSet.add(idVal)) {
                            preselectedIds.add(idVal);
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
                setSessionSelectedQuestionIds(session, classId, subjectId, normalizedExamCategory, preselectedIds);
            }
        }

        if (viewBank || isSelectForExamMode) {
            isBankMode = true;
            for (RowMap q : allQuestions) {
                Integer qId = (Integer) q.get("idQuestion");
                q.put("preselected", qId != null && preselectedIdSet.contains(qId));

                if (subjectId == null) {
                    bankQuestions.add(q);
                } else {
                    Integer qSubId = (Integer) q.get("subjectId");
                    String selectedName = uniqueSubjects.get(subjectId);
                    boolean matchId = qSubId != null && qSubId.equals(subjectId);
                    boolean matchName = selectedName != null && selectedName.equalsIgnoreCase(String.valueOf(q.get("subjectName")));
                    if (matchId || matchName) {
                        bankQuestions.add(q);
                    }
                }
            }
        } else if (showGeneratedList && draftQuestions != null && !draftQuestions.isEmpty()) {
            Set<String> seenInDraftView = new HashSet<>();
            for (Object rawDq : draftQuestions) {
                RowMap item = new RowMap();
                String cVal;
                String tVal;
                String dVal;
                String aVal;
                if (rawDq instanceof DraftQuestionRow dqRow) {
                    cVal = dqRow.content.trim().replaceAll("\\s+", " ");
                    tVal = dqRow.questionType.trim();
                    dVal = dqRow.difficultyLevel.trim();
                    aVal = dqRow.correctAnswer.trim();
                } else if (rawDq instanceof Map<?, ?> dqMap) {
                    cVal = mapGetString(dqMap, "content", "-").trim().replaceAll("\\s+", " ");
                    tVal = mapGetString(dqMap, "questionType", "MULTIPLE_CHOICE").trim();
                    dVal = mapGetString(dqMap, "difficultyLevel", draftDifficulty != null ? draftDifficulty : "MEDIUM").trim();
                    aVal = mapGetString(dqMap, "correctAnswer", "").trim();
                } else {
                    continue;
                }
                if (cVal.isEmpty() || !seenInDraftView.add(normalizeQuestionKey(cVal, tVal))) {
                    continue;
                }
                item.put("content", cVal);
                item.put("questionType", tVal);
                item.put("difficultyLevel", dVal);
                item.put("correctAnswer", aVal);
                displayQuestions.add(item);
            }
        } else {
            showGeneratedList = false;
        }

        Integer activeSubjectForTitle = subjectId != null ? subjectId : draftSubjectId;
        String selectedSubjectName = activeSubjectForTitle != null
                ? uniqueSubjects.getOrDefault(activeSubjectForTitle, findSubjectNameById(activeSubjectForTitle))
                : "Tất cả môn học";

        populateCommonModel(model, ctx, "questions");
        model.addAttribute("subjectOptions", subjectOptions);
        model.addAttribute("selectedSubjectId", subjectId);
        model.addAttribute("uploadSubjectId", activeSubjectForTitle);
        model.addAttribute("difficultyLevel", draftDifficulty != null ? draftDifficulty : "MEDIUM");
        model.addAttribute("selectedSubjectName", selectedSubjectName);
        model.addAttribute("showGeneratedList", showGeneratedList && !displayQuestions.isEmpty());
        model.addAttribute("questions", displayQuestions);
        model.addAttribute("isBankMode", isBankMode);
        model.addAttribute("isSelectForExamMode", isSelectForExamMode);
        model.addAttribute("examClassId", classId);
        model.addAttribute("examCategory", normalizedExamCategory);
        model.addAttribute("examCategoryLabel", categoryLabel(normalizedExamCategory));
        model.addAttribute("maxMcqAllowed", maxMcqForCategory(normalizedExamCategory));
        model.addAttribute("maxFillAllowed", maxFillForCategory(normalizedExamCategory));
        model.addAttribute("preselectedQuestionIds", preselectedIds);
        model.addAttribute("bankQuestions", bankQuestions);

        return "teacher/questions";
    }

    @PostMapping("/questions/delete-selected")
    @Transactional
    public String deleteSelectedQuestions(@RequestParam(value = "subjectId", required = false) Integer subjectId,
                                          @RequestParam(value = "questionIds", required = false) List<Integer> questionIds,
                                          RedirectAttributes ra) {
        if (questionIds == null || questionIds.isEmpty()) {
            ra.addFlashAttribute("tableInlineError", "Xóa thất bại: vui lòng chọn ít nhất một câu hỏi để xóa khỏi ngân hàng.");
            return "redirect:/teacher/questions?viewBank=1" + (subjectId != null ? "&subjectId=" + subjectId : "");
        }

        int deletedCount = 0;
        for (Integer qId : questionIds) {
            if (qId == null) continue;
            try {
                int affected = entityManager.createNativeQuery("DELETE FROM questions WHERE id_question = :qId")
                        .setParameter("qId", qId)
                        .executeUpdate();
                deletedCount += affected;
            } catch (Exception ignored) {
            }
        }

        if (deletedCount > 0) {
            ra.addFlashAttribute("tableInlineSuccess", "Xóa thành công " + deletedCount + " câu hỏi khỏi ngân hàng câu hỏi.");
        } else {
            ra.addFlashAttribute("tableInlineError", "Xóa thất bại: không thể xóa câu hỏi đã chọn (có thể câu hỏi đang được sử dụng trong đề thi).");
        }

        return "redirect:/teacher/questions?viewBank=1" + (subjectId != null ? "&subjectId=" + subjectId : "");
    }

    @PostMapping("/questions/add-to-exam")
    public String addSelectedQuestionsToExam(@RequestParam(value = "subjectId", required = false) Integer subjectId,
                                             @RequestParam(value = "classId", required = false) Integer classId,
                                             @RequestParam(value = "examCategory", required = false, defaultValue = "QUIZ_15M") String examCategory,
                                             @RequestParam(value = "questionIds", required = false) List<Integer> questionIds,
                                             HttpSession session,
                                             RedirectAttributes ra) {
        String cat = (examCategory != null && !examCategory.isBlank())
                ? examCategory.trim().toUpperCase(Locale.ROOT)
                : "QUIZ_15M";

        List<Integer> chosenIds = (questionIds != null) ? questionIds : Collections.emptyList();
        setSessionSelectedQuestionIds(session, classId, subjectId, cat, chosenIds);

        List<String> mcqIds = new ArrayList<>();
        List<String> fillIds = new ArrayList<>();

        if (!chosenIds.isEmpty()) {
            try {
                List rows = entityManager.createNativeQuery(
                                "SELECT id_question, question_type FROM questions WHERE id_question IN (:ids) ORDER BY id_question ASC"
                        )
                        .setParameter("ids", chosenIds)
                        .getResultList();
                for (Object raw : rows) {
                    Object[] r = (Object[]) raw;
                    String idStr = String.valueOf(((Number) r[0]).intValue());
                    String qType = r[1] != null ? String.valueOf(r[1]).trim().toUpperCase(Locale.ROOT) : "MULTIPLE_CHOICE";
                    if ("FILL_BLANK".equals(qType)) {
                        fillIds.add(idStr);
                    } else {
                        mcqIds.add(idStr);
                    }
                }
            } catch (Exception ex) {
                ra.addFlashAttribute("tableInlineError", "Thêm thất bại: không thể lấy danh sách câu hỏi đã chọn (" + ex.getMessage() + ").");
                return "redirect:/teacher/questions?viewBank=1" + (subjectId != null ? "&subjectId=" + subjectId : "");
            }
        }

        String viewName = "MIDTERM".equals(cat) ? "create-midterm"
                : ("FINAL".equals(cat) ? "create-final" : "create-quiz15");

        int maxMcq = maxMcqForCategory(cat);
        int maxFill = maxFillForCategory(cat);
        int totalSelected = mcqIds.size() + fillIds.size();

        if (mcqIds.size() > maxMcq) {
            ra.addFlashAttribute(
                    "flashError",
                    "Vượt quá số lượng cho phép của " + categoryLabel(cat).toLowerCase(Locale.ROOT)
                            + ": chỉ được chọn tối đa " + maxMcq + " câu trắc nghiệm (đang chọn " + mcqIds.size() + " câu)."
            );
        } else if (fillIds.size() > maxFill) {
            ra.addFlashAttribute(
                    "flashError",
                    "Vượt quá số lượng cho phép của " + categoryLabel(cat).toLowerCase(Locale.ROOT)
                            + ": chỉ được chọn tối đa " + maxFill + " câu điền từ (đang chọn " + fillIds.size() + " câu)."
            );
        } else if (mcqIds.size() < maxMcq || fillIds.size() < maxFill) {
            ra.addFlashAttribute(
                    "flashError",
                    "Thiếu câu hỏi: mới chọn " + mcqIds.size() + "/" + maxMcq + " câu trắc nghiệm"
                            + (maxFill > 0 ? (" và " + fillIds.size() + "/" + maxFill + " câu điền từ") : "") + "."
            );
        } else {
            ra.addFlashAttribute("flashSuccess", "Thêm thành công " + totalSelected + " câu hỏi vào bài kiểm tra.");
        }

        ra.addFlashAttribute("preselectedMcqIds", String.join(",", mcqIds));
        ra.addFlashAttribute("preselectedFillIds", String.join(",", fillIds));

        if (classId != null) {
            return redirectDetail(classId, subjectId, viewName, cat);
        }
        return "redirect:/teacher/assessments";
    }

    @PostMapping("/questions/generate")
    public String generateQuestionList(@RequestParam("subjectId") Integer subjectId,
                                       @RequestParam(value = "difficultyLevel", required = false, defaultValue = "MEDIUM") String difficultyLevel,
                                       @RequestParam(value = "exportQuestionType", required = false, defaultValue = "MULTIPLE_CHOICE") String exportQuestionType,
                                       @RequestParam(value = "questionFile", required = false) MultipartFile questionFile,
                                       @RequestParam(value = "answerFile", required = false) MultipartFile answerFile,
                                       HttpSession session,
                                       RedirectAttributes ra) {
        boolean missingQuestionFile = (questionFile == null || questionFile.isEmpty());
        boolean missingAnswerFile = (answerFile == null || answerFile.isEmpty());

        if (missingQuestionFile && missingAnswerFile) {
            ra.addFlashAttribute("flashError", "Vui lòng đăng tải cả tệp câu hỏi và tệp đáp án trước khi tạo bản xuất.");
            return "redirect:/teacher/questions?subjectId=" + subjectId;
        }
        if (missingQuestionFile) {
            ra.addFlashAttribute("flashError", "Chưa đăng tải tệp câu hỏi.");
            return "redirect:/teacher/questions?subjectId=" + subjectId;
        }
        if (missingAnswerFile) {
            ra.addFlashAttribute("flashError", "Chưa đăng tải tệp đáp án.");
            return "redirect:/teacher/questions?subjectId=" + subjectId;
        }

        String diff = (difficultyLevel != null && !difficultyLevel.isBlank())
                ? difficultyLevel.trim().toUpperCase(Locale.ROOT) : "MEDIUM";
        String targetType = "FILL_BLANK".equalsIgnoreCase(exportQuestionType) ? "FILL_BLANK" : "MULTIPLE_CHOICE";

        List<DraftQuestionRow> draftList = new ArrayList<>();
        Set<String> seenDraftKeys = new HashSet<>();
        int skippedDuplicateCount = 0;

        try {
            String extractedQ = extractUploadedFileText(questionFile);
            String extractedA = extractUploadedFileText(answerFile);

            List<ParsedQuestion> parsedList = parseQuestionsWithAnswers(extractedQ);
            Map<Integer, String> answerByQuestionNumber = parseAnswerMap(extractedA);
            List<String> orderedAnswers = parseOrderedAnswers(extractedA);

            for (int i = 0; i < parsedList.size(); i++) {
                ParsedQuestion pq = parsedList.get(i);
                String cleanContent = pq.content != null ? pq.content.trim().replaceAll("\\s+", " ") : "";
                if (cleanContent.isEmpty()) {
                    continue;
                }

                String dedupKey = normalizeQuestionKey(cleanContent, targetType);
                if (!seenDraftKeys.add(dedupKey)) {
                    skippedDuplicateCount++;
                    continue;
                }

                int qNum = pq.questionNumber > 0 ? pq.questionNumber : (i + 1);

                String ans = "";
                if (answerByQuestionNumber.containsKey(qNum) && !answerByQuestionNumber.get(qNum).isBlank()) {
                    ans = answerByQuestionNumber.get(qNum).trim();
                } else if (i < orderedAnswers.size() && !orderedAnswers.get(i).isBlank()) {
                    ans = orderedAnswers.get(i).trim();
                } else if (pq.correctAnswer != null && !pq.correctAnswer.isBlank()) {
                    ans = pq.correctAnswer.trim();
                }

                draftList.add(new DraftQuestionRow(cleanContent, targetType, diff, ans));
            }
        } catch (Exception ex) {
            ra.addFlashAttribute("flashError", "Không thể đọc tệp câu hỏi/đáp án: " + ex.getMessage());
            return "redirect:/teacher/questions?subjectId=" + subjectId;
        }

        session.setAttribute("QUESTION_BANK_SHOW_GENERATED", Boolean.TRUE);
        session.setAttribute("QUESTION_BANK_DRAFT_LIST", draftList);
        session.setAttribute("QUESTION_BANK_DRAFT_SUBJECT_ID", subjectId);
        session.setAttribute("QUESTION_BANK_DRAFT_DIFFICULTY", diff);

        if (skippedDuplicateCount > 0) {
            ra.addFlashAttribute(
                    "tableInlineSuccess",
                    "Đã tạo bản xuất gồm " + draftList.size() + " câu hỏi (đã tự động loại bỏ "
                            + skippedDuplicateCount + " câu trùng lặp trong tệp)."
            );
        }

        return "redirect:/teacher/questions?subjectId=" + subjectId;
    }

    /**
     * Xóa các câu hỏi không cần thiết khỏi danh sách bản xuất trong session trước khi lưu vào ngân hàng.
     */
    @PostMapping("/questions/remove-draft")
    public String removeDraftQuestions(@RequestParam("subjectId") Integer subjectId,
                                       @RequestParam(value = "selectedIndices", required = false) List<Integer> selectedIndices,
                                       HttpSession session,
                                       RedirectAttributes ra) {
        if (selectedIndices == null || selectedIndices.isEmpty()) {
            ra.addFlashAttribute("tableInlineError", "Xóa thất bại: vui lòng chọn ít nhất một câu hỏi cần xóa khỏi bản xuất.");
            return "redirect:/teacher/questions?subjectId=" + subjectId;
        }

        List<?> rawDraft = (List<?>) session.getAttribute("QUESTION_BANK_DRAFT_LIST");
        if (rawDraft == null || rawDraft.isEmpty()) {
            ra.addFlashAttribute("tableInlineError", "Xóa thất bại: không tìm thấy danh sách bản xuất hiện tại.");
            return "redirect:/teacher/questions?subjectId=" + subjectId;
        }

        Set<Integer> removeSet = new HashSet<>(selectedIndices);
        List<DraftQuestionRow> updatedDraft = new ArrayList<>();
        int removedCount = 0;

        for (int i = 0; i < rawDraft.size(); i++) {
            if (removeSet.contains(i)) {
                removedCount++;
                continue;
            }
            Object rawItem = rawDraft.get(i);
            if (rawItem instanceof DraftQuestionRow dqRow) {
                updatedDraft.add(dqRow);
            } else if (rawItem instanceof Map<?, ?> item) {
                updatedDraft.add(new DraftQuestionRow(
                        mapGetString(item, "content", "").trim(),
                        mapGetString(item, "questionType", "MULTIPLE_CHOICE").trim(),
                        mapGetString(item, "difficultyLevel", "MEDIUM").trim(),
                        mapGetString(item, "correctAnswer", "").trim()
                ));
            }
        }

        session.setAttribute("QUESTION_BANK_DRAFT_LIST", updatedDraft);
        session.setAttribute("QUESTION_BANK_SHOW_GENERATED", !updatedDraft.isEmpty());

        if (removedCount > 0) {
            ra.addFlashAttribute(
                    "tableInlineSuccess",
                    "Xóa thành công " + removedCount + " câu hỏi khỏi bản xuất (còn lại " + updatedDraft.size() + " câu)."
            );
        }
        return "redirect:/teacher/questions?subjectId=" + subjectId;
    }

    @PostMapping("/questions/save-selected")
    @Transactional
    public String saveSelectedQuestions(@RequestParam("subjectId") Integer subjectId,
                                        @RequestParam(value = "difficultyLevel", required = false, defaultValue = "MEDIUM") String difficultyLevel,
                                        @RequestParam(value = "selectedIndices", required = false) List<Integer> selectedIndices,
                                        HttpSession session,
                                        Principal principal,
                                        RedirectAttributes ra) {
        if (selectedIndices == null || selectedIndices.isEmpty()) {
            ra.addFlashAttribute("tableInlineError", "Thêm thất bại: vui lòng chọn ít nhất một câu hỏi.");
            return "redirect:/teacher/questions?subjectId=" + subjectId;
        }

        List<?> draftList = (List<?>) session.getAttribute("QUESTION_BANK_DRAFT_LIST");
        if (draftList == null || draftList.isEmpty()) {
            ra.addFlashAttribute("tableInlineError", "Thêm thất bại: không có câu hỏi bản xuất để thêm.");
            return "redirect:/teacher/questions?subjectId=" + subjectId;
        }

        Set<String> existingDbKeys = new HashSet<>();
        try {
            List existingRows = entityManager.createNativeQuery(
                            "SELECT content, question_type FROM questions WHERE subject_id = :subId"
                    )
                    .setParameter("subId", subjectId)
                    .getResultList();
            for (Object raw : existingRows) {
                Object[] r = (Object[]) raw;
                String exContent = r[0] != null ? String.valueOf(r[0]) : "";
                String exType = r[1] != null ? String.valueOf(r[1]) : "";
                String key = normalizeQuestionKey(exContent, exType);
                if (!key.isEmpty()) {
                    existingDbKeys.add(key);
                }
            }
        } catch (Exception ignored) {
        }

        TeacherContext ctx = resolveTeacherContext(principal);
        Set<Integer> chosenSet = new HashSet<>(selectedIndices);
        Set<String> batchSeenKeys = new HashSet<>();

        int savedCount = 0;
        int duplicateSkippedCount = 0;
        List<DraftQuestionRow> remainingDraft = new ArrayList<>();

        for (int i = 0; i < draftList.size(); i++) {
            Object rawItem = draftList.get(i);
            DraftQuestionRow rowObj;
            if (rawItem instanceof DraftQuestionRow dqRow) {
                rowObj = new DraftQuestionRow(
                        dqRow.content.trim().replaceAll("\\s+", " "),
                        dqRow.questionType.trim(),
                        dqRow.difficultyLevel.trim(),
                        dqRow.correctAnswer.trim()
                );
            } else if (rawItem instanceof Map<?, ?> item) {
                rowObj = new DraftQuestionRow(
                        mapGetString(item, "content", "").trim().replaceAll("\\s+", " "),
                        mapGetString(item, "questionType", "MULTIPLE_CHOICE").trim(),
                        mapGetString(item, "difficultyLevel", difficultyLevel).trim(),
                        mapGetString(item, "correctAnswer", "").trim()
                );
            } else {
                continue;
            }

            if (!chosenSet.contains(i)) {
                remainingDraft.add(rowObj);
                continue;
            }

            if (rowObj.content.isEmpty()) {
                continue;
            }

            String dedupKey = normalizeQuestionKey(rowObj.content, rowObj.questionType);
            if (existingDbKeys.contains(dedupKey) || !batchSeenKeys.add(dedupKey)) {
                duplicateSkippedCount++;
                continue;
            }

            try {
                entityManager.createNativeQuery(
                                "INSERT INTO questions (subject_id, created_by, content, question_type, difficulty_level, correct_answer) "
                                        + "VALUES (:subId, :uId, :content, :qType, :diff, :ans)"
                        )
                        .setParameter("subId", subjectId)
                        .setParameter("uId", ctx.teacherId != null ? ctx.teacherId : 0)
                        .setParameter("content", rowObj.content)
                        .setParameter("qType", rowObj.questionType)
                        .setParameter("diff", rowObj.difficultyLevel)
                        .setParameter("ans", rowObj.correctAnswer)
                        .executeUpdate();
                existingDbKeys.add(dedupKey);
                savedCount++;
            } catch (Exception ignored) {
                try {
                    entityManager.createNativeQuery(
                                    "INSERT INTO questions (subject_id, content, question_type, difficulty_level, correct_answer) "
                                            + "VALUES (:subId, :content, :qType, :diff, :ans)"
                            )
                            .setParameter("subId", subjectId)
                            .setParameter("content", rowObj.content)
                            .setParameter("qType", rowObj.questionType)
                            .setParameter("diff", rowObj.difficultyLevel)
                            .setParameter("ans", rowObj.correctAnswer)
                            .executeUpdate();
                    existingDbKeys.add(dedupKey);
                    savedCount++;
                } catch (Exception ignored2) {
                }
            }
        }

        if (savedCount == 0 && duplicateSkippedCount > 0) {
            ra.addFlashAttribute(
                    "tableInlineError",
                    "Thêm thất bại: tất cả " + duplicateSkippedCount + " câu hỏi được chọn đã tồn tại hoặc bị trùng lặp trong ngân hàng."
            );
            return "redirect:/teacher/questions?subjectId=" + subjectId;
        }

        if (savedCount == 0) {
            ra.addFlashAttribute("tableInlineError", "Thêm vào ngân hàng câu hỏi thất bại.");
            return "redirect:/teacher/questions?subjectId=" + subjectId;
        }

        if (remainingDraft.isEmpty()) {
            session.removeAttribute("QUESTION_BANK_SHOW_GENERATED");
            session.removeAttribute("QUESTION_BANK_DRAFT_LIST");
            session.removeAttribute("QUESTION_BANK_DRAFT_SUBJECT_ID");
            session.removeAttribute("QUESTION_BANK_DRAFT_DIFFICULTY");
        } else {
            session.setAttribute("QUESTION_BANK_DRAFT_LIST", remainingDraft);
            session.setAttribute("QUESTION_BANK_SHOW_GENERATED", Boolean.TRUE);
        }

        String msg = "Thêm thành công " + savedCount + " câu hỏi vào ngân hàng câu hỏi.";
        if (duplicateSkippedCount > 0) {
            msg += " Đã bỏ qua " + duplicateSkippedCount + " câu trùng lặp/đã tồn tại.";
        }
        ra.addFlashAttribute("tableInlineSuccess", msg);
        return "redirect:/teacher/questions?subjectId=" + subjectId;
    }

    private String extractUploadedFileText(MultipartFile mf) throws Exception {
        String origName = mf.getOriginalFilename() != null
                ? mf.getOriginalFilename().toLowerCase(Locale.ROOT) : "";
        if (origName.endsWith(".docx")) {
            return extractDocxText(mf.getInputStream());
        } else if (origName.endsWith(".pdf")) {
            return extractPdfText(mf.getInputStream());
        } else {
            return new String(mf.getBytes(), StandardCharsets.UTF_8);
        }
    }

    private Map<Integer, String> parseAnswerMap(String ansText) {
        Map<Integer, String> map = new LinkedHashMap<>();
        if (ansText == null || ansText.isBlank()) {
            return map;
        }

        Pattern pairPattern = Pattern.compile(
                "(?:Câu|Question)?\\s*(\\d{1,3})\\s*[\\.:\\-\\)\\|]\\s*([A-Da-d]|[^\\r\\n]+?)(?=\\s+(?:Câu|Question)?\\s*\\d{1,3}\\s*[\\.:\\-\\)\\|]|$)",
                Pattern.CASE_INSENSITIVE
        );

        String normalized = ansText.replaceAll("\\r?\\n+", " ");
        Matcher m = pairPattern.matcher(normalized);
        while (m.find()) {
            try {
                int num = Integer.parseInt(m.group(1).trim());
                String val = cleanAnswerValue(m.group(2));
                if (!val.isEmpty()) {
                    map.put(num, val);
                }
            } catch (NumberFormatException ignored) {
            }
        }

        if (map.isEmpty()) {
            int autoIdx = 1;
            Pattern lineNumPattern = Pattern.compile("^(?:Câu|Question)?\\s*(\\d{1,3})\\s*[\\.:\\-\\)]\\s*(.+)$", Pattern.CASE_INSENSITIVE);
            for (String raw : ansText.split("\\r?\\n")) {
                String line = raw.trim();
                if (line.isEmpty()) continue;
                Matcher lm = lineNumPattern.matcher(line);
                if (lm.matches()) {
                    int num = Integer.parseInt(lm.group(1).trim());
                    String val = cleanAnswerValue(lm.group(2));
                    if (!val.isEmpty()) {
                        map.put(num, val);
                    }
                } else {
                    String val = cleanAnswerValue(line);
                    if (!val.isEmpty()) {
                        map.put(autoIdx++, val);
                    }
                }
            }
        }

        return map;
    }

    private List<String> parseOrderedAnswers(String ansText) {
        List<String> list = new ArrayList<>();
        if (ansText == null || ansText.isBlank()) {
            return list;
        }
        Map<Integer, String> byNum = parseAnswerMap(ansText);
        if (!byNum.isEmpty()) {
            List<Integer> keys = new ArrayList<>(byNum.keySet());
            Collections.sort(keys);
            for (Integer k : keys) {
                list.add(byNum.get(k));
            }
            return list;
        }

        for (String raw : ansText.split("\\r?\\n")) {
            String val = cleanAnswerValue(raw);
            if (!val.isEmpty()) {
                list.add(val);
            }
        }
        return list;
    }

    private String cleanAnswerValue(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        s = s.replaceFirst("^(?:Đáp án|Dap an|Answer|Key)\\s*[\\.:\\-]?\\s*", "");
        s = s.replaceAll("[,;]+$", "").trim();
        if (s.matches("^[A-Da-d][\\.\\)]?$")) {
            return s.substring(0, 1).toUpperCase(Locale.ROOT);
        }
        return s;
    }

    private String extractDocxText(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (ZipInputStream zis = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if ("word/document.xml".equals(entry.getName())) {
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    byte[] buf = new byte[4096];
                    int len;
                    while ((len = zis.read(buf)) != -1) {
                        baos.write(buf, 0, len);
                    }
                    String xml = baos.toString(StandardCharsets.UTF_8);
                    xml = xml.replaceAll("</w:p>", "\n")
                            .replaceAll("</w:tr>", "\n")
                            .replaceAll("</w:tc>", " ");
                    xml = xml.replaceAll("<[^>]+>", " ");
                    xml = xml.replace("&amp;", "&")
                            .replace("&lt;", "<")
                            .replace("&gt;", ">")
                            .replace("&quot;", "\"")
                            .replace("&apos;", "'");
                    sb.append(xml);
                    break;
                }
            }
        }
        return sb.toString();
    }

    private String extractPdfText(InputStream in) throws Exception {
        byte[] bytes = in.readAllBytes();
        String raw = new String(bytes, StandardCharsets.ISO_8859_1);
        StringBuilder sb = new StringBuilder();

        Pattern p = Pattern.compile("\\(([^()\\\\]*(?:\\\\.[^()\\\\]*)*)\\)\\s*Tj");
        Matcher m = p.matcher(raw);
        while (m.find()) {
            sb.append(unescapePdf(m.group(1))).append(" ");
        }

        if (sb.length() == 0) {
            Pattern pArray = Pattern.compile("\\[(.*?)\\]\\s*TJ", Pattern.DOTALL);
            Matcher mArray = pArray.matcher(raw);
            while (mArray.find()) {
                Matcher inner = Pattern.compile("\\(([^()\\\\]*(?:\\\\.[^()\\\\]*)*)\\)").matcher(mArray.group(1));
                while (inner.find()) {
                    sb.append(unescapePdf(inner.group(1)));
                }
                sb.append("\n");
            }
        }
        return sb.toString();
    }

    private String unescapePdf(String s) {
        return s.replace("\\n", "\n")
                .replace("\\r", "\r")
                .replace("\\t", "\t")
                .replace("\\(", "(")
                .replace("\\)", ")")
                .replace("\\\\", "\\");
    }

    private String normalizeQuestionBreaks(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String normalized = text.replace("\r\n", "\n").replace("\r", "\n");
        normalized = normalized.replaceAll(
                "(?iu)(?<!^)(?<!\\n)\\s+((?:Câu|Question)\\s*\\d{1,3}(?:\\s*[:.\\-–\\)])?)(?=\\s|$)",
                "\n$1"
        );
        return normalized;
    }

    private List<ParsedQuestion> parseQuestionsWithAnswers(String text) {
        List<ParsedQuestion> results = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return results;
        }

        String normalizedText = normalizeQuestionBreaks(text);
        String[] lines = normalizedText.split("\\n");
        List<String> currentBlock = new ArrayList<>();
        int currentNumber = 0;
        String currentAnswer = "";
        boolean hasChoices = false;

        Pattern qStart = Pattern.compile("^(?:Câu|Question)\\s*(\\d{1,3})\\s*[:.\\-–\\)]?\\s*(.*)$", Pattern.CASE_INSENSITIVE);
        Pattern numStart = Pattern.compile("^(\\d{1,3})[\\.:\\)]\\s+(.*)$");
        Pattern choiceLine = Pattern.compile("^[A-Da-d][\\.\\:\\)]\\s*(.+)$");
        Pattern answerLine = Pattern.compile("^(?:Đáp án|Dap an|Answer|Key)\\s*[\\.:\\-]\\s*(.+)$", Pattern.CASE_INSENSITIVE);

        int autoSeq = 1;
        for (String rawLine : lines) {
            String line = rawLine.trim().replaceAll("\\s+", " ");
            if (line.isEmpty()) {
                continue;
            }

            Matcher ansM = answerLine.matcher(line);
            if (ansM.matches()) {
                currentAnswer = cleanAnswerValue(ansM.group(1));
                continue;
            }

            Matcher qM = qStart.matcher(line);
            Matcher nM = numStart.matcher(line);

            Integer detectedNum = null;
            String remainderText = null;

            if (qM.matches()) {
                detectedNum = Integer.parseInt(qM.group(1).trim());
                remainderText = qM.group(2).trim();
            } else if (nM.matches()) {
                int candNum = Integer.parseInt(nM.group(1).trim());
                if (currentBlock.isEmpty() || candNum == currentNumber + 1 || candNum == autoSeq) {
                    detectedNum = candNum;
                    remainderText = nM.group(2).trim();
                }
            }

            if (detectedNum != null) {
                if (!currentBlock.isEmpty()) {
                    addParsedBlock(results, currentNumber > 0 ? currentNumber : autoSeq - 1, currentBlock, currentAnswer, hasChoices);
                    currentBlock.clear();
                    currentAnswer = "";
                    hasChoices = false;
                }
                currentNumber = detectedNum;
                autoSeq = detectedNum + 1;
                if (remainderText != null && !remainderText.isEmpty()) {
                    if (choiceLine.matcher(remainderText).matches()) {
                        hasChoices = true;
                    }
                    currentBlock.add(remainderText);
                }
            } else {
                if (currentNumber == 0 && currentBlock.isEmpty()) {
                    currentNumber = autoSeq++;
                }
                if (choiceLine.matcher(line).matches()) {
                    hasChoices = true;
                }
                currentBlock.add(line);
            }
        }

        if (!currentBlock.isEmpty()) {
            addParsedBlock(results, currentNumber > 0 ? currentNumber : autoSeq - 1, currentBlock, currentAnswer, hasChoices);
        }

        return results;
    }

    private void addParsedBlock(List<ParsedQuestion> results, int questionNumber, List<String> blockLines, String answer, boolean hasChoices) {
        String content = String.join(" ", blockLines).trim().replaceAll("\\s+", " ");
        if (content.isEmpty()) {
            return;
        }
        boolean isFill = !hasChoices && (content.contains("____") || content.contains("...") || answer.length() > 2);
        String qType = hasChoices ? "MULTIPLE_CHOICE" : (isFill ? "FILL_BLANK" : "MULTIPLE_CHOICE");
        String finalAns = cleanAnswerValue(answer);
        results.add(new ParsedQuestion(questionNumber, content, qType, finalAns));
    }

    private static class ParsedQuestion {
        final int questionNumber;
        final String content;
        final String questionType;
        String correctAnswer;

        ParsedQuestion(int questionNumber, String content, String questionType, String correctAnswer) {
            this.questionNumber = questionNumber;
            this.content = content;
            this.questionType = questionType;
            this.correctAnswer = correctAnswer;
        }
    }

    private TeacherContext resolveTeacherContext(Principal principal) {
        String loginName = (principal != null && principal.getName() != null)
                ? principal.getName()
                : "teacher";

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
                if (u.length > 0 && u[0] != null) {
                    teacherId = ((Number) u[0]).intValue();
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
        } catch (Exception ignored) {
        }

        if (teacherId == null) {
            try {
                List fallback = entityManager.createNativeQuery(
                                "SELECT id_user, full_name, email, phone FROM users WHERE username = :login OR email = :login LIMIT 1"
                        )
                        .setParameter("login", loginName)
                        .getResultList();
                if (fallback != null && !fallback.isEmpty()) {
                    Object[] u = (Object[]) fallback.get(0);
                    if (u[0] != null) teacherId = ((Number) u[0]).intValue();
                    if (u[1] != null && !String.valueOf(u[1]).trim().isEmpty()) fullName = String.valueOf(u[1]);
                    if (u[2] != null) email = String.valueOf(u[2]);
                    if (u[3] != null) phone = String.valueOf(u[3]);
                }
            } catch (Exception ignored) {
            }
        }

        String initial = fullName.trim().isEmpty()
                ? "T"
                : fullName.trim().substring(0, 1).toUpperCase(Locale.ROOT);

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
        model.addAttribute("headerNotifications", Collections.emptyList());
        model.addAttribute("unreadNotificationsCount", 0);
    }

    private static class RowMap extends LinkedHashMap {
    }

    private static class RowList extends ArrayList<RowMap> {
    }

    private static class TeacherContext {
        final String loginName;
        final String fullName;
        final String initial;
        final Integer teacherId;
        final String email;
        final String phone;
        final String gender;
        final String avatar;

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