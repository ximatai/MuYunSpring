package net.ximatai.muyun.spring.platform.assistant;

import net.ximatai.muyun.spring.platform.ai.AiToolDefinition;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Eager and indexed tools share one projection. Client text never enters the system message. */
final class AssistantPlatformKnowledge {
    private static final List<AssistantGuidance> STANDARD = Stream.of(
            StandardPageGuidance.RULES, ConstructionGuidance.RULES, ConfigurationGuidance.RULES)
            .flatMap(List::stream).toList();

    private AssistantPlatformKnowledge() {}

    static String appendTo(String basePrompt, Map<String, Object> context, List<AiToolDefinition> capabilities) {
        return appendTo(basePrompt, context, capabilities, List.of());
    }

    static String appendTo(String basePrompt, Map<String, Object> context, List<AiToolDefinition> capabilities,
                           List<AssistantGuidance> contributions) {
        var facts = context.get("facts") instanceof Map<?, ?> map ? map : Map.of();
        var codes = new HashSet<String>();
        capabilities.stream().map(AiToolDefinition::code).forEach(codes::add);
        codes.addAll(AssistantCapabilityIndex.names(facts));
        var scope = new Discovery(context.get("surface") instanceof String name ? name : "", Set.copyOf(codes), facts);
        var guidance = Stream.concat(STANDARD.stream(), contributions.stream())
                .filter(rule -> rule.applies().test(scope))
                .map(AssistantGuidance::instructions).distinct().collect(Collectors.joining("\n\n"));
        return guidance.isEmpty() ? basePrompt : basePrompt + "\n\nPlatform operating knowledge:\n" + guidance;
    }

    private record Discovery(String surface, Set<String> capabilities, Map<?, ?> facts)
            implements AssistantGuidance.Scope {
        private Map<?, ?> workspace() {
            return facts.get("workspace") instanceof Map<?, ?> workspace ? workspace : Map.of();
        }

        @Override
        public boolean creatingRecord(String moduleAlias) {
            return surface.equals("module-page") && "create".equals(facts.get("editorMode"))
                    && facts.get("editorOwner") == null && moduleAlias.equals(facts.get("moduleAlias"));
        }

        public boolean hasGoal(String key) {
            return workspace().get(key) instanceof Map<?, ?> task && task.get("goal") instanceof String goal && !goal.isBlank();
        }

        public boolean matches(String key, String property, Object value) {
            return workspace().get(key) instanceof Map<?, ?> task && value.equals(task.get(property));
        }
    }
}
