package com.smartedu.smartedu.teacher.controller;

import com.smartedu.smartedu.teacher.repository.AssignmentRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.Principal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Controller
@RequestMapping("/teacher")
public class TeacherLessonController {

    @org.springframework.beans.factory.annotation.Autowired
    private com.smartedu.smartedu.examination.service.ExamScheduleSync examScheduleSync;

    @org.springframework.beans.factory.annotation.Autowired
    private com.smartedu.smartedu.notification.service.AppNotificationService notificationService;


    private final AssignmentRepository assignmentRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @PersistenceContext
    private EntityManager entityManager;

    public TeacherLessonController(AssignmentRepository assignmentRepository) {
        this.assignmentRepository = assignmentRepository;
    }

    @GetMapping("/class-detail")
    public String classDetail(@RequestParam(value = "classId", required = false) Integer classId,
                              @RequestParam(value = "subjectId", required = false) Integer subjectId,
                              @RequestParam(value = "view", required = false, defaultValue = "lessons") String view,
                              @RequestParam(value = "examCategory", required = false) String examCategory,
                              @RequestParam(value = "editLessonId", required = false) Long editLessonId,
                              @RequestParam(value = "editExamId", required = false) Long editExamId,
                              HttpSession session,
                              Model model,
                              Principal principal) {
        TeacherContext ctx = resolveTeacherContext(principal);

        // Địa chỉ trang có thể thiếu subjectId (vd. quay về từ ngân hàng câu hỏi): tự lấy môn giáo viên dạy ở lớp này
        if (subjectId == null && classId != null && ctx.teacherId != null) {
            subjectId = resolveSubjectForClass(ctx.teacherId, classId);
        }

        RowMap classInfo = buildClassInfo(ctx, classId, subjectId);
        RowList students = loadStudentsByClassId(classId);
        classInfo.put("studentCount", students.size());
        RowList studentScoresList = classId != null ? buildGradebookForClass(classId, subjectId, students) : new RowList();

        RowList lessons = new RowList();
        RowList exams = new RowList();
        RowList curriculumItems = new RowList();
        RowMap editingLesson = null;
        RowMap editingExam = null;
        int nextLessonOrder = 1;
        int maxQuiz15Order = 0;
        int maxMidtermOrder = 0;
        Map<String, RowMap> existingExamByCategory = new LinkedHashMap<>();

        if (ctx.teacherId != null && classId != null) {
            int effSubjectId = subjectId != null ? subjectId : 0;
            nextLessonOrder = resolveLessonOrderBeforeUpcomingExams(classId, subjectId, null);

            Map<Long, RowList> hwFilesByHwId = loadHomeworkFilesMap(siblingClassIds(classId, subjectId));
            Map<Long, RowList> videosByLesson = new HashMap<>();
            Map<Long, RowList> docsByLesson = new HashMap<>();
            loadMaterialsMaps(videosByLesson, docsByLesson);
            Map<Long, RowList> hwsByLesson = loadHomeworksByLessonMap(siblingClassIds(classId, subjectId), hwFilesByHwId);

            try {
                List rawLessons = entityManager.createNativeQuery(
                        "SELECT id_lesson, lesson_order, title, summary, content, created_at "
                                + "FROM teacher_lessons "
                                + "WHERE class_id IN (:classIds) AND (:subjId = 0 OR subject_id = :subjId) "
                                + "ORDER BY created_at ASC, id_lesson ASC"
                ).setParameter("classIds", siblingClassIds(classId, subjectId)).setParameter("subjId", effSubjectId).getResultList();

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
                    cItem.put("sortDate", toSortDate(r.length > 5 ? r[5] : null));
                    cItem.put("sortOrder", ord);
                    cItem.put("seqId", lId);
                    cItem.put("badge", "Bài học #" + ord);
                    cItem.put("title", "Bài " + ord + ": " + title);
                    cItem.put("meta", !summary.isBlank() ? summary : "Bài giảng, tài liệu & bài tập (" + lHws.size() + " BT)");
                    cItem.put("statusLabel", "Xem & chấm bài tập");
                    cItem.put("lessonRef", lesson);
                    curriculumItems.add(cItem);
                }
            } catch (Exception ignored) {
            }

            // Đồng bộ giờ thi giữa kỳ / cuối kỳ theo lịch Academic (exam_schedules) để danh sách và thứ tự luôn đúng
            examScheduleSync.syncNow();
            if (subjectId != null && subjectId > 0) {
                for (String syncCat : List.of("MIDTERM", "FINAL")) {
                    try {
                        RowMap cfgSync = resolveAcademicExamConfig(classId, subjectId, syncCat);
                        Object at = cfgSync.get("scheduledAt");
                        if (at instanceof LocalDateTime atDt) {
                            final Integer syncClassId = classId;
                            final Integer syncSubjectId = subjectId;
                            final int syncDur = ((Number) cfgSync.get("durationMinutes")).intValue();
                            transactionTemplate.executeWithoutResult(txStatus -> entityManager.createNativeQuery(
                                            "UPDATE teacher_class_exams SET due_date = :due, duration_minutes = :dur "
                                                    + "WHERE class_id IN (:cIds) AND subject_id = :sId AND UPPER(exam_category) = :cat "
                                                    + "AND (due_date IS NULL OR due_date <> :due OR duration_minutes IS NULL OR duration_minutes <> :dur)")
                                    .setParameter("due", java.sql.Timestamp.valueOf(atDt))
                                    .setParameter("dur", syncDur)
                                    .setParameter("cIds", siblingClassIds(syncClassId, syncSubjectId))
                                    .setParameter("sId", syncSubjectId)
                                    .setParameter("cat", syncCat)
                                    .executeUpdate());
                        }
                    } catch (Exception ignored) {
                    }
                }
            }

            try {
                List rawExams = entityManager.createNativeQuery(
                        "SELECT id_exam, title, exam_category, duration_minutes, due_date, approval_status, display_order, notes, mcq_question_ids, fill_question_ids, created_at "
                                + "FROM teacher_class_exams "
                                + "WHERE class_id IN (:classIds) AND (:subjId = 0 OR subject_id = :subjId) "
                                + "ORDER BY CASE WHEN display_order > 0 THEN display_order ELSE id_exam END ASC, id_exam ASC"
                ).setParameter("classIds", siblingClassIds(classId, subjectId)).setParameter("subjId", effSubjectId).getResultList();

                for (Object raw : rawExams) {
                    Object[] r = (Object[]) raw;
                    long eId = ((Number) r[0]).longValue();
                    String cat = r[2] != null ? String.valueOf(r[2]).trim().toUpperCase(Locale.ROOT) : "QUIZ_15M";
                    int dur = r[3] != null ? ((Number) r[3]).intValue() : defaultDuration(cat);
                    String due = r[4] != null && !String.valueOf(r[4]).isBlank() ? String.valueOf(r[4]) : "-";
                    String status = r[5] != null ? String.valueOf(r[5]).trim().toUpperCase(Locale.ROOT) : "DRAFT";
                    int dispOrder = r[6] != null ? ((Number) r[6]).intValue() : 0;
                    int effectiveOrder = dispOrder > 0 ? dispOrder : (int) eId;
                    String notesVal = r.length > 7 && r[7] != null ? String.valueOf(r[7]) : "";
                    String mcqCsv = r.length > 8 && r[8] != null ? String.valueOf(r[8]) : "";
                    String fillCsv = r.length > 9 && r[9] != null ? String.valueOf(r[9]) : "";
                    boolean needsApproval = "MIDTERM".equals(cat) || "FINAL".equals(cat);
                    boolean isAssigned = "ASSIGNED".equals(status);
                    boolean isApprovedForStudent = !needsApproval
                            || "APPROVED".equals(status)
                            || "ACTIVE".equals(status)
                            || isAssigned;

                    int mcqCount = parseCsvIds(mcqCsv).size();
                    int fillCount = "QUIZ_15M".equals(cat) ? 0 : parseCsvIds(fillCsv).size();

                    if ("QUIZ_15M".equals(cat)) maxQuiz15Order = Math.max(maxQuiz15Order, effectiveOrder);
                    else if ("MIDTERM".equals(cat)) maxMidtermOrder = Math.max(maxMidtermOrder, effectiveOrder);

                    String qParams = "&classId=" + classId + (subjectId != null ? "&subjectId=" + subjectId : "");
                    RowMap ex = new RowMap();
                    ex.put("id", eId);
                    ex.put("title", r[1] != null ? String.valueOf(r[1]) : "-");
                    ex.put("examCategory", cat);
                    ex.put("categoryLabel", categoryLabel(cat));
                    ex.put("durationMinutes", dur);
                    ex.put("dueDate", due);
                    ex.put("dueDateInput", toDateTimeLocalInput(due));
                    ex.put("notes", notesVal);
                    ex.put("mcqQuestionIds", mcqCsv);
                    ex.put("fillQuestionIds", fillCsv);
                    ex.put("mcqCount", mcqCount);
                    ex.put("fillCount", fillCount);
                    ex.put("totalQuestionCount", mcqCount + fillCount);
                    ex.put("displayOrder", effectiveOrder);
                    ex.put("approvalStatus", status);
                    ex.put("approvalStatusLabel", approvalStatusLabel(cat, status));
                    ex.put("requiresAcademicApproval", needsApproval);
                    ex.put("canAssignToStudents", isApprovedForStudent);
                    ex.put("scoresUrl", "/teacher/class-detail/exam/" + eId + "?" + qParams.substring(1));
                    ex.put("editUrl", "/teacher/class-detail/exams/" + eId + "/edit?" + qParams.substring(1));
                    ex.put("deleteUrl", "/teacher/class-detail/exams/" + eId + "/delete");
                    ex.put("submitApprovalUrl", "/teacher/class-detail/exams/" + eId + "/request-approval");
                    exams.add(ex);
                    existingExamByCategory.putIfAbsent(cat, ex);

                    if (editExamId != null && editExamId.equals(eId)) {
                        editingExam = ex;
                    }

                    // Luôn hiển thị bài kiểm tra trong danh sách; trạng thái quyết định nút Giao bài / Gửi yêu cầu
                    {
                        RowMap cItem = new RowMap();
                        cItem.put("kind", "EXAM");
                        LocalDateTime examDate = parseFlexibleDateTime("-".equals(due) ? null : due);
                        cItem.put("sortDate", examDate != null ? examDate : toSortDate(r.length > 10 ? r[10] : null));
                        cItem.put("sortOrder", effectiveOrder);
                        cItem.put("seqId", eId);
                        cItem.put("badge", categoryLabel(cat));
                        cItem.put("title", String.valueOf(ex.get("title")));
                        LocalDateTime startDt = parseFlexibleDateTime("-".equals(due) ? null : due);
                        String startText = startDt != null ? startDt.format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")) : "chưa đặt";
                        String endText = startDt != null ? startDt.plusMinutes(dur).format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")) : "";
                        cItem.put("id", eId);
                        cItem.put("examCategory", cat);
                        cItem.put("approvalStatus", status);
                        cItem.put("assigned", isAssigned);
                        cItem.put("canAssign", isApprovedForStudent);
                        cItem.put("requestedApproval", status.startsWith("PENDING"));
                        cItem.put("canEdit", !isAssigned);
                        cItem.put("durationMinutes", dur);
                        cItem.put("startTime", startText);
                        cItem.put("endTime", endText);
                        // Nhãn thời gian giống bên học sinh: Sắp diễn ra / Đang diễn ra
                        if (startDt != null) {
                            LocalDateTime nowDt = LocalDateTime.now();
                            if (nowDt.isBefore(startDt)) {
                                cItem.put("timeStateText", "Sắp diễn ra");
                                cItem.put("timeStateClass", "upcoming");
                            } else if (nowDt.isBefore(startDt.plusMinutes(dur))) {
                                cItem.put("timeStateText", "Đang diễn ra");
                                cItem.put("timeStateClass", "ongoing");
                            }
                        }
                        cItem.put("assignUrl", "/teacher/class-detail/exams/" + eId + "/assign");
                        cItem.put("meta", "Thời lượng: " + dur + " phút · Bắt đầu: " + startText
                                + (endText.isEmpty() ? "" : " · Kết thúc: " + endText)
                                + " · Trạng thái: " + (isAssigned ? "Đã giao" : (status.startsWith("PENDING") ? "Chờ Academic duyệt" : "Chưa giao")));
                        cItem.put("statusLabel", approvalStatusLabel(cat, status));
                        cItem.put("scoresUrl", ex.get("scoresUrl"));
                        cItem.put("editUrl", ex.get("editUrl"));
                        cItem.put("deleteUrl", ex.get("deleteUrl"));
                        cItem.put("examRef", ex);
                        curriculumItems.add(cItem);
                    }
                }
            } catch (Exception ignored) {
            }

            // Sắp xếp theo ngày: bài học theo ngày tạo, bài kiểm tra theo thời gian bắt đầu.
            // Cùng thời điểm thì bài học đứng trước bài kiểm tra.
            curriculumItems.sort(Comparator
                    .comparing((RowMap m) -> (LocalDateTime) m.get("sortDate"),
                            Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparingInt(m -> "LESSON".equals(m.get("kind")) ? 0 : 1)
                    .thenComparingLong(m -> (Long) m.getOrDefault("seqId", 0L)));
            int stt = 0;
            int lessonNo = 0;
            for (RowMap item : curriculumItems) {
                stt++;
                item.put("stt", stt);
                item.put("sortOrder", stt);
                if ("LESSON".equals(item.get("kind"))) {
                    lessonNo++;
                    RowMap lessonRef = (RowMap) item.get("lessonRef");
                    String lTitle = lessonRef != null ? String.valueOf(lessonRef.get("title")) : "-";
                    item.put("badge", "#" + stt + " · Bài học");
                    item.put("title", "Bài " + lessonNo + ": " + lTitle);
                    if (lessonRef != null) lessonRef.put("lessonNumber", lessonNo);
                } else {
                    item.put("badge", "#" + stt + " · " + item.get("badge"));
                    RowMap examRef = (RowMap) item.get("examRef");
                    if (examRef != null) examRef.put("displayOrder", stt);
                }
            }
        }

        String normalizedView = (view != null && !view.isBlank()) ? view.trim().toLowerCase(Locale.ROOT) : "lessons";
        String initialCategory = (examCategory != null && !examCategory.isBlank())
                ? examCategory.trim().toUpperCase(Locale.ROOT)
                : ("create-midterm".equals(normalizedView) ? "MIDTERM"
                : ("create-final".equals(normalizedView) ? "FINAL" : "QUIZ_15M"));

        if (editingExam != null && editingExam.get("examCategory") != null) {
            initialCategory = String.valueOf(editingExam.get("examCategory"));
        } else if (("create-quiz15".equals(normalizedView) || "create-midterm".equals(normalizedView) || "create-final".equals(normalizedView))
                && existingExamByCategory.containsKey(initialCategory)) {
            // Đã có bài cùng loại: mở lại bài đó để chỉnh sửa, không tạo bài mới
            editingExam = existingExamByCategory.get(initialCategory);
        }

        RowMap cfgQuiz15 = resolveAcademicExamConfig(classId, subjectId, "QUIZ_15M");
        RowMap cfgMidterm = resolveAcademicExamConfig(classId, subjectId, "MIDTERM");
        RowMap cfgFinal = resolveAcademicExamConfig(classId, subjectId, "FINAL");
        if (existingExamByCategory.containsKey("QUIZ_15M")) cfgQuiz15.put("durationMinutes", existingExamByCategory.get("QUIZ_15M").get("durationMinutes"));
        // Giữa kỳ / cuối kỳ: luôn lấy thời lượng theo cấu hình Academic (exam_schedules)

        int suggestedMidtermOrder = Math.max(nextLessonOrder, maxQuiz15Order) + 1;
        int suggestedFinalOrder = Math.max(suggestedMidtermOrder, maxMidtermOrder) + 1;

        List<Integer> draftSelectedIds = getSessionSelectedQuestionIds(session, classId, subjectId, initialCategory);
        List<String> draftMcqIds = new ArrayList<>();
        List<String> draftFillIds = new ArrayList<>();

        if (draftSelectedIds.isEmpty() && editingExam != null) {
            draftMcqIds.addAll(parseCsvIds(String.valueOf(editingExam.getOrDefault("mcqQuestionIds", ""))));
            if (!"QUIZ_15M".equals(initialCategory)) {
                draftFillIds.addAll(parseCsvIds(String.valueOf(editingExam.getOrDefault("fillQuestionIds", ""))));
            }
        } else if (!draftSelectedIds.isEmpty()) {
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
                    if ("FILL_BLANK".equals(qType) && !"QUIZ_15M".equals(initialCategory)) {
                        draftFillIds.add(idStr);
                    } else if (!"FILL_BLANK".equals(qType)) {
                        draftMcqIds.add(idStr);
                    }
                }
            } catch (Exception ignored) {
            }
        }

        Object flashMcqObj = model.asMap().get("preselectedMcqIds");
        Object flashFillObj = model.asMap().get("preselectedFillIds");
        if (draftMcqIds.isEmpty() && flashMcqObj != null && !String.valueOf(flashMcqObj).isBlank()) {
            draftMcqIds.addAll(parseCsvIds(String.valueOf(flashMcqObj)));
        }
        if (draftFillIds.isEmpty() && flashFillObj != null && !String.valueOf(flashFillObj).isBlank() && !"QUIZ_15M".equals(initialCategory)) {
            draftFillIds.addAll(parseCsvIds(String.valueOf(flashFillObj)));
        }

        int reqMcqCount = (editingExam != null && ((Integer) editingExam.getOrDefault("mcqCount", 0)) > 0)
                ? maxMcqForCategory(initialCategory) : maxMcqForCategory(initialCategory);
        int reqFillCount = (editingExam != null && !"QUIZ_15M".equals(initialCategory) && ((Integer) editingExam.getOrDefault("fillCount", 0)) > 0)
                ? maxFillForCategory(initialCategory) : maxFillForCategory(initialCategory);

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
        model.addAttribute("editingExam", editingExam);
        model.addAttribute("existingExamsByCategory", new LinkedHashMap<>(existingExamByCategory));
        model.addAttribute("hasLessons", !lessons.isEmpty());
        model.addAttribute("questionCatalog", loadQuestionCatalog(subjectId));
        String subjNameForTitle = classInfo.get("subjectName") != null ? String.valueOf(classInfo.get("subjectName")) : "";
        String titleSuffix = (subjNameForTitle.isBlank() || "-".equals(subjNameForTitle)) ? "" : " - " + subjNameForTitle;
        model.addAttribute("defaultExamTitle", categoryLabel(initialCategory) + titleSuffix);
        model.addAttribute("quiz15Assigned", isCategoryAssigned(existingExamByCategory, "QUIZ_15M"));
        model.addAttribute("midtermAssigned", isCategoryAssigned(existingExamByCategory, "MIDTERM"));
        model.addAttribute("finalAssigned", isCategoryAssigned(existingExamByCategory, "FINAL"));
        model.addAttribute("pendingApprovalExams", exams.stream()
                .filter(e -> Boolean.TRUE.equals(e.get("requiresAcademicApproval")) && !Boolean.TRUE.equals(e.get("canAssignToStudents")))
                .toList());
        model.addAttribute("classInfo", classInfo);
        model.addAttribute("students", students);
        model.addAttribute("studentScoresList", studentScoresList);
        model.addAttribute("lessons", lessons);
        model.addAttribute("exams", exams);
        model.addAttribute("hwBankQuestions", loadHomeworkBank(subjectId));
        model.addAttribute("curriculumItems", curriculumItems);
        model.addAttribute("draftSelectedQuestionIds", draftSelectedIds);
        model.addAttribute("draftMcqIdsCsv", String.join(",", draftMcqIds));
        model.addAttribute("draftFillIdsCsv", String.join(",", draftFillIds));
        model.addAttribute("selectedMcqCount", draftMcqIds.size());
        model.addAttribute("selectedFillCount", draftFillIds.size());
        model.addAttribute("reqMcqCount", reqMcqCount);
        model.addAttribute("reqFillCount", reqFillCount);
        model.addAttribute("missingQuestionsWarning", (draftMcqIds.size() < reqMcqCount) || (draftFillIds.size() < reqFillCount));
        model.addAttribute("overLimitQuestionsWarning", (draftMcqIds.size() > reqMcqCount) || (draftFillIds.size() > reqFillCount));

        return "teacher/class-detail";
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
                if ("VIDEO".equalsIgnoreCase(type)) videos.add(item);
                else documents.add(item);
            }
        } catch (Exception ignored) {
        }

        ensureHomeworkEndDateColumn();
        RowList homeworks = new RowList();
        try {
            List rawHws = entityManager.createNativeQuery(
                            "SELECT id_homework, title, description, due_date, end_date "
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
                item.put("endDate", h.length > 4 && h[4] != null && !String.valueOf(h[4]).isBlank() ? String.valueOf(h[4]) : "Không giới hạn");
                item.put("files", hwFiles);
                java.time.LocalDateTime hwEnd = reopenToLdt(h.length > 4 ? h[4] : null);
                if (hwEnd == null) {
                    java.time.LocalDateTime hwStart = reopenToLdt(h[3]);
                    hwEnd = hwStart != null ? hwStart.plusDays(7) : null;
                }
                item.put("closed", hwEnd != null && java.time.LocalDateTime.now().isAfter(hwEnd));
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
                subByKey.put(s[1] + "_" + s[2], s);
            }
        } catch (Exception ignored) {
        }

        ensureHomeworkReopenTable();
        Map<String, java.time.LocalDateTime> reopenByKey = new HashMap<>();
        try {
            List rawReopen = entityManager.createNativeQuery(
                            "SELECT r.homework_id, r.student_id, r.reopened_until FROM teacher_homework_reopens r "
                                    + "JOIN teacher_lesson_homeworks h ON h.id_homework = r.homework_id "
                                    + "WHERE h.lesson_id = :lId AND r.reopened_until > NOW()")
                    .setParameter("lId", lessonId)
                    .getResultList();
            for (Object raw : rawReopen) {
                Object[] r = (Object[]) raw;
                reopenByKey.put(r[0] + "_" + r[1], reopenToLdt(r[2]));
            }
        } catch (Exception ignored) {
        }

        RowList homeworkGroups = new RowList();
        for (RowMap hw : homeworks) {
            Long hwId = (Long) hw.get("id");
            RowList studentSubmissions = new RowList();
            int submittedCount = 0;
            int gradedCount = 0;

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
                if (hasSubmitted) submittedCount++;
                if (scoreVal != null) gradedCount++;

                RowMap row = new RowMap();
                row.put("submissionId", subId);
                row.put("homeworkId", hwId);
                row.put("studentId", stuId);
                row.put("username", stu.get("username"));
                row.put("fullName", stu.get("fullName"));
                row.put("email", stu.get("email"));
                row.put("hasSubmitted", hasSubmitted);
                row.put("submissionStatus", scoreVal != null ? "Đã chấm điểm" : (hasSubmitted ? "Đã nộp bài" : "Chưa nộp"));
                row.put("fileName", !fileName.isBlank() ? fileName : "Chưa có tệp");
                row.put("hasFile", !storedFile.isBlank());
                row.put("viewUrl", subId != null ? "/teacher/class-detail/submissions/" + subId + "/view" : "");
                row.put("submissionNote", note);
                row.put("score", scoreVal != null ? formatScore(scoreVal) : "");
                row.put("feedback", feedback);
                row.put("submittedAt", !submittedAt.isBlank() ? submittedAt : "-");
                java.time.LocalDateTime reopenUntil = reopenByKey.get(hwId + "_" + stuId);
                boolean hwClosed = Boolean.TRUE.equals(hw.get("closed"));
                row.put("reopened", reopenUntil != null);
                row.put("reopenUntil", reopenUntil != null
                        ? reopenUntil.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")) : "");
                row.put("canReopen", reopenUntil == null && (scoreVal != null || (hwClosed && !hasSubmitted)));
                if (reopenUntil != null) {
                    row.put("submissionStatus", "Đã mở cho nộp lại");
                }
                studentSubmissions.add(row);
            }

            RowMap group = new RowMap();
            group.put("homework", hw);
            group.put("submittedCount", submittedCount);
            group.put("gradedCount", gradedCount);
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

    /** Giá trị gốc của tham số (không tách theo dấu phẩy như khi Spring đổi 1 chuỗi thành List). */
    private static List<String> rawParams(jakarta.servlet.http.HttpServletRequest request, String name, List<String> fallback) {
        String[] vals = request.getParameterValues(name);
        return vals != null ? new ArrayList<>(java.util.Arrays.asList(vals)) : fallback;
    }

    /** Câu hỏi trong ngân hàng của môn để giáo viên chọn làm bài tập về nhà tự chấm. */
    private List<Map<String, Object>> loadHomeworkBank(Integer subjectId) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (subjectId == null) return out;
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT id_question, question_type, content FROM questions WHERE subject_id = :sId "
                                    + "ORDER BY id_question DESC LIMIT 1000")
                    .setParameter("sId", subjectId).getResultList();
            for (Object raw : rows) {
                Object[] r = (Object[]) raw;
                String text = r[2] != null ? String.valueOf(r[2]) : "";
                text = text.replaceAll("\\[img:[^\\]]+\\]", "(hình) ").replaceAll("\\[audio:[^\\]]+\\]", "(âm thanh) ")
                        .replaceAll("\\s+", " ").trim();
                if (text.length() > 140) text = text.substring(0, 140) + "…";
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", ((Number) r[0]).intValue());
                m.put("type", r[1] != null ? String.valueOf(r[1]).trim().toUpperCase() : "MULTIPLE_CHOICE");
                m.put("text", text);
                out.add(m);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    @PostMapping("/class-detail/submissions/grade")
    @Transactional
    public String gradeSingleSubmission(@RequestParam("lessonId") Long lessonId,
                                        @RequestParam("classId") Integer classId,
                                        @RequestParam(value = "subjectId", required = false) Integer subjectId,
                                        @RequestParam(value = "submissionId", required = false) Long submissionId,
                                        @RequestParam("homeworkId") Long homeworkId,
                                        @RequestParam("studentId") Integer studentId,
                                        @RequestParam("score") String rawScore,
                                        @RequestParam(value = "feedback", required = false) String feedback,
                                        RedirectAttributes ra) {
        try {
            String normalizedScore = rawScore != null ? rawScore.trim().replace(',', '.') : "";
            double clamped = Math.max(0.0, Math.min(10.0, Double.parseDouble(normalizedScore)));
            String fb = feedback != null ? feedback.trim() : "";

            closeReopenIfScoreChanged(submissionId, homeworkId, studentId, clamped);
            if (submissionId != null) {
                entityManager.createNativeQuery(
                                "UPDATE teacher_homework_submissions SET score = :score, feedback = :feedback WHERE id_submission = :id"
                        )
                        .setParameter("score", clamped)
                        .setParameter("feedback", fb)
                        .setParameter("id", submissionId)
                        .executeUpdate();
            } else {
                entityManager.createNativeQuery(
                                "INSERT INTO teacher_homework_submissions (lesson_id, homework_id, student_id, score, feedback, submitted_at) "
                                        + "VALUES (:lId, :hwId, :stuId, :score, :feedback, NOW())"
                        )
                        .setParameter("lId", lessonId)
                        .setParameter("hwId", homeworkId)
                        .setParameter("stuId", studentId)
                        .setParameter("score", clamped)
                        .setParameter("feedback", fb)
                        .executeUpdate();
            }
            ra.addFlashAttribute("flashSuccess", "Đã chấm điểm (" + formatScore(clamped) + ") cho học sinh.");
        } catch (Exception ex) {
            ra.addFlashAttribute("flashError", "Không thể chấm điểm bài tập: " + ex.getMessage());
        }
        return "redirect:/teacher/class-detail/lesson/" + lessonId + "?classId=" + classId
                + (subjectId != null ? "&subjectId=" + subjectId : "");
    }

    @PostMapping("/class-detail/submissions/reopen")
    @Transactional
    public String reopenHomework(@RequestParam("lessonId") Long lessonId,
                                 @RequestParam(value = "classId", required = false) Integer classId,
                                 @RequestParam(value = "subjectId", required = false) Integer subjectId,
                                 @RequestParam("reopenKey") String reopenKey,
                                 Principal principal, RedirectAttributes ra) {
        String back = "redirect:/teacher/class-detail/lesson/" + lessonId
                + "?classId=" + (classId != null ? classId : "")
                + (subjectId != null ? "&subjectId=" + subjectId : "");
        Long hwId;
        Integer stuId;
        try {
            String[] parts = reopenKey.split("_");
            hwId = Long.valueOf(parts[0]);
            stuId = Integer.valueOf(parts[1]);
        } catch (Exception ex) {
            ra.addFlashAttribute("flashError", "Không xác định được học sinh cần mở bài.");
            return back;
        }
        try {
            Number owned = (Number) entityManager.createNativeQuery(
                            "SELECT COUNT(*) FROM teacher_lesson_homeworks WHERE id_homework = :hwId AND lesson_id = :lId")
                    .setParameter("hwId", hwId).setParameter("lId", lessonId).getSingleResult();
            if (owned == null || owned.longValue() == 0) {
                ra.addFlashAttribute("flashError", "Bài tập không thuộc bài học này.");
                return back;
            }
            ensureHomeworkReopenTable();
            java.time.LocalDateTime until = java.time.LocalDateTime.now().plusDays(7);
            entityManager.createNativeQuery("DELETE FROM teacher_homework_reopens WHERE homework_id = :hwId AND student_id = :stId")
                    .setParameter("hwId", hwId).setParameter("stId", stuId).executeUpdate();
            entityManager.createNativeQuery(
                            "INSERT INTO teacher_homework_reopens (homework_id, student_id, reopened_until, created_at) "
                                    + "VALUES (:hwId, :stId, :until, NOW())")
                    .setParameter("hwId", hwId).setParameter("stId", stuId)
                    .setParameter("until", java.sql.Timestamp.valueOf(until)).executeUpdate();
            try {
                notificationService.notifyUser(stuId, "Bài tập được mở nộp lại",
                        com.smartedu.smartedu.notification.service.AppNotificationService.withLink("Giáo viên đã mở cho bạn nộp lại bài tập đến "
                                        + until.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")) + ".",
                                "/student/lesson?lessonId=" + lessonId));
            } catch (Exception ignored) {
            }
            ra.addFlashAttribute("flashSuccess", "Đã mở cho học sinh nộp lại bài đến "
                    + until.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")) + ".");
        } catch (Exception ex) {
            ra.addFlashAttribute("flashError", "Không mở được bài: " + ex.getMessage());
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

    private static java.time.LocalDateTime reopenToLdt(Object v) {
        if (v == null) return null;
        if (v instanceof java.time.LocalDateTime ldt) return ldt;
        if (v instanceof java.sql.Timestamp ts) return ts.toLocalDateTime();
        if (v instanceof java.util.Date d) return new java.sql.Timestamp(d.getTime()).toLocalDateTime();
        String t = String.valueOf(v).trim().replace('T', ' ');
        if (t.isEmpty()) return null;
        try {
            if (t.length() == 16) t = t + ":00";
            if (t.length() > 19) t = t.substring(0, 19);
            return java.time.LocalDateTime.parse(t, java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        } catch (Exception ex) {
            return null;
        }
    }

    /**
     * Giáo viên lưu điểm (chấm lại hoặc đổi điểm) cho học sinh đang được mở nộp lại: đóng quyền nộp lại.
     * Bên giáo viên hiện lại nút Mở, bên học sinh trạng thái thành Đóng.
     */
    private void closeReopenIfScoreChanged(Long submissionId, Long homeworkId, Integer studentId, double newScore) {
        try {
            Long hwId = homeworkId;
            Integer stId = studentId;
            Double oldScore = null;
            if (submissionId != null) {
                List<?> rows = entityManager.createNativeQuery(
                                "SELECT homework_id, student_id, score FROM teacher_homework_submissions WHERE id_submission = :id")
                        .setParameter("id", submissionId).getResultList();
                if (!rows.isEmpty()) {
                    Object[] r = (Object[]) rows.get(0);
                    if (r[0] != null) hwId = ((Number) r[0]).longValue();
                    if (r[1] != null) stId = ((Number) r[1]).intValue();
                    if (r[2] != null) oldScore = ((Number) r[2]).doubleValue();
                }
            }
            if (hwId == null || stId == null) return;
            ensureHomeworkReopenTable();
            entityManager.createNativeQuery("DELETE FROM teacher_homework_reopens WHERE homework_id = :hwId AND student_id = :stId")
                    .setParameter("hwId", hwId).setParameter("stId", stId).executeUpdate();
        } catch (Exception ignored) {
        }
    }

    @PostMapping("/class-detail/submissions/batch-grade")
    @Transactional
    public String batchGradeSubmissions(@RequestParam("lessonId") Long lessonId,
                                        @RequestParam("classId") Integer classId,
                                        @RequestParam(value = "subjectId", required = false) Integer subjectId,
                                        @RequestParam(value = "submissionIds", required = false) List<Long> submissionIds,
                                        @RequestParam(value = "homeworkIds", required = false) List<Long> homeworkIds,
                                        @RequestParam(value = "studentIds", required = false) List<Integer> studentIds,
                                        @RequestParam(value = "scores", required = false) List<String> scores,
                                        @RequestParam(value = "feedbacks", required = false) List<String> feedbacks,
                                        RedirectAttributes ra) {
        try {
            int totalRows = Math.max(
                    submissionIds != null ? submissionIds.size() : 0,
                    studentIds != null ? studentIds.size() : 0
            );
            int updatedCount = 0;

            for (int i = 0; i < totalRows; i++) {
                Long subId = (submissionIds != null && i < submissionIds.size()) ? submissionIds.get(i) : null;
                Long hwId = (homeworkIds != null && i < homeworkIds.size()) ? homeworkIds.get(i) : null;
                Integer stuId = (studentIds != null && i < studentIds.size()) ? studentIds.get(i) : null;
                String rawScore = (scores != null && i < scores.size() && scores.get(i) != null)
                        ? scores.get(i).trim().replace(',', '.') : "";
                String fb = (feedbacks != null && i < feedbacks.size() && feedbacks.get(i) != null)
                        ? feedbacks.get(i).trim() : "";

                if (!rawScore.isBlank()) {
                    double clamped = Math.max(0.0, Math.min(10.0, Double.parseDouble(rawScore)));
                    closeReopenIfScoreChanged(subId, hwId, stuId, clamped);
                    if (subId != null) {
                        entityManager.createNativeQuery(
                                        "UPDATE teacher_homework_submissions SET score = :score, feedback = :feedback WHERE id_submission = :id"
                                )
                                .setParameter("score", clamped)
                                .setParameter("feedback", fb)
                                .setParameter("id", subId)
                                .executeUpdate();
                        updatedCount++;
                    } else if (hwId != null && stuId != null) {
                        entityManager.createNativeQuery(
                                        "INSERT INTO teacher_homework_submissions (lesson_id, homework_id, student_id, score, feedback, submitted_at) "
                                                + "VALUES (:lId, :hwId, :stuId, :score, :feedback, NOW())"
                                )
                                .setParameter("lId", lessonId)
                                .setParameter("hwId", hwId)
                                .setParameter("stuId", stuId)
                                .setParameter("score", clamped)
                                .setParameter("feedback", fb)
                                .executeUpdate();
                        updatedCount++;
                    }
                } else if (!fb.isBlank() && subId != null) {
                    entityManager.createNativeQuery(
                                    "UPDATE teacher_homework_submissions SET feedback = :feedback WHERE id_submission = :id"
                            )
                            .setParameter("feedback", fb)
                            .setParameter("id", subId)
                            .executeUpdate();
                    updatedCount++;
                }
            }

            ra.addFlashAttribute("flashSuccess", "Đã lưu điểm cho " + updatedCount + " bài tập của học sinh.");
        } catch (Exception ex) {
            ra.addFlashAttribute("flashError", "Không thể lưu điểm: " + ex.getMessage());
        }
        return "redirect:/teacher/class-detail/lesson/" + lessonId + "?classId=" + classId
                + (subjectId != null ? "&subjectId=" + subjectId : "");
    }

    /** Báo cho học sinh của mọi lớp cùng môn giáo viên dạy; nhấn thông báo mở trang bài học. */
    private void notifyStudentsNewLesson(long lessonId, Integer classId, Integer subjectId, String title, String content) {
        try {
            notificationService.notifyStudentsOfClasses(siblingClassIds(classId, subjectId), title,
                    com.smartedu.smartedu.notification.service.AppNotificationService.withLink(content, "/student/lesson?lessonId=" + lessonId));
        } catch (Exception ignored) {
        }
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
                               @RequestParam(value = "hwEndDates", required = false) List<String> hwEndDates,
                               @RequestParam(value = "hwDescriptions", required = false) List<String> hwDescriptions,
                               @RequestParam(value = "hwFileCounts", required = false) List<Integer> hwFileCounts,
                               @RequestParam(value = "hwFiles", required = false) List<MultipartFile> hwFiles,
                               jakarta.servlet.http.HttpServletRequest request,
                               Principal principal,
                               RedirectAttributes ra) {
        // Ô chữ có dấu phẩy: Spring tách một giá trị duy nhất thành nhiều phần tử, nên đọc thẳng giá trị gốc
        videoTitles = rawParams(request, "videoTitles", videoTitles);
        videoUrls = rawParams(request, "videoUrls", videoUrls);
        docNotes = rawParams(request, "docNotes", docNotes);
        hwTitles = rawParams(request, "hwTitles", hwTitles);
        hwDueDates = rawParams(request, "hwDueDates", hwDueDates);
        hwEndDates = rawParams(request, "hwEndDates", hwEndDates);
        hwDescriptions = rawParams(request, "hwDescriptions", hwDescriptions);

        TeacherContext ctx = resolveTeacherContext(principal);

        List<String> validVideoTitles = new ArrayList<>();
        List<String> validVideos = new ArrayList<>();
        collectValidVideos(videoTitles, videoUrls, validVideoTitles, validVideos);

        List<MultipartFile> allDocFiles = docFiles != null ? docFiles : Collections.emptyList();
        List<MultipartFile> allHwFiles = hwFiles != null ? hwFiles : Collections.emptyList();

        int totalSavedDocs = countValidDocGroups(docNotes, docFileCounts, allDocFiles);
        int totalSavedHws = countValidHwGroups(hwTitles, hwDescriptions, hwFileCounts, allHwFiles);

        if (totalSavedHws == 0) {
            ra.addFlashAttribute("flashError", "Mỗi bài học bắt buộc phải có ít nhất 1 bài tập về nhà.");
            return redirectDetail(classId, subjectId, "lessons", null);
        }
        if (validVideos.isEmpty() && totalSavedDocs == 0) {
            ra.addFlashAttribute("flashError", "Mỗi bài học phải có ít nhất 1 trong 2: video bài học hoặc tài liệu bài học.");
            return redirectDetail(classId, subjectId, "lessons", null);
        }

        int resolvedOrder = resolveLessonOrderBeforeUpcomingExams(classId, subjectId, lessonOrder);
        shiftItemsFromOrder(classId, subjectId, resolvedOrder);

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

            long lessonId = ((Number) entityManager.createNativeQuery("SELECT LAST_INSERT_ID()").getSingleResult()).longValue();

            saveLessonAttachments(lessonId, classId, subjectId,
                    validVideoTitles, validVideos,
                    docNotes, docFileCounts, allDocFiles,
                    hwTitles, hwDueDates, hwEndDates, hwDescriptions, hwFileCounts, allHwFiles);

            notifyStudentsNewLesson(lessonId, classId, subjectId, "Bài học mới: " + title.trim(),
                    "Giáo viên đã đăng bài học " + title.trim() + " kèm bài tập về nhà.");
            ra.addFlashAttribute("flashSuccess", "Đã tạo bài học (thứ tự #" + resolvedOrder + ") và lưu video, tài liệu, bài tập.");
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
                               @RequestParam(value = "hwEndDates", required = false) List<String> hwEndDates,
                               @RequestParam(value = "hwDescriptions", required = false) List<String> hwDescriptions,
                               @RequestParam(value = "hwFileCounts", required = false) List<Integer> hwFileCounts,
                               @RequestParam(value = "hwFiles", required = false) List<MultipartFile> hwFiles,
                               @RequestParam(value = "editVideoIds", required = false) List<Long> editVideoIds,
                               @RequestParam(value = "editVideoTitles", required = false) List<String> editVideoTitles,
                               @RequestParam(value = "editVideoUrls", required = false) List<String> editVideoUrls,
                               @RequestParam(value = "editDocIds", required = false) List<Long> editDocIds,
                               @RequestParam(value = "editDocNotes", required = false) List<String> editDocNotes,
                               @RequestParam(value = "editDocFileCounts", required = false) List<Integer> editDocFileCounts,
                               @RequestParam(value = "editDocFiles", required = false) List<MultipartFile> editDocFiles,
                               @RequestParam(value = "editHwIds", required = false) List<Long> editHwIds,
                               @RequestParam(value = "editHwTitles", required = false) List<String> editHwTitles,
                               @RequestParam(value = "editHwDescs", required = false) List<String> editHwDescs,
                               @RequestParam(value = "editHwEnds", required = false) List<String> editHwEnds,
                               @RequestParam(value = "editHwFileCounts", required = false) List<Integer> editHwFileCounts,
                               @RequestParam(value = "editHwFiles", required = false) List<MultipartFile> editHwFiles,
                               jakarta.servlet.http.HttpServletRequest request,
                               RedirectAttributes ra) {
        // Ô chữ có dấu phẩy: Spring tách một giá trị duy nhất thành nhiều phần tử, nên đọc thẳng giá trị gốc
        videoTitles = rawParams(request, "videoTitles", videoTitles);
        videoUrls = rawParams(request, "videoUrls", videoUrls);
        docNotes = rawParams(request, "docNotes", docNotes);
        hwTitles = rawParams(request, "hwTitles", hwTitles);
        hwDueDates = rawParams(request, "hwDueDates", hwDueDates);
        hwEndDates = rawParams(request, "hwEndDates", hwEndDates);
        hwDescriptions = rawParams(request, "hwDescriptions", hwDescriptions);
        editVideoTitles = rawParams(request, "editVideoTitles", editVideoTitles);
        editVideoUrls = rawParams(request, "editVideoUrls", editVideoUrls);
        editDocNotes = rawParams(request, "editDocNotes", editDocNotes);
        editHwTitles = rawParams(request, "editHwTitles", editHwTitles);
        editHwDescs = rawParams(request, "editHwDescs", editHwDescs);
        editHwEnds = rawParams(request, "editHwEnds", editHwEnds);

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

            deleteUnkeptMaterials(lessonId, keepMaterialIds);
            deleteUnkeptHomeworks(lessonId, keepHomeworkIds);
            applyExistingItemEdits(lessonId,
                    editVideoIds, editVideoTitles, editVideoUrls,
                    editDocIds, editDocNotes, editDocFileCounts, editDocFiles,
                    editHwIds, editHwTitles, editHwDescs, editHwEnds, editHwFileCounts, editHwFiles);

            List<String> validVideoTitles = new ArrayList<>();
            List<String> validVideos = new ArrayList<>();
            collectValidVideos(videoTitles, videoUrls, validVideoTitles, validVideos);

            List<MultipartFile> allDocFiles = docFiles != null ? docFiles : Collections.emptyList();
            List<MultipartFile> allHwFiles = hwFiles != null ? hwFiles : Collections.emptyList();

            saveLessonAttachments(lessonId, classId, subjectId,
                    validVideoTitles, validVideos,
                    docNotes, docFileCounts, allDocFiles,
                    hwTitles, hwDueDates, hwEndDates, hwDescriptions, hwFileCounts, allHwFiles);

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

            int newHwCount = countValidHwGroups(hwTitles, hwDescriptions, hwFileCounts, hwFiles != null ? hwFiles : Collections.emptyList());
            if (newHwCount > 0) {
                notifyStudentsNewLesson(lessonId, classId, subjectId, "Bài tập mới: " + title.trim(),
                        "Giáo viên đã thêm " + newHwCount + " bài tập về nhà vào bài học " + title.trim() + ".");
            }
            ra.addFlashAttribute("flashSuccess", "Đã cập nhật đầy đủ thông tin, tệp và nội dung bài học.");
        } catch (Exception ex) {
            ra.addFlashAttribute("flashError", "Không thể cập nhật bài học: " + ex.getMessage());
        }
        return redirectDetail(classId, subjectId, "lessons", null);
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

    // ==================== HELPER METHODS ====================

    private void collectValidVideos(List<String> videoTitles, List<String> videoUrls,
                                    List<String> outTitles, List<String> outUrls) {
        int vSize = Math.max(videoTitles != null ? videoTitles.size() : 0, videoUrls != null ? videoUrls.size() : 0);
        for (int i = 0; i < vSize; i++) {
            String vTitle = (videoTitles != null && i < videoTitles.size() && videoTitles.get(i) != null)
                    ? videoTitles.get(i).trim() : "";
            String vUrl = (videoUrls != null && i < videoUrls.size() && videoUrls.get(i) != null)
                    ? videoUrls.get(i).trim() : "";
            if (!vTitle.isBlank() || !vUrl.isBlank()) {
                outTitles.add(!vTitle.isBlank() ? vTitle : vUrl);
                outUrls.add(vUrl);
            }
        }
    }

    private int countValidDocGroups(List<String> docNotes, List<Integer> docFileCounts, List<MultipartFile> allDocFiles) {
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
        return totalSavedDocs;
    }

    private int countValidHwGroups(List<String> hwTitles, List<String> hwDescriptions,
                                   List<Integer> hwFileCounts, List<MultipartFile> allHwFiles) {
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
                if (mf != null && !mf.isEmpty()) validFilesInHw++;
            }
            if (!hTitle.isBlank() || !hDesc.isBlank() || validFilesInHw > 0) {
                totalSavedHws++;
            }
        }
        return totalSavedHws;
    }

    private static String at(List<String> list, int i) {
        return list != null && i < list.size() && list.get(i) != null ? list.get(i).trim() : "";
    }

    private static int countAt(List<Integer> list, int i) {
        return list != null && i < list.size() && list.get(i) != null ? Math.max(0, list.get(i)) : 0;
    }

    /** Sửa trực tiếp video, tài liệu, bài tập đã có của bài học (giữ nguyên mã, nên bài nộp của học sinh không bị mất). */
    private void applyExistingItemEdits(long lessonId,
                                        List<Long> videoIds, List<String> videoTitles, List<String> videoUrls,
                                        List<Long> docIds, List<String> docNotes, List<Integer> docFileCounts, List<MultipartFile> docFiles,
                                        List<Long> hwIds, List<String> hwTitles, List<String> hwDescs, List<String> hwEnds,
                                        List<Integer> hwFileCounts, List<MultipartFile> hwFiles) throws Exception {
        Path uploadDir = Paths.get(System.getProperty("java.io.tmpdir"), "smartedu-materials");
        Files.createDirectories(uploadDir);

        if (videoIds != null) {
            for (int i = 0; i < videoIds.size(); i++) {
                Long id = videoIds.get(i);
                if (id == null) continue;
                String url = at(videoUrls, i);
                String title = at(videoTitles, i);
                if (url.isEmpty() && title.isEmpty()) continue;
                entityManager.createNativeQuery(
                                "UPDATE teacher_lesson_materials SET title = :t, content_or_url = :u "
                                        + "WHERE id_material = :id AND lesson_id = :lId AND material_type = 'VIDEO'")
                        .setParameter("t", title.isEmpty() ? url : title)
                        .setParameter("u", url)
                        .setParameter("id", id).setParameter("lId", lessonId)
                        .executeUpdate();
            }
        }

        List<MultipartFile> dFiles = docFiles != null ? docFiles : Collections.emptyList();
        int dCursor = 0;
        if (docIds != null) {
            for (int i = 0; i < docIds.size(); i++) {
                Long id = docIds.get(i);
                int cnt = countAt(docFileCounts, i);
                MultipartFile newFile = null;
                for (int k = 0; k < cnt && dCursor < dFiles.size(); k++, dCursor++) {
                    MultipartFile mf = dFiles.get(dCursor);
                    if (newFile == null && mf != null && !mf.isEmpty()) newFile = mf;
                }
                if (id == null) continue;
                String note = at(docNotes, i);
                if (newFile != null) {
                    String orig = newFile.getOriginalFilename() != null
                            ? Paths.get(newFile.getOriginalFilename()).getFileName().toString() : "document";
                    String stored = UUID.randomUUID() + "_" + orig;
                    Files.copy(newFile.getInputStream(), uploadDir.resolve(stored), StandardCopyOption.REPLACE_EXISTING);
                    entityManager.createNativeQuery(
                                    "UPDATE teacher_lesson_materials SET title = :t, content_or_url = :n, file_name = :f, stored_file_name = :sf "
                                            + "WHERE id_material = :id AND lesson_id = :lId AND material_type = 'DOCUMENT'")
                            .setParameter("t", orig).setParameter("n", note)
                            .setParameter("f", orig).setParameter("sf", stored)
                            .setParameter("id", id).setParameter("lId", lessonId)
                            .executeUpdate();
                } else {
                    entityManager.createNativeQuery(
                                    "UPDATE teacher_lesson_materials SET content_or_url = :n, "
                                            + "title = CASE WHEN file_name IS NULL OR file_name = '' THEN :n ELSE title END "
                                            + "WHERE id_material = :id AND lesson_id = :lId AND material_type = 'DOCUMENT'")
                            .setParameter("n", note)
                            .setParameter("id", id).setParameter("lId", lessonId)
                            .executeUpdate();
                }
            }
        }

        List<MultipartFile> hFiles = hwFiles != null ? hwFiles : Collections.emptyList();
        int hCursor = 0;
        if (hwIds != null) {
            ensureHomeworkEndDateColumn();
            for (int i = 0; i < hwIds.size(); i++) {
                Long id = hwIds.get(i);
                int cnt = countAt(hwFileCounts, i);
                List<MultipartFile> added = new ArrayList<>();
                for (int k = 0; k < cnt && hCursor < hFiles.size(); k++, hCursor++) {
                    MultipartFile mf = hFiles.get(hCursor);
                    if (mf != null && !mf.isEmpty()) added.add(mf);
                }
                if (id == null) continue;
                String title = at(hwTitles, i);
                String end = at(hwEnds, i).replace('T', ' ');
                int updated = entityManager.createNativeQuery(
                                "UPDATE teacher_lesson_homeworks SET title = :t, description = :d, "
                                        + "end_date = CASE WHEN :e <> '' THEN :e ELSE end_date END "
                                        + "WHERE id_homework = :id AND lesson_id = :lId")
                        .setParameter("t", title.isEmpty() ? "Bài tập về nhà" : title)
                        .setParameter("d", at(hwDescs, i))
                        .setParameter("e", end)
                        .setParameter("id", id).setParameter("lId", lessonId)
                        .executeUpdate();
                if (updated == 0) continue;
                for (MultipartFile mf : added) {
                    String orig = mf.getOriginalFilename() != null
                            ? Paths.get(mf.getOriginalFilename()).getFileName().toString() : "homework-file";
                    String stored = UUID.randomUUID() + "_" + orig;
                    Files.copy(mf.getInputStream(), uploadDir.resolve(stored), StandardCopyOption.REPLACE_EXISTING);
                    entityManager.createNativeQuery(
                                    "INSERT INTO teacher_lesson_homework_files (homework_id, file_name, stored_file_name) "
                                            + "VALUES (:hwId, :fileName, :storedFileName)")
                            .setParameter("hwId", id).setParameter("fileName", orig).setParameter("storedFileName", stored)
                            .executeUpdate();
                }
            }
        }
    }

    private void deleteUnkeptMaterials(long lessonId, List<Long> keepMaterialIds) {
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
    }

    private void deleteUnkeptHomeworks(long lessonId, List<Long> keepHomeworkIds) {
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
                                       List<String> hwEndDates,
                                       List<String> hwDescriptions,
                                       List<Integer> hwFileCounts,
                                       List<MultipartFile> allHwFiles) throws Exception {
        ensureHomeworkEndDateColumn();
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

        Path uploadDir = Paths.get(System.getProperty("java.io.tmpdir"), "smartedu-materials");
        Files.createDirectories(uploadDir);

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
                if (mf != null && !mf.isEmpty()) groupFiles.add(mf);
            }

            if (!groupFiles.isEmpty()) {
                for (MultipartFile mf : groupFiles) {
                    String orig = mf.getOriginalFilename() != null
                            ? Paths.get(mf.getOriginalFilename()).getFileName().toString() : "document";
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
            String hEnd = (hwEndDates != null && h < hwEndDates.size() && hwEndDates.get(h) != null)
                    ? hwEndDates.get(h).replace('T', ' ').trim() : "";
            if (hDue.isEmpty()) {
                // Bài tập không còn chọn thời gian bắt đầu: mở cho học sinh ngay khi lưu
                hDue = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
            }
            if (hEnd.isEmpty() && !hDue.isEmpty()) {
                LocalDateTime startAt = parseFlexibleDateTime(hDue);
                if (startAt != null) {
                    hEnd = startAt.plusDays(7).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
                }
            }
            String hDesc = (hwDescriptions != null && h < hwDescriptions.size() && hwDescriptions.get(h) != null)
                    ? hwDescriptions.get(h).trim() : "";
            int fCnt = (hwFileCounts != null && h < hwFileCounts.size() && hwFileCounts.get(h) != null)
                    ? Math.max(0, hwFileCounts.get(h)) : 0;

            List<MultipartFile> groupFiles = new ArrayList<>();
            for (int k = 0; k < fCnt && hwFileCursor < allHwFiles.size(); k++, hwFileCursor++) {
                MultipartFile mf = allHwFiles.get(hwFileCursor);
                if (mf != null && !mf.isEmpty()) groupFiles.add(mf);
            }

            if (!hTitle.isBlank() || !hDesc.isBlank() || !groupFiles.isEmpty()) {
                String finalTitle = !hTitle.isBlank() ? hTitle : "Bài tập về nhà";
                entityManager.createNativeQuery(
                                "INSERT INTO teacher_lesson_homeworks (lesson_id, class_id, subject_id, title, description, due_date, end_date) "
                                        + "VALUES (:lId, :cId, :sId, :title, :desc, :due, :endDate)"
                        )
                        .setParameter("lId", lessonId)
                        .setParameter("cId", classId)
                        .setParameter("sId", subjectId != null ? subjectId : 0)
                        .setParameter("title", finalTitle)
                        .setParameter("desc", hDesc)
                        .setParameter("due", hDue)
                        .setParameter("endDate", hEnd)
                        .executeUpdate();

                long homeworkId = ((Number) entityManager.createNativeQuery("SELECT LAST_INSERT_ID()").getSingleResult()).longValue();

                for (MultipartFile mf : groupFiles) {
                    String orig = mf.getOriginalFilename() != null
                            ? Paths.get(mf.getOriginalFilename()).getFileName().toString() : "homework-file";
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

    private Map<Long, RowList> loadHomeworkFilesMap(List<Integer> classIds) {
        Map<Long, RowList> map = new HashMap<>();
        try {
            List rawHwFiles = entityManager.createNativeQuery(
                    "SELECT f.id_hw_file, f.homework_id, f.file_name, f.stored_file_name "
                            + "FROM teacher_lesson_homework_files f "
                            + "JOIN teacher_lesson_homeworks h ON h.id_homework = f.homework_id "
                            + "WHERE h.class_id IN (:classIds) ORDER BY f.id_hw_file ASC"
            ).setParameter("classIds", classIds).getResultList();
            for (Object o : rawHwFiles) {
                Object[] f = (Object[]) o;
                if (f[1] == null) continue;
                long hwId = ((Number) f[1]).longValue();
                long fId = ((Number) f[0]).longValue();
                String fStored = f[3] != null ? String.valueOf(f[3]) : "";
                RowMap fItem = new RowMap();
                fItem.put("id", fId);
                fItem.put("fileName", f[2] != null ? String.valueOf(f[2]) : "");
                fItem.put("hasFile", !fStored.isBlank());
                fItem.put("viewUrl", "/teacher/class-detail/homework-files/" + fId + "/view");
                map.computeIfAbsent(hwId, k -> new RowList()).add(fItem);
            }
        } catch (Exception ignored) {
        }
        return map;
    }

    private void loadMaterialsMaps(Map<Long, RowList> videosByLesson, Map<Long, RowList> docsByLesson) {
        try {
            List rawMats = entityManager.createNativeQuery(
                    "SELECT id_material, lesson_id, material_type, title, content_or_url, file_name, stored_file_name "
                            + "FROM teacher_lesson_materials ORDER BY id_material ASC"
            ).getResultList();
            for (Object o : rawMats) {
                Object[] m = (Object[]) o;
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
                if ("VIDEO".equalsIgnoreCase(mType)) videosByLesson.computeIfAbsent(lId, k -> new RowList()).add(item);
                else docsByLesson.computeIfAbsent(lId, k -> new RowList()).add(item);
            }
        } catch (Exception ignored) {
        }
    }

    private static volatile boolean homeworkEndDateColumnChecked = false;

    /** Thêm cột end_date (thời gian kết thúc bài tập về nhà) vào bảng teacher_lesson_homeworks nếu chưa có. */
    private void ensureHomeworkEndDateColumn() {
        if (homeworkEndDateColumnChecked) return;
        try {
            Number n = (Number) entityManager.createNativeQuery(
                    "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() "
                            + "AND TABLE_NAME = 'teacher_lesson_homeworks' AND COLUMN_NAME = 'end_date'"
            ).getSingleResult();
            if (n == null || n.longValue() == 0L) {
                entityManager.createNativeQuery(
                        "ALTER TABLE teacher_lesson_homeworks ADD COLUMN end_date VARCHAR(30) NULL"
                ).executeUpdate();
            }
            homeworkEndDateColumnChecked = true;
        } catch (Exception ignored) {
        }
    }

    private Map<Long, RowList> loadHomeworksByLessonMap(List<Integer> classIds, Map<Long, RowList> hwFilesByHwId) {
        ensureHomeworkEndDateColumn();
        Map<Long, RowList> map = new HashMap<>();
        try {
            List rawHws = entityManager.createNativeQuery(
                    "SELECT id_homework, lesson_id, title, description, due_date, end_date "
                            + "FROM teacher_lesson_homeworks WHERE class_id IN (:classIds) ORDER BY id_homework ASC"
            ).setParameter("classIds", classIds).getResultList();
            for (Object o : rawHws) {
                Object[] h = (Object[]) o;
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
                String rawEnd = h.length > 5 && h[5] != null ? String.valueOf(h[5]).trim() : "";
                if (rawEnd.isBlank() && !rawDue.isBlank()) {
                    LocalDateTime st = parseFlexibleDateTime(rawDue);
                    if (st != null) rawEnd = st.plusDays(7).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
                }
                item.put("endDate", rawEnd);
                String inputEnd = rawEnd.isBlank() ? "" : rawEnd.replace(" ", "T");
                if (inputEnd.length() > 16) inputEnd = inputEnd.substring(0, 16);
                item.put("endDateInput", inputEnd);
                item.put("files", hwFilesByHwId.getOrDefault(hwId, new RowList()));
                map.computeIfAbsent(lId, k -> new RowList()).add(item);
            }
        } catch (Exception ignored) {
        }
        return map;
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

    private String toDateTimeLocalInput(String rawDateStr) {
        if (rawDateStr == null || rawDateStr.isBlank() || "-".equals(rawDateStr.trim())) return "";
        LocalDateTime dt = parseFlexibleDateTime(rawDateStr);
        if (dt != null) return dt.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"));
        String s = rawDateStr.trim().replace(' ', 'T');
        return s.length() > 16 ? s.substring(0, 16) : s;
    }

    private RowMap resolveAcademicExamConfig(Integer classId, Integer subjectId, String category) {
        String cat = category != null ? category.trim().toUpperCase(Locale.ROOT) : "QUIZ_15M";
        int duration = "QUIZ_15M".equals(cat) ? 15 : ("MIDTERM".equals(cat) ? 60 : 90);
        String scheduleInput = "";
        String scheduleRaw = "";
        LocalDateTime scheduledAt = null;
        String endInput = "";

        if (!"QUIZ_15M".equals(cat) && subjectId != null && subjectId > 0) {
            try {
                List rows = entityManager.createNativeQuery(
                                "SELECT exam_date, start_time, duration_minutes, end_time FROM exam_schedules "
                                        + "WHERE subject_id = :sId AND UPPER(TRIM(exam_type)) = :exType "
                                        + "ORDER BY (course_id = (SELECT c.course_id FROM classes c WHERE c.id_class = :cId)) DESC, id DESC LIMIT 1"
                        )
                        .setParameter("cId", classId != null ? classId : 0)
                        .setParameter("sId", subjectId)
                        .setParameter("exType", cat)
                        .getResultList();
                if (rows != null && !rows.isEmpty()) {
                    Object[] r = (Object[]) rows.get(0);
                    if (r.length > 2 && r[2] != null && ((Number) r[2]).intValue() > 0) {
                        duration = ((Number) r[2]).intValue();
                    }
                    String dStr = r[0] != null ? String.valueOf(r[0]).trim() : "";
                    if (dStr.length() >= 10) {
                        String datePart = dStr.substring(0, 10);
                        String tStr = r.length > 1 && r[1] != null ? String.valueOf(r[1]).trim() : "08:00";
                        if (tStr.length() == 4 && tStr.charAt(1) == ':') tStr = "0" + tStr;
                        if (tStr.length() >= 5) tStr = tStr.substring(0, 5);
                        else tStr = "08:00";
                        scheduleInput = datePart + "T" + tStr;
                        scheduleRaw = datePart + " " + tStr;
                        scheduledAt = parseFlexibleDateTime(scheduleRaw);
                        String eStr = r.length > 3 && r[3] != null ? String.valueOf(r[3]).trim() : "";
                        if (eStr.length() == 4 && eStr.charAt(1) == ':') eStr = "0" + eStr;
                        if (eStr.length() >= 5) endInput = datePart + "T" + eStr.substring(0, 5);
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
        cfg.put("scheduledAt", scheduledAt);
        if (endInput.isEmpty() && scheduledAt != null) {
            endInput = scheduledAt.plusMinutes(duration).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"));
        }
        cfg.put("endTimeInput", endInput);
        cfg.put("configured", !scheduleInput.isEmpty());
        return cfg;
    }

    private LocalDateTime parseFlexibleDateTime(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String s = raw.trim().replace('T', ' ');
        for (String p : List.of("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "dd/MM/yyyy HH:mm", "yyyy-MM-dd")) {
            try {
                if ("yyyy-MM-dd".equals(p)) {
                    return LocalDate.parse(s.substring(0, Math.min(10, s.length()))).atStartOfDay();
                }
                return LocalDateTime.parse(s.substring(0, Math.min(s.length(), p.length())), DateTimeFormatter.ofPattern(p));
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private int resolveLessonOrderBeforeUpcomingExams(Integer classId, Integer subjectId, Integer requestedOrder) {
        int effSubj = subjectId != null ? subjectId : 0;
        LocalDateTime now = LocalDateTime.now();
        List<Integer> upcomingExamOrders = new ArrayList<>();
        try {
            List rows = entityManager.createNativeQuery(
                            "SELECT display_order, due_date, exam_category "
                                    + "FROM teacher_class_exams "
                                    + "WHERE class_id IN (:cIds) AND (:sId = 0 OR subject_id = :sId) "
                                    + "ORDER BY display_order ASC, id_exam ASC"
                    )
                    .setParameter("cIds", siblingClassIds(classId, subjectId))
                    .setParameter("sId", effSubj)
                    .getResultList();
            for (Object raw : rows) {
                Object[] r = (Object[]) raw;
                int ord = r[0] != null ? ((Number) r[0]).intValue() : 0;
                String dueStr = r[1] != null ? String.valueOf(r[1]).trim() : "";
                String cat = r[2] != null ? String.valueOf(r[2]).trim().toUpperCase(Locale.ROOT) : "QUIZ_15M";
                LocalDateTime examStart = parseFlexibleDateTime(dueStr);
                if (examStart == null && ("MIDTERM".equals(cat) || "FINAL".equals(cat))) {
                    examStart = (LocalDateTime) resolveAcademicExamConfig(classId, subjectId, cat).get("scheduledAt");
                }
                if (ord > 0 && (examStart == null || examStart.isAfter(now))) {
                    upcomingExamOrders.add(ord);
                }
            }
        } catch (Exception ignored) {
        }

        if (requestedOrder != null && requestedOrder > 0) {
            return !upcomingExamOrders.isEmpty()
                    ? Math.min(requestedOrder, Collections.min(upcomingExamOrders))
                    : requestedOrder;
        }
        if (!upcomingExamOrders.isEmpty()) {
            return Math.max(1, Collections.min(upcomingExamOrders));
        }
        return nextSequenceOrder(classId, subjectId);
    }

    private void shiftItemsFromOrder(Integer classId, Integer subjectId, int targetOrder) {
        if (classId == null || targetOrder <= 0) return;
        int effSubj = subjectId != null ? subjectId : 0;
        try {
            entityManager.createNativeQuery(
                            "UPDATE teacher_class_exams SET display_order = display_order + 1 "
                                    + "WHERE class_id IN (:cIds) AND (:sId = 0 OR subject_id = :sId) AND display_order >= :ord"
                    )
                    .setParameter("cIds", siblingClassIds(classId, subjectId))
                    .setParameter("sId", effSubj)
                    .setParameter("ord", targetOrder)
                    .executeUpdate();
        } catch (Exception ignored) {
        }
    }

    private int maxMcqForCategory(String cat) {
        String c = cat != null ? cat.trim().toUpperCase(Locale.ROOT) : "QUIZ_15M";
        return ("MIDTERM".equals(c) || "FINAL".equals(c)) ? 20 : 10;
    }

    private int maxFillForCategory(String cat) {
        String c = cat != null ? cat.trim().toUpperCase(Locale.ROOT) : "QUIZ_15M";
        if ("FINAL".equals(c)) return 40;
        if ("MIDTERM".equals(c)) return 20;
        return 0;
    }

    private String examDraftSessionKey(Integer classId, Integer subjectId, String category) {
        String c = (category != null && !category.isBlank()) ? category.trim().toUpperCase(Locale.ROOT) : "QUIZ_15M";
        return "EXAM_SELECTED_IDS_" + (classId != null ? classId : 0) + "_" + (subjectId != null ? subjectId : 0) + "_" + c;
    }

    @SuppressWarnings("unchecked")
    private List<Integer> getSessionSelectedQuestionIds(HttpSession session, Integer classId, Integer subjectId, String category) {
        if (session == null) return Collections.emptyList();
        Object raw = session.getAttribute(examDraftSessionKey(classId, subjectId, category));
        if (raw instanceof List<?> list) {
            List<Integer> out = new ArrayList<>();
            Set<Integer> seen = new LinkedHashSet<>();
            for (Object item : list) {
                if (item instanceof Number n && seen.add(n.intValue())) out.add(n.intValue());
                else if (item != null) {
                    try {
                        int val = Integer.parseInt(String.valueOf(item).trim());
                        if (seen.add(val)) out.add(val);
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            return out;
        }
        return Collections.emptyList();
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
                for (Object raw : assignmentRepository.findAssignedSubjectsByTeacherId(ctx.teacherId)) {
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
            List stuList = assignmentRepository.findStudentsByClassId(classId);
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
                    stu.put("enrolledAt", r[5] != null ? String.valueOf(r[5]) : "-");
                    students.add(stu);
                }
            }
        } catch (Exception ignored) {
        }
        return students;
    }

    private static final java.util.regex.Pattern INLINE_OPTIONS = java.util.regex.Pattern.compile(
            "(?:^|\\s)A[.)]\\s*(.*?)\\s+B[.)]\\s*(.*?)\\s+C[.)]\\s*(.*?)\\s+D[.)]\\s*(.*)$",
            java.util.regex.Pattern.DOTALL);

    /**
     * Danh sách câu hỏi của môn để form "Xem chi tiết câu hỏi đã chọn" hiển thị nội dung,
     * độ khó và các đáp án A/B/C/D (mỗi đáp án một dòng).
     */
    private List<Map<String, Object>> loadQuestionCatalog(Integer subjectId) {
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            List rows = entityManager.createNativeQuery(
                            "SELECT id_question, content, question_type, difficulty_level, options, correct_answer "
                                    + "FROM questions WHERE (:sId = 0 OR subject_id = :sId) ORDER BY id_question ASC")
                    .setParameter("sId", subjectId != null ? subjectId : 0)
                    .getResultList();
            for (Object raw : rows) {
                Object[] r = (Object[]) raw;
                String content = r[1] != null ? String.valueOf(r[1]).trim() : "";
                String type = r[2] != null ? String.valueOf(r[2]).trim().toUpperCase(Locale.ROOT) : "MULTIPLE_CHOICE";
                List<String> opts = new ArrayList<>();
                String optRaw = r[4] != null ? String.valueOf(r[4]).trim() : "";
                if (!optRaw.isEmpty()) {
                    String body = optRaw;
                    if (body.startsWith("[") && body.endsWith("]")) body = body.substring(1, body.length() - 1);
                    String[] parts = body.contains("\n") ? body.split("\\r?\\n")
                            : (body.contains("\",") ? body.split("\",\\s*\"") : (body.contains("|") ? body.split("\\|") : body.split(";")));
                    for (String p : parts) {
                        String t = p.trim().replaceAll("^[\"']|[\"']$", "").trim();
                        if (!t.isEmpty()) opts.add(t);
                    }
                }
                if (opts.isEmpty() && !"FILL_BLANK".equals(type)) {
                    java.util.regex.Matcher mt = INLINE_OPTIONS.matcher(content);
                    if (mt.find()) {
                        String stem = content.substring(0, mt.start()).trim();
                        opts.add(mt.group(1).trim());
                        opts.add(mt.group(2).trim());
                        opts.add(mt.group(3).trim());
                        opts.add(mt.group(4).trim());
                        content = stem;
                    }
                } else {
                    for (int i = 0; i < opts.size(); i++) {
                        opts.set(i, opts.get(i).replaceFirst("^[A-Fa-f][.)]\\s*", ""));
                    }
                }
                Map<String, Object> q = new LinkedHashMap<>();
                q.put("idQuestion", ((Number) r[0]).intValue());
                q.put("content", content);
                q.put("questionType", type);
                q.put("difficultyLevel", r[3] != null ? String.valueOf(r[3]) : "");
                q.put("optionA", opts.size() > 0 ? opts.get(0) : "");
                q.put("optionB", opts.size() > 1 ? opts.get(1) : "");
                q.put("optionC", opts.size() > 2 ? opts.get(2) : "");
                q.put("optionD", opts.size() > 3 ? opts.get(3) : "");
                q.put("correctAnswer", r[5] != null ? String.valueOf(r[5]).trim() : "");
                out.add(q);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private Integer resolveSubjectForClass(Integer teacherId, Integer classId) {
        try {
            for (Object raw : assignmentRepository.findAssignedSubjectsByTeacherId(teacherId)) {
                Object[] r = (Object[]) raw;
                Integer cId = r[0] != null ? ((Number) r[0]).intValue() : null;
                if (classId.equals(cId) && r[2] != null) {
                    return ((Number) r[2]).intValue();
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private boolean isCategoryAssigned(Map<String, RowMap> byCat, String cat) {
        RowMap ex = byCat.get(cat);
        return ex != null && "ASSIGNED".equals(String.valueOf(ex.get("approvalStatus")));
    }

    private LocalDateTime toSortDate(Object raw) {
        if (raw == null) return null;
        if (raw instanceof java.sql.Timestamp ts) return ts.toLocalDateTime();
        if (raw instanceof LocalDateTime ldt) return ldt;
        try {
            return parseFlexibleDateTime(String.valueOf(raw));
        } catch (Exception e) {
            return null;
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

    private int defaultDuration(String cat) {
        if ("MIDTERM".equals(cat)) return 60;
        if ("FINAL".equals(cat)) return 90;
        return 15;
    }

    private String redirectDetail(Integer classId, Integer subjectId, String view, String examCategory) {
        StringBuilder sb = new StringBuilder("redirect:/teacher/class-detail?classId=").append(classId);
        if (subjectId != null) sb.append("&subjectId=").append(subjectId);
        if (view != null && !view.isBlank()) sb.append("&view=").append(view);
        if (examCategory != null && !examCategory.isBlank()) sb.append("&examCategory=").append(examCategory);
        return sb.toString();
    }

    private String categoryLabel(String cat) {
        if ("MIDTERM".equals(cat)) return "Kiểm tra giữa kỳ";
        if ("FINAL".equals(cat)) return "Kiểm tra cuối kỳ";
        return "Kiểm tra 15 phút";
    }

    private String approvalStatusLabel(String cat, String status) {
        if ("PENDING_ACADEMIC".equals(status)) return "Chờ Academic duyệt";
        if ("APPROVED".equals(status) || "ACTIVE".equals(status)) return "Đã duyệt — Sẵn sàng giao";
        if ("REJECTED".equals(status)) return "Bị từ chối duyệt";
        if ("MIDTERM".equals(cat) || "FINAL".equals(cat)) return "Nháp";
        return "Đã kích hoạt";
    }

    private String findSubjectNameById(Integer subjectId) {
        if (subjectId == null) return "-";
        try {
            List rows = entityManager.createNativeQuery("SELECT subject_name FROM subjects WHERE id_subject = :subjectId")
                    .setParameter("subjectId", subjectId).getResultList();
            if (rows != null && !rows.isEmpty() && rows.get(0) != null) return String.valueOf(rows.get(0));
        } catch (Exception ignored) {
        }
        return "-";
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

    /**
     * Bảng điểm lớp:
     *  B1, B2, B3 = 3 bài tập về nhà có điểm cao nhất (mỗi bài 5%)
     *  KT 15p = 15%, Giữa kỳ = 20%, Cuối kỳ = 50%
     * Điểm bài kiểm tra lấy từ teacher_exam_submissions (giáo viên lưu ở bảng kết quả).
     */
    private RowList buildGradebookForClass(Integer classId, Integer subjectId, RowList students) {
        RowList list = new RowList();
        int effSubjectId = subjectId != null ? subjectId : 0;
        for (RowMap stu : students) {
            Integer studentId = (Integer) stu.get("studentId");
            List<Double> hwScores = new ArrayList<>();
            Double kt15 = null, gk = null, ck = null;

            if (studentId != null && classId != null) {
                try {
                    List hwRows = entityManager.createNativeQuery(
                                    "SELECT MAX(hs.score) AS best "
                                            + "FROM teacher_homework_submissions hs "
                                            + "JOIN teacher_lesson_homeworks hw ON hw.id_homework = hs.homework_id "
                                            + "WHERE hs.student_id = :stId AND hs.score IS NOT NULL "
                                            + "AND hw.class_id IN (:cIds) AND (:sId = 0 OR hw.subject_id = :sId) "
                                            + "GROUP BY hs.homework_id "
                                            + "ORDER BY best DESC")
                            .setParameter("stId", studentId)
                            .setParameter("cIds", siblingClassIds(classId, subjectId))
                            .setParameter("sId", effSubjectId)
                            .setMaxResults(3)
                            .getResultList();
                    for (Object v : hwRows) {
                        if (v != null) hwScores.add(((Number) v).doubleValue());
                    }
                } catch (Exception ignored) {
                }

                try {
                    List exRows = entityManager.createNativeQuery(
                                    "SELECT e.exam_category, s.score "
                                            + "FROM teacher_exam_submissions s "
                                            + "JOIN teacher_class_exams e ON e.id_exam = s.exam_id "
                                            + "WHERE s.student_id = :stId AND s.score IS NOT NULL "
                                            + "AND e.class_id IN (:cIds) AND (:sId = 0 OR e.subject_id = :sId) "
                                            + "ORDER BY s.updated_at DESC")
                            .setParameter("stId", studentId)
                            .setParameter("cIds", siblingClassIds(classId, subjectId))
                            .setParameter("sId", effSubjectId)
                            .getResultList();
                    for (Object raw : exRows) {
                        Object[] r = (Object[]) raw;
                        if (r[1] == null) continue;
                        String cat = r[0] != null ? String.valueOf(r[0]).trim().toUpperCase(Locale.ROOT) : "";
                        double val = ((Number) r[1]).doubleValue();
                        if ("MIDTERM".equals(cat)) {
                            if (gk == null) gk = val;
                        } else if ("FINAL".equals(cat)) {
                            if (ck == null) ck = val;
                        } else {
                            if (kt15 == null) kt15 = val;
                        }
                    }
                } catch (Exception ignored) {
                }
            }

            Double b1 = hwScores.size() > 0 ? hwScores.get(0) : null;
            Double b2 = hwScores.size() > 1 ? hwScores.get(1) : null;
            Double b3 = hwScores.size() > 2 ? hwScores.get(2) : null;

            double avg = nz(b1) * 0.05 + nz(b2) * 0.05 + nz(b3) * 0.05
                    + nz(kt15) * 0.15 + nz(gk) * 0.20 + nz(ck) * 0.50;
            double roundedAvg = Math.round(avg * 100.0) / 100.0;

            RowMap row = new RowMap();
            row.put("studentId", studentId);
            row.put("username", stu.get("username"));
            row.put("fullName", stu.get("fullName"));
            row.put("email", stu.get("email"));
            row.put("phone", stu.get("phone"));
            row.put("b1", b1 != null ? formatScore(b1) : "-");
            row.put("b2", b2 != null ? formatScore(b2) : "-");
            row.put("b3", b3 != null ? formatScore(b3) : "-");
            row.put("quiz15", kt15 != null ? formatScore(kt15) : "-");
            row.put("gk", gk != null ? formatScore(gk) : "-");
            row.put("ck", ck != null ? formatScore(ck) : "-");
            row.put("avg", String.format(Locale.US, "%.2f", roundedAvg));
            list.add(row);
        }
        return list;
    }

    private static double nz(Double v) {
        return v != null ? v : 0.0;
    }

    private String formatScore(Double val) {
        if (val == null) return "-";
        double r = Math.round(val * 100.0) / 100.0;
        return (r == Math.floor(r)) ? String.valueOf((int) r) : String.format(Locale.US, "%.2f", r);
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