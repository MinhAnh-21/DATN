package com.smartedu.smartedu.examination.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tải câu hỏi theo danh sách mã và chấm bài tự động. Dùng chung cho bài kiểm tra / bài thi
 * và bài tập về nhà tự chấm (trắc nghiệm, điền từ, nghe, nói, viết chữ Hán).
 */
@Service
public class ExamQuestionService {

    @PersistenceContext
    private EntityManager entityManager;

    /** Kết quả chấm: số câu đúng, tổng số câu, điểm thang 10, nhật ký câu trả lời "id=đáp án;...". */
    public record Result(int correct, int total, double score, String answersLog) {
    }

    /** Chấm bài: {@code answerOf} trả về câu trả lời của học sinh theo tên ô "q_&lt;mã câu&gt;". */
    public Result grade(List<Map<String, Object>> questions, Function<String, String> answerOf) {
        int total = questions.size();
        int correct = 0;
        StringBuilder answersLog = new StringBuilder();
        for (Map<String, Object> q : questions) {
            String given = answerOf.apply("q_" + q.get("id"));
            given = given != null ? given.trim() : "";
            String expected = String.valueOf(q.getOrDefault("correctAnswer", "")).trim();
            boolean ok;
            if (Boolean.TRUE.equals(q.get("writing"))) {
                ok = LanguageQuestionSupport.writingMatches(given, expected);
            } else if (Boolean.TRUE.equals(q.get("speaking"))) {
                ok = LanguageQuestionSupport.speakingMatches(given, expected);
            } else if (Boolean.TRUE.equals(q.get("fill"))) {
                ok = !given.isEmpty() && matchesFill(given, expected);
            } else {
                ok = !given.isEmpty() && !expected.isEmpty()
                        && given.substring(0, 1).equalsIgnoreCase(expected.substring(0, 1));
            }
            if (ok) correct++;
            if (answersLog.length() > 0) answersLog.append(';');
            answersLog.append(q.get("id")).append('=').append(given.replace(";", ",").replace("=", " "));
        }
        double score = total > 0 ? Math.round(correct * 10.0 / total * 100.0) / 100.0 : 0.0;
        return new Result(correct, total, score, answersLog.toString());
    }

    private static final Pattern INLINE_OPTIONS = Pattern.compile(
            "(?:^|\\s)A[.)]\\s*(.*?)\\s+B[.)]\\s*(.*?)\\s+C[.)]\\s*(.*?)\\s+D[.)]\\s*(.*)$", Pattern.DOTALL);

    public List<Map<String, Object>> loadQuestions(String csv, boolean fillBlank) {
        List<Integer> ids = new ArrayList<>();
        Set<Integer> seen = new LinkedHashSet<>();
        if (csv != null) {
            for (String tok : csv.split(",")) {
                try {
                    int v = Integer.parseInt(tok.trim());
                    if (seen.add(v)) ids.add(v);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        if (ids.isEmpty()) return out;
        Map<Integer, Map<String, Object>> byId = new LinkedHashMap<>();
        try {
            List<?> rows = entityManager.createNativeQuery(
                            "SELECT id_question, content, options, correct_answer, question_type FROM questions WHERE id_question IN (:ids)")
                    .setParameter("ids", ids).getResultList();
            for (Object raw : rows) {
                Object[] r = (Object[]) raw;
                int id = ((Number) r[0]).intValue();
                String content = r[1] != null ? String.valueOf(r[1]) : "";
                String qType = r.length > 4 && r[4] != null ? String.valueOf(r[4]).trim().toUpperCase(Locale.ROOT) : "";
                // Câu Nói: học sinh bật mic nói nghĩa, không có lựa chọn A-D
                boolean speaking = LanguageQuestionSupport.SPEAKING.equals(qType);
                // Câu Viết: học sinh viết tay từng chữ Hán lên màn hình
                boolean writing = LanguageQuestionSupport.WRITING.equals(qType);
                List<Map<String, String>> choices = new ArrayList<>();
                if (!fillBlank && !speaking && !writing) {
                    List<String> opts = splitOptions(r[2] != null ? String.valueOf(r[2]) : "");
                    if (opts.isEmpty()) {
                        Matcher mt = INLINE_OPTIONS.matcher(content);
                        if (mt.find()) {
                            content = content.substring(0, mt.start()).trim();
                            for (int i = 1; i <= 4; i++) opts.add(mt.group(i).trim());
                        }
                    }
                    String[] letters = {"A", "B", "C", "D", "E", "F"};
                    for (int i = 0; i < opts.size() && i < letters.length; i++) {
                        String text = opts.get(i).replaceFirst("^[A-Fa-f][.)]\\s*", "");
                        Map<String, String> c = new LinkedHashMap<>();
                        c.put("letter", letters[i]);
                        c.put("text", text);
                        choices.add(c);
                    }
                }
                Map<String, Object> q = new LinkedHashMap<>();
                q.put("id", id);
                q.put("content", content);
                q.put("type", qType);
                q.put("speaking", speaking);
                q.put("writing", writing);
                q.put("fill", !speaking && !writing && (fillBlank || choices.isEmpty()));
                q.put("choices", choices);
                q.put("correctAnswer", r[3] != null ? String.valueOf(r[3]) : "");
                byId.put(id, q);
            }
        } catch (Exception ignored) {
        }
        for (Integer id : ids) {
            Map<String, Object> q = byId.get(id);
            if (q != null) out.add(q);
        }
        return out;
    }

    /** Lựa chọn đáp án: JSON ["A","B"], xuống dòng, | hoặc ; */
    private List<String> splitOptions(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        String s = raw.trim();
        if (s.isEmpty()) return out;
        if (s.startsWith("[") && s.endsWith("]")) {
            s = s.substring(1, s.length() - 1);
            for (String part : s.split("\",\\s*\"|',\\s*'")) {
                String t = part.trim();
                if (t.startsWith("\"") || t.startsWith("'")) t = t.substring(1);
                if (t.endsWith("\"") || t.endsWith("'")) t = t.substring(0, t.length() - 1);
                t = t.replace("\\\"", "\"").trim();
                if (!t.isEmpty()) out.add(t);
            }
            return out;
        }
        String[] parts = s.contains("\n") ? s.split("\\r?\\n")
                : (s.contains("|") ? s.split("\\|") : (s.contains(";") ? s.split(";") : new String[]{s}));
        for (String p : parts) {
            String t = p.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    /** Điền từ: đúng nếu khớp một trong các đáp án (ngăn cách bởi | hoặc ;), bỏ qua hoa thường và khoảng trắng thừa. */
    private static boolean matchesFill(String given, String expected) {
        String g = normalize(given);
        if (g.isEmpty() || expected == null) return false;
        for (String alt : expected.split("[|;]")) {
            if (normalize(alt).equals(g)) return true;
        }
        return false;
    }

    private static String normalize(String s) {
        return s == null ? "" : s.trim().replaceAll("\\s+", " ").replaceAll("[.。]$", "").toLowerCase(Locale.ROOT);
    }

}
