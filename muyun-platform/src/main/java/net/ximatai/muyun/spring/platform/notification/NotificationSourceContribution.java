package net.ximatai.muyun.spring.platform.notification;

import java.util.List;

/**
 * A deployment may expose settings for a workbench notification source it owns.
 * IDs refer to handlers registered by the same frontend host. The configuration service never
 * invokes handlers or interprets IDs as paths. An existing list-level action authorizes each choice.
 */
public record NotificationSourceContribution(
        String key, boolean defaultEnabled, List<CountTarget> counts, List<DisplayTarget> displays) {
    public NotificationSourceContribution {
        counts = List.copyOf(counts);
        displays = List.copyOf(displays);
    }

    public record Permission(String moduleAlias, String actionCode) {}
    public record CountTarget(String id, String label, Permission permission) {}
    public record DisplayTarget(String id, String label, DisplayMode mode, Permission permission) {}
    public enum DisplayMode { LIST, COMPONENT }
}
