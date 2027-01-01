package com.smartedu.smartedu.examination.controller;

import com.smartedu.smartedu.examination.service.QuestionImageStore;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/**
 * Trả về hình ảnh / âm thanh của câu hỏi cho người dùng đã đăng nhập.
 * Spring tự hỗ trợ yêu cầu Range nên trình phát âm thanh tua được.
 */
@Controller
public class QuestionImageController {

    private final QuestionImageStore imageStore;

    public QuestionImageController(QuestionImageStore imageStore) {
        this.imageStore = imageStore;
    }

    @GetMapping({"/question-images/{name:.+}", "/question-media/{name:.+}"})
    public ResponseEntity<Resource> media(@PathVariable("name") String name) {
        Path file = imageStore.resolve(name);
        if (file == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok()
                .contentType(QuestionImageStore.mediaTypeOf(name))
                // Tên tệp là mã băm nội dung nên tệp không bao giờ thay đổi.
                .cacheControl(CacheControl.maxAge(30, TimeUnit.DAYS).cachePrivate())
                .body(new FileSystemResource(file));
    }
}
