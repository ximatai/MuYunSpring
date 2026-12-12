package net.ximatai.muyun.spring.platform.save;

import com.fasterxml.jackson.databind.ObjectMapper;
import net.ximatai.muyun.spring.platform.metadata.ChildMetadataReference;
import net.ximatai.muyun.spring.platform.ui.PagePublicationReference;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OperationReceiptReferencesTest {
    private final ObjectMapper json = new ObjectMapper();
    private final OperationReceiptReferences references = new OperationReceiptReferences(
            List.of(new RecordSaveReference(), new ChildMetadataReference(), new PagePublicationReference()));

    @Test void delegatesOnlyKnownKindsAndRejectsDuplicateOrExecutableReferences() {
        var child = json.createObjectNode().put("kind", "child-metadata").put("moduleAlias", "sales.order")
                .put("requestId", "original-request-123").put("relationId", "main");
        var publication = json.createObjectNode().put("kind", "page-publication").put("variantId", "variant")
                .put("revisionId", "revision").put("contentDigest", "a".repeat(64));
        for (var reference : List.of(child, publication)) {
            references.validate(reference);
            assertThatThrownBy(() -> references.validate(reference.deepCopy().put("body", "write")))
                    .hasMessageContaining("不能包含写入参数");
        }
        assertThatThrownBy(() -> references.validate(child.put("relationId", "../invalid")))
                .hasMessageContaining("relationId");
        assertThatThrownBy(() -> references.validate(publication.put("contentDigest", "invalid")))
                .hasMessageContaining("contentDigest");
        assertThatThrownBy(() -> references.validate(child.put("kind", "unknown"))).hasMessageContaining("不支持");
        assertThatThrownBy(() -> new OperationReceiptReferences(List.of(new RecordSaveReference(), new RecordSaveReference())))
                .isInstanceOf(IllegalStateException.class);
    }
}
