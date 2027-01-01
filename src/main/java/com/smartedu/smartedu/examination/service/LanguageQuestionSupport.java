package com.smartedu.smartedu.examination.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Hai dạng câu hỏi dành riêng cho môn ngôn ngữ:
 * <ul>
 *   <li>{@code LISTENING} - nghe đoạn âm thanh rồi chọn đáp án A-D. Trong tệp câu hỏi giáo viên ghi
 *       {@code [audio:ten-tep.mp3]} và tải tệp âm thanh đó lên cùng lúc.</li>
 *   <li>{@code SPEAKING} - đề bài là câu tiếng Trung / tiếng Anh, học sinh bật mic nói nghĩa tiếng Việt.
 *       Trong tệp câu hỏi giáo viên mở đầu câu bằng {@code [NÓI]}; tệp đáp án ghi nghĩa đúng,
 *       nhiều cách nói được chấp nhận thì ngăn cách bằng dấu {@code |}.</li>
 *   <li>{@code WRITING} - chỉ dùng cho môn tiếng Trung: đề bài là câu nghĩa tiếng Việt, học sinh viết tay
 *       từng chữ Hán lên màn hình rồi ghép lại thành câu. Giáo viên mở đầu câu bằng {@code [VIẾT]};
 *       tệp đáp án ghi câu chữ Hán đúng.</li>
 * </ul>
 */
@Service
public class LanguageQuestionSupport {

    public static final String LISTENING = "LISTENING";
    public static final String SPEAKING = "SPEAKING";
    public static final String WRITING = "WRITING";

    /** Thẻ âm thanh đã lưu trong nội dung câu hỏi. */
    public static final Pattern AUDIO_MARKER =
            Pattern.compile("\\[audio:([a-f0-9]{32}\\.(?:" + QuestionImageStore.AUDIO_EXTENSIONS + "))\\]");

    /** Thẻ âm thanh trong tệp giáo viên tải lên: [audio: ten tep.mp3]. */
    public static final Pattern SOURCE_AUDIO_MARKER =
            Pattern.compile("\\[\\s*audio\\s*:\\s*([^\\]]+?)\\s*\\]", Pattern.CASE_INSENSITIVE);

    /** Thẻ đánh dấu câu hỏi nói ở đầu câu. */
    public static final Pattern SPEAKING_TAG =
            Pattern.compile("^\\s*\\[\\s*(?:NÓI|NOI|SPEAKING|SPEAK)\\s*\\]\\s*", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Thẻ đánh dấu câu hỏi viết chữ Hán ở đầu câu. */
    public static final Pattern WRITING_TAG =
            Pattern.compile("^\\s*\\[\\s*(?:VIẾT|VIET|WRITING|WRITE)\\s*\\]\\s*", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Câu nói được tính đúng khi giống đáp án từ mức này trở lên (0..1). */
    private static final double SPEAKING_PASS_RATIO = 0.8;

    private final List<String> languageKeywords;
    private final List<String> chineseKeywords;

    public LanguageQuestionSupport(
            @Value("${app.language-subject-keywords:tiếng,ngoại ngữ,ngôn ngữ,anh văn,english,hsk,toeic,ielts,trung,nhật,hàn,pháp,đức,chinese,japanese,korean}")
            String keywords,
            @Value("${app.chinese-subject-keywords:trung,hán,hoa ngữ,hsk,chinese,中文,汉语}")
            String chineseKeywords) {
        this.languageKeywords = splitKeywords(keywords);
        this.chineseKeywords = splitKeywords(chineseKeywords);
    }

    private static List<String> splitKeywords(String keywords) {
        List<String> list = new ArrayList<>();
        for (String k : keywords.split(",")) {
            String t = k.trim().toLowerCase(Locale.ROOT);
            if (!t.isEmpty()) list.add(t);
        }
        return List.copyOf(list);
    }

    /** Môn tiếng Trung (cấu hình bằng app.chinese-subject-keywords) - nơi được dùng câu hỏi viết chữ Hán. */
    public boolean isChineseSubject(String subjectName) {
        if (subjectName == null) return false;
        String n = subjectName.toLowerCase(Locale.ROOT);
        for (String k : chineseKeywords) {
            if (n.contains(k)) return true;
        }
        return false;
    }

    /** Môn ngôn ngữ: tên môn chứa một trong các từ khóa (cấu hình bằng app.language-subject-keywords). */
    public boolean isLanguageSubject(String subjectName) {
        if (subjectName == null) return false;
        String n = subjectName.toLowerCase(Locale.ROOT);
        for (String k : languageKeywords) {
            if (n.contains(k)) return true;
        }
        return false;
    }

    public static boolean isLanguageType(String questionType) {
        return LISTENING.equals(questionType) || SPEAKING.equals(questionType) || WRITING.equals(questionType);
    }

    /** Chấm câu viết chữ Hán: phải đúng từng chữ, bỏ qua khoảng trắng và dấu câu. */
    public static boolean writingMatches(String given, String expected) {
        String g = normalizeWritten(given);
        if (g.isEmpty() || expected == null) return false;
        for (String alt : expected.split("[|;/]")) {
            String e = normalizeWritten(alt);
            if (!e.isEmpty() && e.equals(g)) return true;
        }
        return false;
    }

    static String normalizeWritten(String s) {
        if (s == null) return "";
        return Normalizer.normalize(s, Normalizer.Form.NFKC).replaceAll("[\\s\\p{P}\\p{S}]+", "");
    }

    /**
     * Chấm câu nói: so sánh câu học sinh nói (đã chuyển thành chữ) với từng đáp án chấp nhận được.
     * Bỏ dấu câu, hoa thường, dấu thanh; cho phép sai lệch nhỏ do nhận dạng giọng nói.
     */
    public static boolean speakingMatches(String given, String expected) {
        String g = normalizeSpoken(given);
        if (g.isEmpty() || expected == null) return false;
        for (String alt : expected.split("[|;/]")) {
            String e = normalizeSpoken(alt);
            if (e.isEmpty()) continue;
            if (e.equals(g) || similarity(e, g) >= SPEAKING_PASS_RATIO) return true;
        }
        return false;
    }

    static String normalizeSpoken(String s) {
        if (s == null) return "";
        String t = s.toLowerCase(Locale.ROOT).replace('đ', 'd');
        t = Normalizer.normalize(t, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        t = t.replaceAll("[^\\p{L}\\p{N}]+", " ").trim().replaceAll("\\s+", " ");
        return t;
    }

    /** 1 - (khoảng cách Levenshtein / độ dài chuỗi dài hơn). */
    static double similarity(String a, String b) {
        int n = a.length(), m = b.length();
        if (n == 0 && m == 0) return 1;
        int[] prev = new int[m + 1], cur = new int[m + 1];
        for (int j = 0; j <= m; j++) prev[j] = j;
        for (int i = 1; i <= n; i++) {
            cur[0] = i;
            for (int j = 1; j <= m; j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev; prev = cur; cur = tmp;
        }
        return 1.0 - (double) prev[m] / Math.max(n, m);
    }
}
