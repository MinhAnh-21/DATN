package com.smartedu.smartedu.examination.service;

import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hiển thị nội dung câu hỏi trong Thymeleaf: thoát HTML cho phần chữ,
 * đổi thẻ [img:...] thành ảnh và [audio:...] thành trình phát âm thanh.
 * Dùng: th:utext="${#questionContent.html(q['content'])}" (xem QuestionContentDialect).
 */
@Component("questionContent")
public class QuestionContentRenderer {

    private static final Pattern MEDIA_MARKER = Pattern.compile(
            QuestionPdfExtractor.IMAGE_MARKER.pattern() + "|" + LanguageQuestionSupport.AUDIO_MARKER.pattern());

    public String html(Object raw) {
        if (raw == null) return "";
        String text = String.valueOf(raw);
        StringBuilder sb = new StringBuilder();
        Matcher m = MEDIA_MARKER.matcher(text);
        int last = 0;
        while (m.find()) {
            sb.append(HtmlUtils.htmlEscape(text.substring(last, m.start())));
            if (m.group(1) != null) {
                sb.append("<img class=\"q-img\" src=\"/question-images/").append(m.group(1))
                        .append("\" alt=\"Hình minh họa\" loading=\"lazy\">");
            } else {
                sb.append("<audio class=\"q-audio\" controls preload=\"none\" controlsList=\"nodownload\" src=\"/question-media/")
                        .append(m.group(2)).append("\"></audio>");
            }
            last = m.end();
        }
        sb.append(HtmlUtils.htmlEscape(text.substring(last)));
        return sb.toString();
    }

    /** Nội dung chỉ có chữ (bỏ thẻ ảnh/âm thanh) - dùng cho tiêu đề, thông báo. */
    public String plain(Object raw) {
        if (raw == null) return "";
        String s = QuestionPdfExtractor.IMAGE_MARKER.matcher(String.valueOf(raw)).replaceAll("[hình]");
        return LanguageQuestionSupport.AUDIO_MARKER.matcher(s).replaceAll("[âm thanh]").trim();
    }

    /** Mô tả bài tập về nhà để hiển thị (bỏ thẻ [quiz:...] chứa danh sách câu hỏi tự chấm). */
    public String homeworkText(String description) {
        return HomeworkQuiz.visibleText(description);
    }

    /** Số câu hỏi tự chấm của bài tập về nhà (0 nếu là bài tập nộp tệp). */
    public int homeworkQuizCount(String description) {
        return HomeworkQuiz.questionIds(description).size();
    }
}
