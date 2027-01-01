package com.smartedu.smartedu.teacher.controller;

import com.smartedu.smartedu.examination.service.LanguageQuestionSupport;
import com.smartedu.smartedu.examination.service.QuestionImageStore;
import com.smartedu.smartedu.examination.service.QuestionPdfExtractor;
import com.smartedu.smartedu.teacher.repository.AssignmentRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Controller
@RequestMapping("/teacher")
public class TeacherQuestionController {

    private final AssignmentRepository assignmentRepository;
    private final QuestionPdfExtractor pdfExtractor;
    private final QuestionImageStore mediaStore;
    private final LanguageQuestionSupport languageSupport;

    @PersistenceContext
    private EntityManager entityManager;

    public TeacherQuestionController(AssignmentRepository assignmentRepository, QuestionPdfExtractor pdfExtractor,
                                     QuestionImageStore mediaStore, LanguageQuestionSupport languageSupport) {
        this.assignmentRepository = assignmentRepository;
        this.pdfExtractor = pdfExtractor;
        this.mediaStore = mediaStore;
        this.languageSupport = languageSupport;
    }

    // ==================== NGÂN HÀNG CÂU HỎI ====================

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
        TeacherInfo ctx = resolveTeacherInfo(principal);

        String normalizedMode = (mode != null) ? mode.trim().toUpperCase(Locale.ROOT) : "VIEW";
        boolean isSelectForExamMode = "EXAM".equals(normalizedMode) || (examCategory != null && !examCategory.isBlank());
        String normalizedExamCategory = examCategory != null ? examCategory.trim().toUpperCase(Locale.ROOT) : "QUIZ_15M";
        boolean quiz15McqOnly = isSelectForExamMode && "QUIZ_15M".equals(normalizedExamCategory);

        RowList allQuestions = new RowList();
        Map<Integer, Integer> countBySubject = new HashMap<>();
        Set<Integer> seenQuestionIds = new LinkedHashSet<>();
        Set<String> seenBankQuestionKeys = new HashSet<>();

        if (ctx.teacherId != null) {
            List<?> rows = Collections.emptyList();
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
                if (qId != null && !seenQuestionIds.add(qId)) continue;
                normalizedRows.add(r);
            }
            normalizedRows.sort(Comparator.comparingInt(r -> r[0] != null ? ((Number) r[0]).intValue() : Integer.MAX_VALUE));

