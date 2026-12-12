package net.ximatai.muyun.spring.platform.assistant;

import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/** A trusted bean selects fixed guidance using discovery facts. It never grants execution authority. */
public record AssistantGuidance(Predicate<Scope> applies, String instructions) {
    public AssistantGuidance {
        Objects.requireNonNull(applies);
        instructions = instructions.strip();
        if (instructions.isBlank()) throw new IllegalArgumentException("Assistant guidance must not be blank");
    }

    public interface Scope {
        String surface();
        Set<String> capabilities();
        boolean hasGoal(String key);
        boolean matches(String key, String property, Object value);

        /** Standard record creation only. A navigator may be editing a different module. */
        default boolean creatingRecord(String moduleAlias) {
            return false;
        }

        default boolean includes(String prefix) {
            return capabilities().stream().anyMatch(code -> code.startsWith(prefix));
        }
    }
}
