package net.ximatai.muyun.spring.platform.notification;

import com.fasterxml.jackson.annotation.JsonInclude;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicy;
import net.ximatai.muyun.spring.common.util.PlatformNameRules;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * Declares a workbench notification source and the existing list-level actions authorizing its targets.
 * Supply an appearance and queries for a standard board rendered by the workbench. Without an appearance,
 * target IDs refer to handlers installed by the frontend host.
 */
public record NotificationSourceContribution(String key, boolean defaultEnabled, List<CountTarget> counts,
                                             List<DisplayTarget> displays, Appearance appearance) {
    public NotificationSourceContribution(String key, boolean defaultEnabled, List<CountTarget> counts,
                                          List<DisplayTarget> displays) {
        this(key, defaultEnabled, counts, displays, null);
    }

    public NotificationSourceContribution {
        counts = List.copyOf(counts);
        displays = List.copyOf(displays);
        boolean standard = appearance != null;
        if (counts.stream().anyMatch(target -> (target.query() != null) != standard)
                || displays.stream().anyMatch(target -> (target.list() != null) != standard)) {
            throw new IllegalArgumentException("Standard notification sources require queries for every target");
        }
    }

    public record Appearance(String title, String icon) {
        public Appearance {
            if (title == null || title.isBlank()) throw new IllegalArgumentException("Notification source requires a title");
            Objects.requireNonNull(icon, "Notification source requires an icon");
        }
    }

    public record Permission(String moduleAlias, String actionCode) {}

    /**
     * Standard queries run in the authenticated user's tenant with the selected action's effective policy.
     * Reuse the domain's authorized read service, applying its business visibility and any record data scope.
     */
    public record CountTarget(String id, String label, Permission permission,
                              Function<ActionExecutionPolicy, Count> query) {
        public CountTarget(String id, String label, Permission permission) {
            this(id, label, permission, null);
        }
    }

    public record DisplayTarget(String id, String label, DisplayMode mode, Permission permission, StandardList list) {
        public DisplayTarget(String id, String label, DisplayMode mode, Permission permission) {
            this(id, label, mode, permission, null);
        }

        public DisplayTarget(String id, String label, Permission permission, StandardList list) {
            this(id, label, DisplayMode.LIST, permission, list);
        }

        public DisplayTarget {
            if (list != null && mode != DisplayMode.LIST) {
                throw new IllegalArgumentException("Standard notification queries require LIST display mode");
            }
        }
    }

    /**
     * Return only the latest authorized summaries, up to the workbench limit of 20.
     * A module alias optionally links to a matching, visible workbench menu.
     */
    public record StandardList(Function<ActionExecutionPolicy, List<Item>> query, String fullEntryModuleAlias) {
        public StandardList {
            Objects.requireNonNull(query, "Standard notification list requires a query");
            if (fullEntryModuleAlias != null) PlatformNameRules.requireModuleAlias(fullEntryModuleAlias);
        }
    }

    public record Count(long count, Long refreshAfterMs) {
        public Count(long count) {
            this(count, null);
        }
    }

    public record Item(String key, String title, String description, Instant occurredAt,
                       @JsonInclude(JsonInclude.Include.NON_NULL) RecordTarget target) {
        public Item(String key, String title, String description, Instant occurredAt) {
            this(key, title, description, occurredAt, null);
        }
    }

    /** Opens the module's record detail or a tab view registered by the host for the same module. */
    public record RecordTarget(String moduleAlias, String recordId,
                               @JsonInclude(JsonInclude.Include.NON_NULL) String workspaceView) {
        public RecordTarget(String moduleAlias, String recordId) {
            this(moduleAlias, recordId, null);
        }

        public RecordTarget {
            PlatformNameRules.requireModuleAlias(moduleAlias);
            if (recordId == null || recordId.isBlank() || !recordId.equals(recordId.strip())
                    || recordId.codePoints().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("Notification record target requires a valid record ID");
            }
            if (workspaceView != null && !workspaceView.matches("[A-Za-z][A-Za-z0-9_.-]{0,127}")) {
                throw new IllegalArgumentException("Invalid notification workspace view type");
            }
        }
    }
    public enum DisplayMode { LIST, COMPONENT }
}
