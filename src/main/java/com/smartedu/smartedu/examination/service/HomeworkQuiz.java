package com.smartedu.smartedu.examination.service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bài tập về nhà tự chấm: danh sách câu hỏi từ ngân hàng được lưu kèm trong mô tả bài tập
 * dưới dạng thẻ {@code [quiz:842,843,...]} (không cần đổi cấu trúc bảng teacher_lesson_homeworks).
 * Thẻ này không hiển thị cho người dùng.
 */
public final class HomeworkQuiz {

    public static final Pattern MARKER = Pattern.compile("\\s*\\[quiz:([0-9,\\s]*)\\]");

    /** Ghi chú bài nộp tự chấm bắt đầu bằng tiền tố này. */
    public static final String AUTO_NOTE_PREFIX = "[Tự chấm]";

    private HomeworkQuiz() {
    }

    public static List<Integer> questionIds(String description) {
        List<Integer> out = new ArrayList<>();
        if (description == null) return out;
        Matcher m = MARKER.matcher(description);
        if (!m.find()) return out;
        Set<Integer> seen = new LinkedHashSet<>();
        for (String tok : m.group(1).split(",")) {
            try {
                int v = Integer.parseInt(tok.trim());
                if (v > 0 && seen.add(v)) out.add(v);
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    public static String csv(String description) {
        StringBuilder sb = new StringBuilder();
        for (Integer id : questionIds(description)) {
            if (sb.length() > 0) sb.append(',');
            sb.append(id);
        }
        return sb.toString();
    }

    /** Mô tả bài tập để hiển thị (bỏ thẻ danh sách câu hỏi). */
    public static String visibleText(String description) {
        if (description == null) return "";
        return MARKER.matcher(description).replaceAll("").trim();
    }
}
