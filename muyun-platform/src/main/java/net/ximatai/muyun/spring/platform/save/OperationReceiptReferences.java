package net.ximatai.muyun.spring.platform.save;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Durable pointers carry only lookup coordinates. A lookup must still authorize the current caller. */
@Component
public final class OperationReceiptReferences {
    public interface Policy {
        String kind();
        Set<String> fields();
        void validate(JsonNode reference);
    }

    private final Map<String, Policy> policies;

    public OperationReceiptReferences(List<Policy> policies) {
        this.policies = policies.stream().collect(Collectors.toUnmodifiableMap(Policy::kind, Function.identity()));
    }

    public void validate(JsonNode reference) {
        if (reference == null || !reference.isObject() || !reference.path("kind").isTextual())
            throw new IllegalArgumentException("操作查询引用无效");
        var policy = policies.get(reference.path("kind").textValue());
        if (policy == null) throw new IllegalArgumentException("不支持的操作查询引用");
        var fields = policy.fields();
        reference.fieldNames().forEachRemaining(key -> {
            if (!"kind".equals(key) && !fields.contains(key))
                throw new IllegalArgumentException("操作查询引用不能包含写入参数");
        });
        policy.validate(reference);
    }

    public static void requireField(JsonNode value, String key, String pattern) {
        if (!value.path(key).isTextual() || !value.path(key).textValue().matches(pattern))
            throw new IllegalArgumentException("操作查询引用字段无效：" + key);
    }

    public static void requireModuleRequest(JsonNode value) {
        requireField(value, "moduleAlias", "[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+");
        if (value.path("moduleAlias").textValue().length() > 128) throw new IllegalArgumentException("操作模块标识过长");
        requireField(value, "requestId", "[a-zA-Z0-9-]{16,80}");
    }
}
