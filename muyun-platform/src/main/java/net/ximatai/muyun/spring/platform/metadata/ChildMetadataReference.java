package net.ximatai.muyun.spring.platform.metadata;

import com.fasterxml.jackson.databind.JsonNode;
import net.ximatai.muyun.spring.platform.save.OperationReceiptReferences;
import org.springframework.stereotype.Component;

import java.util.Set;

import static net.ximatai.muyun.spring.platform.save.OperationReceiptReferences.requireField;

@Component
public final class ChildMetadataReference implements OperationReceiptReferences.Policy {
    @Override public String kind() { return "child-metadata"; }
    @Override public Set<String> fields() {
        return Set.of("moduleAlias", "requestId", "relationId");
    }

    @Override public void validate(JsonNode value) {
        OperationReceiptReferences.requireModuleRequest(value);
        requireField(value, "relationId", "[a-zA-Z0-9_-]{1,80}");
    }
}
