package net.ximatai.muyun.spring.platform.ui;

import com.fasterxml.jackson.databind.JsonNode;
import net.ximatai.muyun.spring.platform.save.OperationReceiptReferences;
import org.springframework.stereotype.Component;

import java.util.Set;

import static net.ximatai.muyun.spring.platform.save.OperationReceiptReferences.requireField;

@Component
public final class PagePublicationReference implements OperationReceiptReferences.Policy {
    @Override public String kind() { return "page-publication"; }
    @Override public Set<String> fields() {
        return Set.of("variantId", "revisionId", "contentDigest");
    }

    @Override public void validate(JsonNode value) {
        requireField(value, "variantId", "[a-zA-Z0-9_-]{1,80}");
        requireField(value, "revisionId", "[a-zA-Z0-9_-]{1,80}");
        requireField(value, "contentDigest", "[a-f0-9]{64}");
    }
}
