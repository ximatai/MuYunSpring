package net.ximatai.muyun.spring.platform.assistant;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Only discovery names are shared by trusted guidance and declaration recovery. */
final class AssistantCapabilityIndex {
    private AssistantCapabilityIndex() {}

    static List<String> names(Map<?, ?> facts) {
        if (!(facts.get("capabilityIndex") instanceof List<?> index)) return List.of();
        return names(index.stream().filter(Map.class::isInstance).map(item -> ((Map<?, ?>) item).get("code")));
    }

    static List<String> hints(AssistantTurnCommand command) {
        if (command.summaryOnly()) return List.of();
        for (var tool : command.capabilities()) {
            if (!"assistant.load-capabilities".equals(tool.code())) continue;
            if (command.context().get("facts") instanceof Map<?, ?> facts && facts.containsKey("capabilityIndex")) {
                return names(facts);
            }
            // Older clients only supplied the enum. Never widen an explicit, possibly empty index.
            if (tool.inputSchema().get("properties") instanceof Map<?, ?> properties
                    && properties.get("codes") instanceof Map<?, ?> codes
                    && codes.get("items") instanceof Map<?, ?> items
                    && items.get("enum") instanceof List<?> values) return names(values.stream());
        }
        return List.of();
    }

    private static List<String> names(Stream<?> values) {
        return values.filter(String.class::isInstance).map(String.class::cast)
                .filter(code -> !code.isBlank() && code.length() <= 256).distinct().limit(256).toList();
    }
}
