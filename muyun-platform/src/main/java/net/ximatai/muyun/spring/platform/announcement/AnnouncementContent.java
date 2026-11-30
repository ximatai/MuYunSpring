package net.ximatai.muyun.spring.platform.announcement;

import java.time.Instant;

/** Authored draft fields, copied unchanged into the published version. */
public record AnnouncementContent(
        String title,
        String body,
        Instant expiresAt,
        AnnouncementAudience visibility,
        boolean signatureRequired,
        AnnouncementAudience signatureAudience
) {
}