            for (Object[] r : normalizedRows) {
                Integer qId = r[0] != null ? ((Number) r[0]).intValue() : null;
                String content = r[1] != null ? String.valueOf(r[1]).trim().replaceAll("\\s+", " ") : "-";
                String qType = r[2] != null ? String.valueOf(r[2]).trim().toUpperCase(Locale.ROOT) : "MULTIPLE_CHOICE";
                String diff = r[3] != null ? String.valueOf(r[3]).trim().toUpperCase(Locale.ROOT) : "-";
                String ans = r[4] != null ? cleanAnswerValue(String.valueOf(r[4])) : "-";
                String subjName = r[5] != null ? String.valueOf(r[5]).trim() : "-";
                Integer qSubjId = (r.length > 6 && r[6] != null) ? ((Number) r[6]).intValue() : null;

                if (quiz15McqOnly && "FILL_BLANK".equals(qType)) continue;

                String dedupKey = (qSubjId != null ? qSubjId : 0) + "|" + normalizeQuestionKey(content, qType);
                if (!seenBankQuestionKeys.add(dedupKey)) continue;

                if (qSubjId != null) countBySubject.merge(qSubjId, 1, Integer::sum);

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
            for (Object raw : assignmentRepository.findAssignedSubjectsByTeacherId(ctx.teacherId)) {
                Object[] r = (Object[]) raw;
                Integer sId = r[2] != null ? ((Number) r[2]).intValue() : null;
                String sName = r[3] != null ? String.valueOf(r[3]) : "-";
                if (sId != null) uniqueSubjects.putIfAbsent(sId, sName);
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
                        if (preselectedIdSet.add(idVal)) preselectedIds.add(idVal);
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
                    if (matchId || matchName) bankQuestions.add(q);
                }
            }
        } else if (showGeneratedList && draftQuestions != null && !draftQuestions.isEmpty()) {
            Set<String> seenInDraftView = new HashSet<>();
            int draftIdx = 0;
            for (Object rawDq : draftQuestions) {
                DraftQuestionRow dq = toDraftQuestionRow(rawDq, draftDifficulty != null ? draftDifficulty : "MEDIUM");
                if (dq == null || dq.content.isEmpty() || !seenInDraftView.add(normalizeQuestionKey(dq.content, dq.questionType))) {
                    continue;
                }
                RowMap item = new RowMap();
                item.put("draftIndex", draftIdx++);
                item.put("content", dq.content);
                item.put("questionType", dq.questionType);
                item.put("difficultyLevel", dq.difficultyLevel);
                item.put("correctAnswer", dq.correctAnswer);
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
        model.addAttribute("quiz15McqOnly", quiz15McqOnly);
        model.addAttribute("examClassId", classId);
        model.addAttribute("examCategory", normalizedExamCategory);
        model.addAttribute("examCategoryLabel", categoryLabel(normalizedExamCategory));
        model.addAttribute("maxMcqAllowed", maxMcqForCategory(normalizedExamCategory));
        model.addAttribute("maxFillAllowed", maxFillForCategory(normalizedExamCategory));
        model.addAttribute("preselectedQuestionIds", preselectedIds);
        model.addAttribute("bankQuestions", bankQuestions);

        return "teacher/questions";
    }

    @PostMapping("/questions/generate")
    public String generateQuestionList(@RequestParam("subjectId") Integer subjectId,
                                       @RequestParam(value = "difficultyLevel", required = false, defaultValue = "MEDIUM") String difficultyLevel,
                                       @RequestParam(value = "questionFile", required = false) MultipartFile questionFile,
                                       @RequestParam(value = "answerFile", required = false) MultipartFile answerFile,
                                       @RequestParam(value = "audioFiles", required = false) List<MultipartFile> audioFiles,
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

        String diff = normalizeDifficulty(difficultyLevel, "MEDIUM");
        List<DraftQuestionRow> draftList = new ArrayList<>();
        Set<String> seenDraftKeys = new HashSet<>();
        int skippedDuplicateCount = 0;

        try {
            String extractedQ = extractUploadedFileText(questionFile, true);
            String extractedA = extractUploadedFileText(answerFile, false);

            // Câu hỏi nghe: đổi [audio:ten-tep.mp3] thành tệp âm thanh đã lưu
            List<String> missingAudio = new ArrayList<>();
            extractedQ = attachAudioFiles(extractedQ, audioFiles, missingAudio);
            if (!missingAudio.isEmpty()) {
                ra.addFlashAttribute("flashError", "Thiếu tệp âm thanh cho câu hỏi nghe: " + String.join(", ", missingAudio)
                        + ". Hãy chọn các tệp này ở ô \"Tệp âm thanh\" rồi tạo lại.");
                return "redirect:/teacher/questions?subjectId=" + subjectId;
            }
            boolean hasLanguageQuestions = LanguageQuestionSupport.AUDIO_MARKER.matcher(extractedQ).find()
                    || Pattern.compile("(?m)^\\s*(?:(?:Câu|Question)\\s*\\d{1,3}\\s*[:.\\-–\\)]?\\s*)?\\[\\s*(?:NÓI|NOI|SPEAKING|SPEAK)\\s*\\]",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(extractedQ).find();
            boolean hasWritingQuestions = Pattern.compile("(?m)^\\s*(?:(?:Câu|Question)\\s*\\d{1,3}\\s*[:.\\-–\\)]?\\s*)?\\[\\s*(?:VIẾT|VIET|WRITING|WRITE)\\s*\\]",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(extractedQ).find();
            if (hasWritingQuestions && !languageSupport.isChineseSubject(findSubjectNameById(subjectId))) {
                ra.addFlashAttribute("flashError", "Dạng câu hỏi Viết chữ Hán chỉ dùng cho môn tiếng Trung. "
                        + "Môn \"" + findSubjectNameById(subjectId) + "\" không phải môn tiếng Trung.");
                return "redirect:/teacher/questions?subjectId=" + subjectId;
            }
            hasLanguageQuestions = hasLanguageQuestions || hasWritingQuestions;
            if (hasLanguageQuestions && !languageSupport.isLanguageSubject(findSubjectNameById(subjectId))) {
                ra.addFlashAttribute("flashError", "Dạng câu hỏi Nghe / Nói chỉ dùng cho các môn ngôn ngữ (ví dụ tiếng Anh, tiếng Trung). "
                        + "Môn \"" + findSubjectNameById(subjectId) + "\" không phải môn ngôn ngữ.");
                return "redirect:/teacher/questions?subjectId=" + subjectId;
            }

            List<ParsedQuestion> parsedList = parseQuestionsWithAnswers(extractedQ);
            Map<Integer, String> answerByQuestionNumber = parseAnswerMap(extractedA);
            List<String> orderedAnswers = parseOrderedAnswers(extractedA);

            String qFileType = detectQuestionFileType(extractedQ, parsedList);
            String aFileType = detectAnswerFileType(extractedA, answerByQuestionNumber, orderedAnswers);

            // Tệp có câu Nói (đáp án là câu chữ) lẫn trắc nghiệm nên không so khớp kiểu tệp được
            if (!hasLanguageQuestions && "MULTIPLE_CHOICE".equals(qFileType) && "FILL_BLANK".equals(aFileType)) {
                ra.addFlashAttribute(
                        "flashError",
                        "Cảnh báo: câu hỏi và đáp án không phù hợp — tệp câu hỏi đang là trắc nghiệm, tệp đáp án là dạng điền từ."
                );
                return "redirect:/teacher/questions?subjectId=" + subjectId;
            }
            if (!hasLanguageQuestions && "FILL_BLANK".equals(qFileType) && "MULTIPLE_CHOICE".equals(aFileType)) {
                ra.addFlashAttribute(
                        "flashError",
                        "Cảnh báo: câu hỏi và đáp án không phù hợp — tệp câu hỏi đang là điền từ, tệp đáp án là dạng trắc nghiệm."
                );
                return "redirect:/teacher/questions?subjectId=" + subjectId;
            }

            for (int i = 0; i < parsedList.size(); i++) {
                ParsedQuestion pq = parsedList.get(i);
                String cleanContent = pq.content != null ? pq.content.trim().replaceAll("\\s+", " ") : "";
                if (cleanContent.isEmpty()) continue;

                int qNum = pq.questionNumber > 0 ? pq.questionNumber : (i + 1);
                String ans = "";
                if (answerByQuestionNumber.containsKey(qNum) && !answerByQuestionNumber.get(qNum).isBlank()) {
                    ans = answerByQuestionNumber.get(qNum).trim();
                } else if (i < orderedAnswers.size() && !orderedAnswers.get(i).isBlank()) {
                    ans = orderedAnswers.get(i).trim();
                } else if (pq.correctAnswer != null && !pq.correctAnswer.isBlank()) {
                    ans = pq.correctAnswer.trim();
                }
                String cleanAns = cleanAnswerValue(ans);

                String detectedType = detectQuestionTypeFromBlockAndAnswer(cleanContent, pq.hasChoices, cleanAns);
                if (LanguageQuestionSupport.SPEAKING.equals(detectedType)) {
                    cleanContent = LanguageQuestionSupport.SPEAKING_TAG.matcher(cleanContent).replaceFirst("").trim();
                    if (cleanContent.isEmpty()) continue;
                }
                if (LanguageQuestionSupport.WRITING.equals(detectedType)) {
                    cleanContent = LanguageQuestionSupport.WRITING_TAG.matcher(cleanContent).replaceFirst("").trim();
                    if (cleanContent.isEmpty()) continue;
                }
                String dedupKey = normalizeQuestionKey(cleanContent, detectedType);
                if (!seenDraftKeys.add(dedupKey)) {
                    skippedDuplicateCount++;
                    continue;
                }

                draftList.add(new DraftQuestionRow(cleanContent, detectedType, diff, cleanAns));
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
            DraftQuestionRow row = toDraftQuestionRow(rawDraft.get(i), "MEDIUM");
            if (row != null) updatedDraft.add(row);
        }

        if (updatedDraft.isEmpty()) {
            clearDraftSession(session);
            ra.addFlashAttribute("draftClosedSuccess", "Đã xóa toàn bộ câu hỏi khỏi danh sách bản xuất.");
        } else {
            session.setAttribute("QUESTION_BANK_DRAFT_LIST", updatedDraft);
            session.setAttribute("QUESTION_BANK_SHOW_GENERATED", Boolean.TRUE);
            if (removedCount > 0) {
                ra.addFlashAttribute(
                        "tableInlineSuccess",
                        "Xóa thành công " + removedCount + " câu hỏi khỏi bản xuất (còn lại " + updatedDraft.size() + " câu)."
                );
            }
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
            for (Object raw : entityManager.createNativeQuery(
                    "SELECT content, question_type FROM questions WHERE subject_id = :subId"
            ).setParameter("subId", subjectId).getResultList()) {
                Object[] r = (Object[]) raw;
                String key = normalizeQuestionKey(
                        r[0] != null ? String.valueOf(r[0]) : "",
                        r[1] != null ? String.valueOf(r[1]) : ""
                );
                if (!key.isEmpty()) existingDbKeys.add(key);
            }
        } catch (Exception ignored) {
        }

        Integer teacherId = resolveTeacherId(principal);
        Set<Integer> chosenSet = new HashSet<>(selectedIndices);
        Set<String> batchSeenKeys = new HashSet<>();

        int savedCount = 0;
        int duplicateSkippedCount = 0;
        List<DraftQuestionRow> remainingDraft = new ArrayList<>();

        for (int i = 0; i < draftList.size(); i++) {
            DraftQuestionRow rowObj = toDraftQuestionRow(draftList.get(i), difficultyLevel);
            if (rowObj == null) continue;

            if (!chosenSet.contains(i)) {
                remainingDraft.add(rowObj);
                continue;
            }
            if (rowObj.content.isEmpty()) continue;

            String dedupKey = normalizeQuestionKey(rowObj.content, rowObj.questionType);
            if (existingDbKeys.contains(dedupKey) || !batchSeenKeys.add(dedupKey)) {
                duplicateSkippedCount++;
                continue;
            }

            if (insertQuestionRow(subjectId, teacherId, rowObj)) {
                existingDbKeys.add(dedupKey);
                savedCount++;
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
            clearDraftSession(session);
            ra.addFlashAttribute("allDraftAddedSuccess", "Thêm thành công " + savedCount + " câu hỏi vào ngân hàng câu hỏi.");
        } else {
            session.setAttribute("QUESTION_BANK_DRAFT_LIST", remainingDraft);
            session.setAttribute("QUESTION_BANK_SHOW_GENERATED", Boolean.TRUE);
            String msg = "Thêm thành công " + savedCount + " câu hỏi vào ngân hàng câu hỏi (còn lại " + remainingDraft.size() + " câu chưa thêm ở bản xuất).";
            if (duplicateSkippedCount > 0) {
                msg += " Đã bỏ qua " + duplicateSkippedCount + " câu trùng lặp/đã tồn tại.";
            }
            ra.addFlashAttribute("tableInlineSuccess", msg);
        }
        return "redirect:/teacher/questions?subjectId=" + subjectId;
    }

    @PostMapping("/questions/add-to-exam")
    public String addSelectedQuestionsToExam(@RequestParam(value = "subjectId", required = false) Integer subjectId,
                                             @RequestParam(value = "classId", required = false) Integer classId,
                                             @RequestParam(value = "examCategory", required = false, defaultValue = "QUIZ_15M") String examCategory,
                                             @RequestParam(value = "questionIds", required = false) List<Integer> questionIds,
                                             HttpSession session,
                                             RedirectAttributes ra) {
        String cat = (examCategory != null && !examCategory.isBlank())
                ? examCategory.trim().toUpperCase(Locale.ROOT) : "QUIZ_15M";

        List<Integer> chosenIds = new ArrayList<>();
        Set<Integer> chosenSet = new LinkedHashSet<>();
        if (questionIds != null) {
            for (Integer id : questionIds) {
                if (id != null && chosenSet.add(id)) chosenIds.add(id);
            }
        }
        setSessionSelectedQuestionIds(session, classId, subjectId, cat, chosenIds);

        List<String> mcqIds = new ArrayList<>();
        List<String> fillIds = new ArrayList<>();

        if (!chosenIds.isEmpty()) {
            try {
                List<?> rows = entityManager.createNativeQuery(
                                "SELECT id_question, question_type, content FROM questions WHERE id_question IN (:ids) ORDER BY id_question ASC"
                        )
                        .setParameter("ids", chosenIds)
                        .getResultList();
                Set<String> seenContent = new HashSet<>();
                for (Object raw : rows) {
                    Object[] r = (Object[]) raw;
                    String contentKey = normalizeQuestionKey(r[2] != null ? String.valueOf(r[2]) : "", r[1] != null ? String.valueOf(r[1]) : "");
                    if (!contentKey.isEmpty() && !seenContent.add(contentKey)) continue; // bỏ câu trùng nội dung
                    String idStr = String.valueOf(((Number) r[0]).intValue());
                    String qType = r[1] != null ? String.valueOf(r[1]).trim().toUpperCase(Locale.ROOT) : "MULTIPLE_CHOICE";
                    if ("FILL_BLANK".equals(qType)) {
                        if (!"QUIZ_15M".equals(cat)) fillIds.add(idStr);
                    } else {
                        mcqIds.add(idStr);
                    }
                }
            } catch (Exception ex) {
                ra.addFlashAttribute("tableInlineError", "Thêm thất bại: không thể lấy danh sách câu hỏi đã chọn (" + ex.getMessage() + ").");
                return "redirect:/teacher/questions?viewBank=1" + (subjectId != null ? "&subjectId=" + subjectId : "");
            }
        }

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
            return redirectDetail(classId, subjectId, viewNameForCategory(cat), cat);
        }
        return "redirect:/teacher/assessments";
    }

    @PostMapping("/questions/close-draft")
    public String closeDraftQuestions(@RequestParam(value = "subjectId", required = false) Integer subjectId,
                                      HttpSession session,
                                      RedirectAttributes ra) {
        clearDraftSession(session);
        ra.addFlashAttribute("draftClosedSuccess", "Đã đóng danh sách bản xuất.");
        return "redirect:/teacher/questions" + (subjectId != null ? "?subjectId=" + subjectId : "");
    }

    @PostMapping("/questions/draft-difficulty")
    @ResponseBody
    public Map<String, Object> updateDraftQuestionDifficulty(@RequestParam("index") int index,
                                                             @RequestParam("difficultyLevel") String difficultyLevel,
                                                             HttpSession session) {
        Map<String, Object> resp = new LinkedHashMap<>();
        List<?> rawDraft = (List<?>) session.getAttribute("QUESTION_BANK_DRAFT_LIST");
        if (rawDraft == null || index < 0 || index >= rawDraft.size()) {
            resp.put("ok", false);
            resp.put("message", "Không tìm thấy câu hỏi bản xuất để lưu độ khó.");
            return resp;
        }
        String normDiff = normalizeDifficulty(difficultyLevel, "MEDIUM");
        List<DraftQuestionRow> updated = new ArrayList<>();
        for (int i = 0; i < rawDraft.size(); i++) {
            DraftQuestionRow row = toDraftQuestionRow(rawDraft.get(i), "MEDIUM");
            if (row != null) {
                String d = (i == index) ? normDiff : row.difficultyLevel;
                updated.add(new DraftQuestionRow(row.content, row.questionType, d, row.correctAnswer));
            }
        }
        session.setAttribute("QUESTION_BANK_DRAFT_LIST", updated);
        session.setAttribute("QUESTION_BANK_SHOW_GENERATED", Boolean.TRUE);
        resp.put("ok", true);
        resp.put("index", index);
        resp.put("difficultyLevel", normDiff);
        return resp;
    }

    @PostMapping("/questions/bank-difficulty")
    @Transactional
    @ResponseBody
    public Map<String, Object> updateBankQuestionDifficulty(@RequestParam("questionId") Integer questionId,
                                                            @RequestParam("difficultyLevel") String difficultyLevel) {
        Map<String, Object> resp = new LinkedHashMap<>();
        if (questionId == null) {
            resp.put("ok", false);
            resp.put("message", "Thiếu mã câu hỏi.");
            return resp;
        }
        String normDiff = normalizeDifficulty(difficultyLevel, "MEDIUM");
        try {
            int updated = entityManager.createNativeQuery(
                            "UPDATE questions SET difficulty_level = :diff WHERE id_question = :qId"
                    )
                    .setParameter("diff", normDiff)
                    .setParameter("qId", questionId)
                    .executeUpdate();
            resp.put("ok", updated > 0);
            resp.put("questionId", questionId);
            resp.put("difficultyLevel", normDiff);
        } catch (Exception ex) {
            resp.put("ok", false);
            resp.put("message", ex.getMessage());
        }
        return resp;
    }

    @PostMapping("/questions/delete-selected")
    @Transactional
    public String deleteSelectedQuestions(@RequestParam(value = "subjectId", required = false) Integer subjectId,
                                          @RequestParam(value = "questionIds", required = false) List<Integer> questionIds,
                                          RedirectAttributes ra) {
        if (questionIds == null || questionIds.isEmpty()) {
            ra.addFlashAttribute("tableInlineError", "Vui lòng chọn ít nhất một câu hỏi để xóa.");
            return "redirect:/teacher/questions?viewBank=1" + (subjectId != null ? "&subjectId=" + subjectId : "");
        }
        int deletedCount = 0;
        for (Integer qId : questionIds) {
            if (qId == null) continue;
            try {
                deletedCount += entityManager.createNativeQuery("DELETE FROM questions WHERE id_question = :qId")
                        .setParameter("qId", qId)
                        .executeUpdate();
            } catch (Exception ignored) {
            }
        }
        if (deletedCount > 0) {
            ra.addFlashAttribute("tableInlineSuccess", "Xóa thành công " + deletedCount + " câu hỏi.");
        } else {
            ra.addFlashAttribute("tableInlineError", "Không thể xóa câu hỏi đã chọn.");
        }
        return "redirect:/teacher/questions?viewBank=1" + (subjectId != null ? "&subjectId=" + subjectId : "");
    }

    // ==================== HELPER METHODS ====================

    private boolean insertQuestionRow(Integer subjectId, Integer teacherId, DraftQuestionRow rowObj) {
        try {
            entityManager.createNativeQuery(
                            "INSERT INTO questions (subject_id, created_by, content, question_type, difficulty_level, correct_answer) "
                                    + "VALUES (:subId, :uId, :content, :qType, :diff, :ans)"
                    )
                    .setParameter("subId", subjectId)
                    .setParameter("uId", teacherId != null ? teacherId : 0)
                    .setParameter("content", rowObj.content)
                    .setParameter("qType", rowObj.questionType)
                    .setParameter("diff", rowObj.difficultyLevel)
                    .setParameter("ans", rowObj.correctAnswer)
                    .executeUpdate();
            return true;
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
                return true;
            } catch (Exception ignored2) {
                return false;
            }
        }
    }

    private void clearDraftSession(HttpSession session) {
        session.removeAttribute("QUESTION_BANK_SHOW_GENERATED");
        session.removeAttribute("QUESTION_BANK_DRAFT_LIST");
        session.removeAttribute("QUESTION_BANK_DRAFT_SUBJECT_ID");
        session.removeAttribute("QUESTION_BANK_DRAFT_DIFFICULTY");
    }

    private DraftQuestionRow toDraftQuestionRow(Object rawItem, String fallbackDiff) {
        if (rawItem instanceof DraftQuestionRow dqRow) {
            return new DraftQuestionRow(
                    dqRow.content.trim().replaceAll("\\s+", " "),
                    dqRow.questionType.trim(),
                    normalizeDifficulty(dqRow.difficultyLevel, fallbackDiff),
                    cleanAnswerValue(dqRow.correctAnswer.trim())
            );
        }
        if (rawItem instanceof Map<?, ?> item) {
            return new DraftQuestionRow(
                    mapGetString(item, "content", "").trim().replaceAll("\\s+", " "),
                    mapGetString(item, "questionType", "MULTIPLE_CHOICE").trim(),
                    normalizeDifficulty(mapGetString(item, "difficultyLevel", fallbackDiff), fallbackDiff),
                    cleanAnswerValue(mapGetString(item, "correctAnswer", "").trim())
            );
        }
        return null;
    }

    private String detectQuestionTypeFromBlockAndAnswer(String content, boolean hasChoices, String answer) {
        if (content != null && LanguageQuestionSupport.WRITING_TAG.matcher(content).lookingAt()) {
            return LanguageQuestionSupport.WRITING;
        }
        if (content != null && LanguageQuestionSupport.SPEAKING_TAG.matcher(content).lookingAt()) {
            return LanguageQuestionSupport.SPEAKING;
        }
        if (hasChoices && content != null && LanguageQuestionSupport.AUDIO_MARKER.matcher(content).find()) {
            return LanguageQuestionSupport.LISTENING;
        }
        if (hasChoices) return "MULTIPLE_CHOICE";
        String c = content != null ? content : "";
        String a = answer != null ? answer.trim() : "";
        boolean hasBlankMarker = c.contains("____") || c.contains("___") || c.contains("…") || c.contains("...");
        boolean isSingleChoiceLetter = a.matches("^[A-Da-d]$");
        return (hasBlankMarker || (!isSingleChoiceLetter && !a.isEmpty())) ? "FILL_BLANK" : "MULTIPLE_CHOICE";
    }

    private String detectQuestionFileType(String extractedQ, List<ParsedQuestion> parsedList) {
        int mcqScore = 0;
        int fillScore = 0;
        for (ParsedQuestion pq : parsedList) {
            if (pq.hasChoices) mcqScore += 2;
            String c = pq.content != null ? pq.content : "";
            if (c.contains("____") || c.contains("___") || c.contains("…") || c.contains("...")) fillScore += 2;
        }
        if (extractedQ != null && !extractedQ.isBlank()) {
            Matcher choiceM = Pattern.compile("(?m)^\\s*[A-Da-d][\\.\\:\\)]\\s+").matcher(extractedQ);
            while (choiceM.find()) mcqScore++;
            Matcher blankM = Pattern.compile("_{3,}|…|\\.{3,}").matcher(extractedQ);
            while (blankM.find()) fillScore++;
        }
        if (mcqScore > fillScore) return "MULTIPLE_CHOICE";
        if (fillScore > mcqScore) return "FILL_BLANK";
        return "UNKNOWN";
    }

    private String detectAnswerFileType(String extractedA, Map<Integer, String> answerByNum, List<String> orderedAnswers) {
        List<String> values = new ArrayList<>();
        if (answerByNum != null && !answerByNum.isEmpty()) values.addAll(answerByNum.values());
        else if (orderedAnswers != null && !orderedAnswers.isEmpty()) values.addAll(orderedAnswers);
        else if (extractedA != null && !extractedA.isBlank()) {
            for (String line : extractedA.split("\\r?\\n")) {
                String cleaned = cleanAnswerValue(line);
                if (!cleaned.isEmpty()) values.add(cleaned);
            }
        }
        if (values.isEmpty()) return "UNKNOWN";

        int choiceLetterCount = 0;
        int fillTextCount = 0;
        for (String v : values) {
            String t = cleanAnswerValue(v).trim();
            if (t.isEmpty()) continue;
            if (t.matches("^[A-Da-d]$")) choiceLetterCount++;
            else fillTextCount++;
        }
        if (choiceLetterCount > fillTextCount) return "MULTIPLE_CHOICE";
        if (fillTextCount > choiceLetterCount) return "FILL_BLANK";
        return "UNKNOWN";
    }

    /**
     * Lưu các tệp âm thanh giáo viên tải lên và thay thẻ [audio:ten-tep.mp3] trong tệp câu hỏi
     * bằng tên tệp đã lưu. Tên tệp được so sánh không phân biệt hoa thường và bỏ khoảng trắng.
     * Thẻ trỏ tới tệp không được tải lên thì ghi tên vào {@code missing}.
     */
    private String attachAudioFiles(String text, List<MultipartFile> audioFiles, List<String> missing) throws Exception {
        if (text == null || text.isEmpty()) return text;
        Map<String, String> stored = new HashMap<>();
        if (audioFiles != null) {
            for (MultipartFile f : audioFiles) {
                if (f == null || f.isEmpty() || f.getOriginalFilename() == null) continue;
                String orig = f.getOriginalFilename();
                String ext = orig.contains(".") ? orig.substring(orig.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
                if (!ext.matches(QuestionImageStore.AUDIO_EXTENSIONS)) {
                    throw new IllegalArgumentException("tệp âm thanh \"" + orig + "\" không đúng định dạng (chỉ nhận mp3, wav, ogg, m4a, webm)");
                }
                stored.put(audioKey(orig), mediaStore.save(f.getBytes(), ext));
            }
        }
        Matcher m = LanguageQuestionSupport.SOURCE_AUDIO_MARKER.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String name = m.group(1).trim();
            String savedName;
            if (LanguageQuestionSupport.AUDIO_MARKER.matcher(m.group()).matches()) {
                savedName = name;
            } else {
                savedName = stored.get(audioKey(name));
                if (savedName == null) {
                    if (!missing.contains(name)) missing.add(name);
                    savedName = name;
                }
            }
            m.appendReplacement(sb, Matcher.quoteReplacement("[audio:" + savedName + "]"));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String audioKey(String fileName) {
        String n = fileName.replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1);
        return n.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    }

    /**
     * @param withImages true với tệp câu hỏi: hình ảnh trong PDF được lưu lại và chèn vào nội dung câu hỏi
     *                   dưới dạng thẻ [img:...]; false với tệp đáp án: chỉ lấy chữ.
     */
    private String extractUploadedFileText(MultipartFile mf, boolean withImages) throws Exception {
        String origName = mf.getOriginalFilename() != null ? mf.getOriginalFilename().toLowerCase(Locale.ROOT) : "";
        if (origName.endsWith(".docx")) return extractDocxText(mf.getInputStream());
        if (origName.endsWith(".pdf")) return pdfExtractor.extract(mf.getBytes(), withImages);
        return new String(mf.getBytes(), StandardCharsets.UTF_8);
    }

    private Map<Integer, String> parseAnswerMap(String ansText) {
        Map<Integer, String> map = new LinkedHashMap<>();
        if (ansText == null || ansText.isBlank()) return map;

        Pattern pairPattern = Pattern.compile(
                "(?:Câu|Question)?\\s*(\\d{1,3})\\s*[\\.:\\-\\)\\|]\\s*([A-Da-d]|[^\\r\\n]+?)(?=\\s+(?:Câu|Question)?\\s*\\d{1,3}\\s*[\\.:\\-\\)\\|]|$)",
                Pattern.CASE_INSENSITIVE
        );
        Matcher m = pairPattern.matcher(ansText.replaceAll("\\r?\\n+", " "));
        while (m.find()) {
            try {
                int num = Integer.parseInt(m.group(1).trim());
                String val = cleanAnswerValue(m.group(2));
                if (!val.isEmpty()) map.put(num, val);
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
                    if (!val.isEmpty()) map.put(num, val);
                } else {
                    String val = cleanAnswerValue(line);
                    if (!val.isEmpty()) map.put(autoIdx++, val);
                }
            }
        }
        return map;
    }

    private List<String> parseOrderedAnswers(String ansText) {
        List<String> list = new ArrayList<>();
        if (ansText == null || ansText.isBlank()) return list;
        Map<Integer, String> byNum = parseAnswerMap(ansText);
        if (!byNum.isEmpty()) {
            List<Integer> keys = new ArrayList<>(byNum.keySet());
            Collections.sort(keys);
            for (Integer k : keys) list.add(byNum.get(k));
            return list;
        }
        for (String raw : ansText.split("\\r?\\n")) {
            String val = cleanAnswerValue(raw);
            if (!val.isEmpty()) list.add(val);
        }
        return list;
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
                    while ((len = zis.read(buf)) != -1) baos.write(buf, 0, len);
                    String xml = baos.toString(StandardCharsets.UTF_8)
                            .replaceAll("</w:p>", "\n")
                            .replaceAll("</w:tr>", "\n")
                            .replaceAll("</w:tc>", " ")
                            .replaceAll("<[^>]+>", " ")
                            .replace("&amp;", "&")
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

    private List<ParsedQuestion> parseQuestionsWithAnswers(String text) {
        List<ParsedQuestion> results = new ArrayList<>();
        if (text == null || text.isBlank()) return results;

        String normalizedText = text.replace("\r\n", "\n").replace("\r", "\n").replaceAll(
                "(?iu)(?<!^)(?<!\\n)\\s+((?:Câu|Question)\\s*\\d{1,3}(?:\\s*[:.\\-–\\)])?)(?=\\s|$)",
                "\n$1"
        );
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
        // Phần mở đầu trước "Câu 1" (tiêu đề đề thi, logo, hướng dẫn) không phải câu hỏi
        boolean sawQuestionStart = false;
        for (String rawLine : lines) {
            String line = rawLine.trim().replaceAll("\\s+", " ");
            if (line.isEmpty()) continue;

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
                if (!sawQuestionStart && qM.matches()) {
                    sawQuestionStart = true;
                    currentBlock.clear();
                    currentAnswer = "";
                    hasChoices = false;
                }
                if (!currentBlock.isEmpty()) {
                    addParsedBlock(results, currentNumber > 0 ? currentNumber : autoSeq - 1, currentBlock, currentAnswer, hasChoices);
                    currentBlock.clear();
                    currentAnswer = "";
                    hasChoices = false;
                }
                currentNumber = detectedNum;
                autoSeq = detectedNum + 1;
                if (remainderText != null && !remainderText.isEmpty()) {
                    if (choiceLine.matcher(remainderText).matches()) hasChoices = true;
                    currentBlock.add(remainderText);
                }
            } else {
                if (currentNumber == 0 && currentBlock.isEmpty()) currentNumber = autoSeq++;
                if (choiceLine.matcher(line).matches()) hasChoices = true;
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
        if (content.isEmpty()) return;
        String finalAns = cleanAnswerValue(answer);
        String qType = detectQuestionTypeFromBlockAndAnswer(content, hasChoices, finalAns);
        results.add(new ParsedQuestion(questionNumber, content, qType, finalAns, hasChoices));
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

    private String viewNameForCategory(String cat) {
        String c = cat != null ? cat.trim().toUpperCase(Locale.ROOT) : "QUIZ_15M";
        if ("MIDTERM".equals(c)) return "create-midterm";
        if ("FINAL".equals(c)) return "create-final";
        return "create-quiz15";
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

    private String mapGetString(Map<?, ?> map, String key, String defaultValue) {
        if (map == null || !map.containsKey(key) || map.get(key) == null) return defaultValue;
        return String.valueOf(map.get(key));
    }

    private String normalizeQuestionKey(String content, String questionType) {
        if (content == null) return "";
        String c = java.text.Normalizer.normalize(content, java.text.Normalizer.Form.NFC)
                .toLowerCase(Locale.ROOT)
                .replace('\u00a0', ' ')
                .trim();
        // Bỏ số thứ tự đầu câu như "Câu 1:", "1.", "(2)"
        c = c.replaceAll("^(câu|cau|question)\\s*\\d+\\s*[:.)\\-]?\\s*", "");
        c = c.replaceAll("^\\(?\\d+[.):\\-]\\s*", "");
        // Bỏ dấu câu thông thường (giữ lại các ký hiệu toán như + - * / = < >)
        c = c.replaceAll("[.,;:!?\"'“”‘’…\\[\\]{}]", " ").replaceAll("\\s+", " ").trim();
        String type = questionType != null ? questionType.trim().toUpperCase(Locale.ROOT) : "";
        if (!"FILL_BLANK".equals(type) && !LanguageQuestionSupport.isLanguageType(type)) type = "MULTIPLE_CHOICE";
        return type + "::" + c;
    }

    private String normalizeDifficulty(String raw, String fallback) {
        String val = (raw != null && !raw.isBlank()) ? raw.trim().toUpperCase(Locale.ROOT) : fallback;
        if ("EASY".equals(val) || "MEDIUM".equals(val) || "HARD".equals(val)) return val;
        return (fallback != null && !fallback.isBlank()) ? fallback.trim().toUpperCase(Locale.ROOT) : "MEDIUM";
    }

    private String cleanAnswerValue(String raw) {
        if (raw == null) return "";
        String s = raw.trim().replaceFirst("^(?:Đáp án|Dap an|Answer|Key)\\s*[\\.:\\-]?\\s*", "");
        s = s.replaceAll("[,;]+$", "").trim();
        if (s.contains("/")) {
            List<String> cleanParts = new ArrayList<>();
            for (String p : s.split("/")) {
                String trimmed = p.trim();
                if (!trimmed.isEmpty()) cleanParts.add(trimmed);
            }
            if (cleanParts.size() >= 2) return String.join("/", cleanParts);
        }
        if (s.matches("^[A-Da-d][\\.\\)]?$")) return s.substring(0, 1).toUpperCase(Locale.ROOT);
        return s;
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

    private static class DraftQuestionRow {
        final String content, questionType, difficultyLevel, correctAnswer;

        DraftQuestionRow(String content, String questionType, String difficultyLevel, String correctAnswer) {
            this.content = content;
            this.questionType = questionType;
            this.difficultyLevel = difficultyLevel;
            this.correctAnswer = correctAnswer;
        }
    }

    private static class ParsedQuestion {
        final int questionNumber;
        final String content, questionType;
        final String correctAnswer;
        final boolean hasChoices;

        ParsedQuestion(int questionNumber, String content, String questionType, String correctAnswer, boolean hasChoices) {
            this.questionNumber = questionNumber;
            this.content = content;
            this.questionType = questionType;
            this.correctAnswer = correctAnswer;
            this.hasChoices = hasChoices;
        }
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
}