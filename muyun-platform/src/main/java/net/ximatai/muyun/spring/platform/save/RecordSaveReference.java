package net.ximatai.muyun.spring.platform.save;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.Set;

import static net.ximatai.muyun.spring.platform.save.OperationReceiptReferences.requireField;

@Component
public final class RecordSaveReference implements OperationReceiptReferences.Policy {
    @Override public String kind() { return "record-save"; }
    @Override public Set<String> fields() {
        return Set.of("moduleAlias", "requestId", "tenantId", "menuId", "pageContext", "pageSelection", "recordId");
    }

    @Override public void validate(JsonNode value) {
        OperationReceiptReferences.requireModuleRequest(value);
        if (value.has("tenantId")) requireField(value, "tenantId", "[a-zA-Z0-9_-]{1,80}");
        if (value.has("menuId")) requireField(value, "menuId", "[a-zA-Z0-9_.:-]{1,128}");
        if (value.has("recordId")) requireField(value, "recordId", "[a-zA-Z0-9_-]{1,80}");
        var context = value.get("pageContext");
        if (context != null) {
            if (!context.isObject() || context.size() > 16) throw new IllegalArgumentException("页面查询范围无效");
            context.properties().forEach(entry -> {
                if (!entry.getKey().matches("[a-zA-Z0-9_.:-]{1,80}")) throw new IllegalArgumentException("页面查询范围无效");
                receiptScopeValue(entry.getValue());
            });
        }
        var selection = value.get("pageSelection");
        if (selection != null) {
            if (!selection.isObject() || selection.size() != 2 || !selection.has("kind") || !selection.has("key"))
                throw new IllegalArgumentException("页面选择查询引用无效");
            requireField(selection, "kind", "[a-zA-Z0-9_.:-]{1,80}");
            receiptScopeValue(selection.get("key"));
        }
    }

    private static void receiptScopeValue(JsonNode value) {
        if (!value.isTextual() || value.asText().isBlank() || value.asText().length() > 512
                || value.asText().chars().anyMatch(c -> c < 32 || c == 127))
            throw new IllegalArgumentException("页面范围查询标识无效");
    }
}
