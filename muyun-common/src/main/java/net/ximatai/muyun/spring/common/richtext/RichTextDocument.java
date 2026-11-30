package net.ximatai.muyun.spring.common.richtext;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** Canonical format for platform rich text documents. */
public final class RichTextDocument {
    public static final String FORMAT = "rich-text-v1";
    public static final String EXTENDED_FORMAT = "rich-text-v2";
    public static final int MAX_IMAGES = 20;
    public static final String DEFAULT_IMAGE_PLACEHOLDER = "[图片]";
    private static final Pattern FILE_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    // The same intentionally narrow HTTP(S) grammar is used by the browser codec.
    private static final Pattern LINK = Pattern.compile(
            "https?://[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?(?::[0-9]{1,5})?(?:[/?#][A-Za-z0-9._~:/?#@!$&'()*+,;=%-]*)?");
    private static final Set<String> TEXT_MARKS = Set.of("bold", "italic");
    private static final Set<String> EXTENDED_MARKS = Set.of("bold", "italic", "underline", "strike", "link");
    private static final java.util.List<String> MARK_ORDER = java.util.List.of("bold", "italic", "underline", "strike", "link");

    private RichTextDocument() {
    }
    private static final int MAX_TEXT = 50_000;
    private static final int MAX_JSON = 256 * 1024;
    private static final int MAX_DEPTH = 24;
    private static final int MAX_NODES = 4096;
    private static final JsonMapper JSON = JsonMapper.builder(JsonFactory.builder().streamReadConstraints(
                    StreamReadConstraints.builder().maxNestingDepth(2 * MAX_DEPTH + 4).build()).build())
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    /** Validates one nonempty document and returns the canonical JSON string. */
    public static String normalize(String value) {
        return normalize(value, false);
    }

    /** Validates and canonicalizes the document structure, including optional stable image references. */
    public static String normalizeExtended(String value) {
        return normalize(value, true);
    }

    private static String normalize(String value, boolean extended) {
        require(value != null && value.length() <= MAX_JSON);
        try {
            var source = JSON.readTree(value);
            require("doc".equals(typeOf(source)));
            var document = new Document(extended);
            String canonical = JSON.writeValueAsString(document.normalize(source, 1));
            require((document.hasVisibleText || document.images > 0) && canonical.length() <= MAX_JSON);
            return canonical;
        } catch (JsonProcessingException e) {
            throw invalid();
        }
    }

    /** Extracts references from a validated document or returns an empty set for legacy plain text. */
    public static Set<String> imageFileIds(Object value) {
        if (!(value instanceof String text) || !text.contains("inlineImage")) return Set.of();
        try {
            var canonical = normalizeExtended(text);
            var ids = new LinkedHashSet<String>();
            collectImageIds(JSON.readTree(canonical), ids);
            return java.util.Collections.unmodifiableSet(ids);
        } catch (IllegalArgumentException | JsonProcessingException exception) {
            return Set.of();
        }
    }

    private static void collectImageIds(JsonNode node, Set<String> ids) {
        if ("inlineImage".equals(typeOf(node))) ids.add(node.path("attrs").path("fileId").textValue());
        node.path("content").forEach(child -> collectImageIds(child, ids));
    }

    /** Projects a stored document to plain text for clients that read text-only protocol fields. */
    public static String toPlainText(String value) {
        return toPlainText(value, DEFAULT_IMAGE_PLACEHOLDER);
    }

    /** Projects a stored document using the reader's localized inline image placeholder. */
    public static String toPlainText(String value, String imagePlaceholder) {
        try {
            var text = new StringBuilder();
            appendPlainText(JSON.readTree(value), text, 0, imagePlaceholder);
            return text.toString();
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Invalid stored rich text", e);
        }
    }

