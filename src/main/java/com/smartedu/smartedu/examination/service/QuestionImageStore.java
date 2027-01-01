package com.smartedu.smartedu.examination.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Lưu tệp đa phương tiện của câu hỏi (ảnh trích từ PDF, tệp âm thanh cho câu hỏi nghe) ra thư mục trên đĩa.
 * Tên tệp là mã băm SHA-256 của nội dung, nên cùng một tệp chỉ lưu một lần
 * và câu hỏi tải lên lại vẫn được nhận diện là trùng.
 */
@Service
public class QuestionImageStore {

    /** Định dạng được phép và kiểu MIME khi trả về cho trình duyệt. */
    public static final Map<String, MediaType> MEDIA_TYPES = Map.of(
            "png", MediaType.IMAGE_PNG,
            "mp3", MediaType.parseMediaType("audio/mpeg"),
            "wav", MediaType.parseMediaType("audio/wav"),
            "ogg", MediaType.parseMediaType("audio/ogg"),
            "m4a", MediaType.parseMediaType("audio/mp4"),
            "webm", MediaType.parseMediaType("audio/webm"));

    public static final String AUDIO_EXTENSIONS = "mp3|wav|ogg|m4a|webm";

    /** Tên tệp hợp lệ: 32 ký tự hex + đuôi cho phép. Dùng để chặn truy cập đường dẫn tùy ý. */
    public static final Pattern FILE_NAME = Pattern.compile("^[a-f0-9]{32}\\.(png|" + AUDIO_EXTENSIONS + ")$");

    private final Path baseDir;

    public QuestionImageStore(@Value("${app.question-image-dir:${user.home}/smartedu-uploads/question-images}") String dir) {
        this.baseDir = Paths.get(dir).toAbsolutePath().normalize();
    }

    /** Lưu ảnh PNG và trả về tên tệp đã lưu. */
    public String savePng(byte[] pngBytes) throws IOException {
        return save(pngBytes, "png");
    }

    /** Lưu tệp với đuôi cho phép (png, mp3, wav, ogg, m4a, webm) và trả về tên tệp đã lưu. */
    public String save(byte[] bytes, String extension) throws IOException {
        String ext = extension == null ? "" : extension.toLowerCase(Locale.ROOT);
        if (!MEDIA_TYPES.containsKey(ext)) throw new IOException("Định dạng tệp không được hỗ trợ: " + extension);
        String name = sha256Hex(bytes).substring(0, 32) + "." + ext;
        Files.createDirectories(baseDir);
        Path target = baseDir.resolve(name);
        if (!Files.exists(target)) {
            Files.write(target, bytes);
        }
        return name;
    }

    /** Trả về đường dẫn tệp, hoặc null nếu tên không hợp lệ / tệp không tồn tại. */
    public Path resolve(String name) {
        if (name == null || !FILE_NAME.matcher(name).matches()) return null;
        Path p = baseDir.resolve(name).normalize();
        if (!p.startsWith(baseDir) || !Files.isRegularFile(p)) return null;
        return p;
    }

    public static MediaType mediaTypeOf(String name) {
        String ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        return MEDIA_TYPES.getOrDefault(ext, MediaType.APPLICATION_OCTET_STREAM);
    }

    private static String sha256Hex(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
