package net.ximatai.muyun.spring.platform.notification.mail;

import net.ximatai.muyun.spring.common.richtext.RichTextDocument;

import java.util.Set;

import static net.ximatai.muyun.spring.platform.notification.mail.InternalMailService.warning;

/** A missing format denotes the original plain text protocol. */
record InternalMailBody(String value, String format) {
    private static final int MAX_TEXT = 50_000;
    static final String RICH_TEXT = RichTextDocument.FORMAT;

    static final String RICH_TEXT_EXTENDED = RichTextDocument.EXTENDED_FORMAT;

    static InternalMailBody parse(String value, String format) {
        if (format == null) {
            if (value == null || value.isBlank() || value.strip().length() > MAX_TEXT) {
                throw warning("invalid-body", "请输入不超过 50000 字的站内信正文或回复");
            }
            return new InternalMailBody(value.strip(), null);
        }
        try {
            if (RICH_TEXT_EXTENDED.equals(format)) return new InternalMailBody(RichTextDocument.normalizeExtended(value), format);
            if (!RICH_TEXT.equals(format)) throw new IllegalArgumentException("Unsupported body format");
            return new InternalMailBody(RichTextDocument.normalize(value), format);
        } catch (IllegalArgumentException e) {
            throw warning("invalid-rich-body", "富文本正文无效或超出支持范围");
        }
    }

    static InternalMailBody forReader(String value, String format, boolean acceptsRichText) {
        return forReader(value, format, acceptsRichText ? 1 : 0);
    }

    static InternalMailBody forReader(String value, String format, int richTextVersion) {
        return forReader(value, format, richTextVersion, RichTextDocument.DEFAULT_IMAGE_PLACEHOLDER);
    }

    static InternalMailBody forReader(String value, String format, int richTextVersion, String imagePlaceholder) {
        if (format == null || RICH_TEXT.equals(format) && richTextVersion >= 1
                || RICH_TEXT_EXTENDED.equals(format) && richTextVersion >= 2) return new InternalMailBody(value, format);
        if (!RICH_TEXT.equals(format) && !RICH_TEXT_EXTENDED.equals(format)) throw warning("invalid-rich-body", "富文本正文无效或超出支持范围");
        try {
            return new InternalMailBody(RichTextDocument.toPlainText(value, imagePlaceholder), null);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Invalid stored internal mail body", e);
        }
    }

    /** Returns whether the revision just echoes a localized or historical downgrade projection. */
    boolean echoesProjection(String body, String format, Set<String> imagePlaceholders) {
        if (format != null && !RICH_TEXT.equals(format)) return false;
        return imagePlaceholders.stream()
                .map(placeholder -> forReader(value, this.format, 0, placeholder).value())
                .anyMatch(projected -> format == null ? projected.equals(body)
                        : RichTextDocument.matchesPlainTextDocument(body, projected));
    }
}
