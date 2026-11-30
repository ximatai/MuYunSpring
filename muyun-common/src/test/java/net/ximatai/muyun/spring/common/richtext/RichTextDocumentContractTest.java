package net.ximatai.muyun.spring.common.richtext;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class RichTextDocumentContractTest {
    @Test
    void validatesTheSharedV1Vectors() throws Exception {
        var cases = new ObjectMapper().readTree(Files.readString(sharedVectors(1)));
        assertThat(cases).isNotEmpty();
        for (var sample : cases) {
            String name = sample.required("name").asText();
            String document = sample.required("document").asText();
            if (sample.required("valid").asBoolean()) {
                String normalized = RichTextDocument.normalize(document);
                assertThat(RichTextDocument.normalize(normalized)).as(name).isEqualTo(normalized);
            } else {
                assertThatIllegalArgumentException().as(name)
                        .isThrownBy(() -> RichTextDocument.normalize(document));
            }
        }
    }

    @Test
    void validatesTheSharedV2VectorsAndProjectsImagesForLegacyReaders() throws Exception {
        var cases = new ObjectMapper().readTree(Files.readString(sharedVectors(2)));
        for (var sample : cases) {
            String name = sample.required("name").asText();
            String document = sample.required("document").asText();
            assertThatIllegalArgumentException().as(name).isThrownBy(() -> RichTextDocument.normalize(document));
            if (sample.required("valid").asBoolean()) {
                String normalized = RichTextDocument.normalizeExtended(document);
                assertThat(RichTextDocument.normalizeExtended(normalized)).as(name).isEqualTo(normalized);
                assertThat(RichTextDocument.imageFileIds(normalized)).as(name).hasSize(1);
                assertThat(RichTextDocument.toPlainText(normalized)).as(name).contains("[图片]");
                sample.path("projections").properties().forEach(projection ->
                        assertThat(RichTextDocument.toPlainText(normalized, projection.getKey()))
                                .as(name).isEqualTo(projection.getValue().asText()));
            } else {
                assertThatIllegalArgumentException().as(name)
                        .isThrownBy(() -> RichTextDocument.normalizeExtended(document));
            }
        }
    }

    private static Path sharedVectors(int version) {
        for (Path current = Path.of("").toAbsolutePath(); current != null; current = current.getParent()) {
            Path candidate = current.resolve("contracts/rich-text-v" + version + "-vectors.json");
            if (Files.isRegularFile(candidate)) return candidate;
        }
        throw new IllegalStateException("Rich text contract fixture not found");
    }
}
