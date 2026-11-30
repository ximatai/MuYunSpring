package net.ximatai.muyun.spring.platform.notification.mail;

import net.ximatai.muyun.spring.ability.action.BusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

class InternalMailBodyTest {
    private static final String PARAGRAPH = """
            {"type":"paragraph","content":[{"type":"text","text":"记录"}]}""";

    @Test
    void preservesAllowedBlocksBreaksAndOrderedListNumbers() {
        String rows = """
                {"type":"listItem","content":[%s,{"type":"bulletList","content":[{"type":"listItem","content":[%s]}]}]}
                """.formatted(PARAGRAPH, PARAGRAPH);
        String blocks = """
                {"type":"paragraph"},{"type":"orderedList","attrs":{"start":3},"content":[%s]},
                {"type":"paragraph","content":[{"type":"hardBreak","marks":[{"type":"bold"}]}]}
                """.formatted(rows);
        var normalized = parse(doc(blocks));
        assertThat(normalized.value()).contains("\"start\":3", "\"type\":\"bulletList\"", "\"type\":\"hardBreak\"");
        assertThat(normalized.format()).isEqualTo("rich-text-v1");
        assertThat(InternalMailBody.forReader(normalized.value(), normalized.format(), false).value())
                .isEqualTo("\n3. 记录\n  • 记录\n\n");
        assertThat(parse(normalized.value())).isEqualTo(normalized);
        assertThat(InternalMailBody.parse("  <b>旧记录</b>  ", null)).isEqualTo(new InternalMailBody("<b>旧记录</b>", null));
    }

    @Test
    void validatesStructuralLimitsIndependentlyOfVisibleText() {
        String text = PARAGRAPH.replace("记录", "文".repeat(50_000));
        assertThat(parse(doc(text)).value()).contains("文".repeat(50_000));
        invalid(doc(text + "," + PARAGRAPH));
        invalid(" ".repeat(256 * 1024) + doc(PARAGRAPH));
        invalid(doc("{\"type\":\"paragraph\"},".repeat(4096) + PARAGRAPH));
        String nested = PARAGRAPH;
        for (int i = 0; i < 12; i++) {
            nested = "{\"type\":\"bulletList\",\"content\":[{\"type\":\"listItem\",\"content\":["
                    + PARAGRAPH + "," + nested + "]}]}";
        }
        invalid(doc(nested));
    }

    @Test
    void rejectsUnrecognizedFormatsNodesMarksAttributesAndMalformedDocuments() {
        assertThatThrownBy(() -> InternalMailBody.parse(doc(PARAGRAPH), "html")).isInstanceOf(BusinessException.class);
        invalid(doc("{\"type\":\"image\",\"attrs\":{\"src\":\"https://example.org\"}}"));
        invalid(doc(PARAGRAPH.replace("\"type\":\"text\"", "\"type\":\"text\",\"attrs\":{}")));
        invalid(doc(PARAGRAPH.replace("\"text\":\"记录\"", "\"text\":\"记录\",\"marks\":[{\"type\":\"italic\",\"attrs\":{}}]")));
        invalid(doc(PARAGRAPH.replace("\"记录\"", "\" \\u200B\\u00a0\"")));
        invalid(doc(PARAGRAPH.replace("\"记录\"", "\"\\u0000\"")));
        invalid(doc(PARAGRAPH.replace("\"记录\"", "\"\\uDC00\"")));
        invalid(doc(PARAGRAPH.replace("\"text\":\"记录\"", "\"text\":\"旧\",\"text\":\"新\"")));
        invalid(doc(PARAGRAPH) + "{}");
        invalid(doc("{\"type\":\"listItem\",\"content\":[" + PARAGRAPH + "]}"));
        invalid(doc("{\"type\":\"bulletList\",\"content\":[" + PARAGRAPH + "]}"));
        invalid(doc("{\"type\":\"orderedList\",\"attrs\":{\"start\":-1},\"content\":[{\"type\":\"listItem\",\"content\":[" + PARAGRAPH + "]}]}"));
        invalid(doc("{\"type\":\"paragraph\",\"content\":[" + PARAGRAPH + "]}"));
        invalid(doc("{\"type\":\"paragraph\",\"content\":null}"));
    }

    private static String doc(String blocks) {
        return "{\"type\":\"doc\",\"content\":[" + blocks + "]}";
    }

    private static InternalMailBody parse(String doc) {
        return InternalMailBody.parse(doc, "rich-text-v1");
    }

    private static void invalid(String doc) {
        assertThatThrownBy(() -> parse(doc)).isInstanceOf(BusinessException.class);
    }
}
