package net.ximatai.muyun.spring.platform.web;

import net.ximatai.muyun.spring.platform.attachment.RichTextImageService;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

public final class RichTextImageResponse {
    private RichTextImageResponse() {}

    public static ResponseEntity<byte[]> from(RichTextImageService.Content content) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(content.mimeType()))
                .body(content.bytes());
    }
}