    /** Tests whether a v1 document contains exactly the unformatted paragraphs of a plain text projection. */
    public static boolean matchesPlainTextDocument(String value, String plainText) {
        try {
            var expected = JSON.createObjectNode().put("type", "doc").putArray("content");
            for (String line : plainText.split("\\r\\n?|\\n", -1)) {
                var paragraph = expected.addObject().put("type", "paragraph");
                if (!line.isEmpty()) paragraph.putArray("content").addObject().put("type", "text").put("text", line);
            }
            return expected.equals(JSON.readTree(normalize(value)).path("content"));
        } catch (JsonProcessingException | IllegalArgumentException e) {
            return false;
        }
    }

    private static void appendPlainText(JsonNode node, StringBuilder text, int listDepth, String imagePlaceholder) {
        String type = typeOf(node);
        var children = node.path("content");
        switch (type) {
            case "text" -> text.append(node.path("text").textValue());
            case "inlineImage" -> text.append(imagePlaceholder);
            case "hardBreak" -> text.append('\n');
            case "paragraph", "heading" -> children.forEach(child -> appendPlainText(child, text, listDepth, imagePlaceholder));
            case "doc", "listItem", "blockquote" -> {
                for (int i = 0; i < children.size(); i++) {
                    if (i > 0) text.append('\n');
                    appendPlainText(children.get(i), text, listDepth, imagePlaceholder);
                }
            }
            case "orderedList", "bulletList" -> {
                long start = node.path("attrs").path("start").asLong(1);
                for (int i = 0; i < children.size(); i++) {
                    if (i > 0) text.append('\n');
                    text.append("  ".repeat(listDepth));
                    if ("orderedList".equals(type)) text.append(start + i).append(". ");
                    else text.append("• ");
                    appendPlainText(children.get(i), text, listDepth + 1, imagePlaceholder);
                }
            }
            default -> throw new IllegalStateException("Unknown stored rich text node type");
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid rich text document or size exceeds the supported limits");
    }

    private static void require(boolean condition) {
        if (!condition) throw invalid();
    }

    private static String typeOf(JsonNode node) {
        require(node != null && node.isObject() && node.path("type").isTextual());
        return node.get("type").textValue();
    }

    private static final Set<String> BLOCKS = Set.of("paragraph", "bulletList", "orderedList");
    private static final Set<String> EXTENDED_BLOCKS = Set.of("paragraph", "bulletList", "orderedList", "heading", "blockquote");
    private static final Set<String> INLINE = Set.of("text", "hardBreak");
    private static final Set<String> INLINE_EXTENDED = Set.of("text", "hardBreak", "inlineImage");
    private static final Set<String> ITEMS = Set.of("listItem");

    private static final class Document {
        private final boolean extended;
        private int nodes;
        private int images;

        Document(boolean extended) {
            this.extended = extended;
        }

        private int textLength;
        private boolean hasVisibleText;

        ObjectNode normalize(JsonNode source, int depth) {
            require(depth <= MAX_DEPTH && ++nodes <= MAX_NODES);
            String type = typeOf(source);
            var result = JSON.createObjectNode().put("type", type);
            switch (type) {
                case "doc", "blockquote" -> normalizeChildren(source, result, extended ? EXTENDED_BLOCKS : BLOCKS, depth);
                case "heading" -> {
                    var attrs = source.path("attrs");
                    var level = attrs.path("level");
                    require(extended && attrs.isObject() && attrs.size() == 1 && level.isIntegralNumber()
                            && level.canConvertToInt() && (level.intValue() == 2 || level.intValue() == 3));
                    result.putObject("attrs").put("level", level.intValue());
                    normalizeChildren(source, result, INLINE_EXTENDED, depth);
                }
                case "listItem" -> {
                    require("paragraph".equals(typeOf(source.path("content").get(0))));
                    normalizeChildren(source, result, extended ? EXTENDED_BLOCKS : BLOCKS, depth);
                }
                case "bulletList" -> normalizeChildren(source, result, ITEMS, depth);
                case "orderedList" -> {
                    if (source.has("attrs")) {
                        var attrs = source.get("attrs");
                        require(attrs.isObject() && attrs.size() == 1);
                        var start = attrs.path("start");
                        require(start.isIntegralNumber() && start.canConvertToInt() && start.intValue() >= 1);
                        if (start.intValue() != 1) result.putObject("attrs").put("start", start.intValue());
                    }
                    normalizeChildren(source, result, ITEMS, depth);
                }
                case "paragraph" -> normalizeChildren(source, result, extended ? INLINE_EXTENDED : INLINE, depth);
                case "inlineImage" -> {
                    require(source.size() == 2 && ++images <= MAX_IMAGES);
                    var attrs = source.path("attrs");
                    var id = attrs.path("fileId");
                    require(attrs.isObject() && attrs.size() == 1 && id.isTextual() && FILE_ID.matcher(id.textValue()).matches());
                    result.putObject("attrs").put("fileId", id.textValue());
                }
                case "text", "hardBreak" -> {
                    if ("text".equals(type)) normalizeText(source, result);
                    if (source.has("marks")) normalizeMarks(source.get("marks"), result);
                    require(source.propertyStream().allMatch(field -> switch (field.getKey()) {
                        case "type", "marks" -> true;
                        case "text" -> "text".equals(type);
                        default -> false;
                    }));
                }
                default -> throw invalid();
            }
            return result;
        }

        private void normalizeChildren(JsonNode source, ObjectNode result, Set<String> allowed, int depth) {
            String type = result.get("type").textValue();
            var children = source.path("content");
            boolean allowsEmpty = "paragraph".equals(type) || "heading".equals(type);
            require(children.isArray() || (allowsEmpty && children.isMissingNode()));
            require(allowsEmpty || !children.isEmpty());
            require(source.propertyStream().allMatch(field -> switch (field.getKey()) {
                case "type", "content" -> true;
                case "attrs" -> "orderedList".equals(type) || "heading".equals(type);
                default -> false;
            }));
            if (children.isEmpty()) return;
            var content = result.putArray("content");
            for (var child : children) {
                require(allowed.contains(typeOf(child)));
                content.add(normalize(child, depth + 1));
            }
        }

        private void normalizeText(JsonNode source, ObjectNode result) {
            var text = source.path("text");
            require(text.isTextual() && !text.textValue().isEmpty());
            String value = text.textValue();
            textLength += value.length();
            require(textLength <= MAX_TEXT);
            for (int i = 0; i < value.length();) {
                int c = value.codePointAt(i);
                require(c != 0 && Character.getType(c) != Character.SURROGATE);
                hasVisibleText |= !Character.isWhitespace(c) && !Character.isSpaceChar(c)
                        && !Character.isISOControl(c) && Character.getType(c) != Character.FORMAT;
                i += Character.charCount(c);
            }
            result.put("text", value);
        }

        private void normalizeMarks(JsonNode marks, ObjectNode result) {
            var allowed = extended ? EXTENDED_MARKS : TEXT_MARKS;
            require(marks.isArray() && marks.size() <= allowed.size());
            var seen = new java.util.HashMap<String, String>();
            for (var mark : marks) {
                String type = typeOf(mark);
                require(allowed.contains(type) && !seen.containsKey(type));
                if ("link".equals(type)) {
                    var attrs = mark.path("attrs");
                    var href = attrs.path("href");
                    require(mark.size() == 2 && attrs.isObject() && attrs.size() == 1 && href.isTextual());
                    String url = href.textValue();
                    require(url.length() <= 2048 && LINK.matcher(url).matches());
                    seen.put(type, url);
                } else {
                    require(mark.size() == 1);
                    seen.put(type, null);
                }
            }
            if (seen.isEmpty()) return;
            var canonical = result.putArray("marks");
            for (String type : MARK_ORDER) {
                if (!seen.containsKey(type)) continue;
                var mark = canonical.addObject().put("type", type);
                if ("link".equals(type)) mark.putObject("attrs").put("href", seen.get(type));
            }
        }
    }
}
