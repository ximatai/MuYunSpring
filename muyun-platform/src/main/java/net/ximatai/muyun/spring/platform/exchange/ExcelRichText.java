package net.ximatai.muyun.spring.platform.exchange;

import net.ximatai.muyun.spring.common.exception.PlatformErrors;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.i18n.TextReference;
import net.ximatai.muyun.spring.common.richtext.RichTextDocument;
import org.apache.poi.ss.SpreadsheetVersion;

import java.util.Map;

/** Cell representation of a rich text document, without a file transfer channel. */
public final class ExcelRichText {
    public static final String MANAGED_IN_RECORD =
            "[请在记录中编辑富文本 / Edit rich text in the record]";
    public static final String COLUMN_HINT = " (无图 JSON / Image-free JSON)";
    private static final int MAX_LENGTH = SpreadsheetVersion.EXCEL2007.getMaxTextLength();

    private ExcelRichText() {}

    public static String exportValue(Object value) {
        if (value == null) return null;
        if (!(value instanceof String text) || text.length() > MAX_LENGTH) return MANAGED_IN_RECORD;
        try {
            String document = RichTextDocument.normalizeExtended(text);
            return canExchange(document) ? document : MANAGED_IN_RECORD;
        } catch (IllegalArgumentException invalidStoredDocument) {
            return MANAGED_IN_RECORD;
        }
    }

    public static String importValue(String value, String title) {
        if (MANAGED_IN_RECORD.equals(value)) throw editInRecord(title);
        try {
            String document = RichTextDocument.normalizeExtended(value);
            if (canExchange(document)) return document;
        } catch (IllegalArgumentException invalidDocument) {
            // Keep the submitted content out of the diagnostic.
        }
        throw PlatformErrors.badRequestText(TextReference.code(
                "platform.rejection.excel-rich-text.invalid-cell",
                "Provide rich text JSON without images within the Excel cell limit for {field}, or edit in the record"),
                Map.of("field", title));
    }

    public static PlatformException editInRecord(String title) {
        return PlatformErrors.badRequestText(TextReference.code(
                "platform.rejection.excel-rich-text.edit-in-record",
                "Edit rich text for {field} in the record. Excel can only change documents without images that fit in one cell"),
                Map.of("field", title));
    }

    private static boolean canExchange(String document) {
        return document.length() <= MAX_LENGTH && RichTextDocument.imageFileIds(document).isEmpty();
    }
}
