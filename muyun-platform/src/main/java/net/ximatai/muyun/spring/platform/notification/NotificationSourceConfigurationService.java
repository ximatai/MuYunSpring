package net.ximatai.muyun.spring.platform.notification;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import net.ximatai.muyun.spring.ability.OptimisticLockException;
import net.ximatai.muyun.spring.common.exception.AuthenticationRequiredException;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.exception.PlatformErrors;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.model.EntityLifecycle;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContext;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicyService;
import net.ximatai.muyun.spring.common.platform.PlatformActionLevel;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.platform.application.PlatformApplication;
import net.ximatai.muyun.spring.platform.module.PlatformStaticModule;
import net.ximatai.muyun.spring.platform.module.PlatformModuleActionService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

@Service
@PlatformStaticModule(application = PlatformApplication.class, alias = NotificationSourceConfigurationService.MODULE_ALIAS,
        title = "小铃铛来源配置", route = NotificationSourceConfigurationService.ROUTE, tenantAccessible = true)
public class NotificationSourceConfigurationService {
    public static final String MODULE_ALIAS = "platform.notification_source_configuration";
    public static final String ROUTE = "/platform/notification-sources";
    public static final String MANAGE = "manage";

    private static final Set<String> PLATFORM_KEYS = Set.of("platform.internal_mail", "platform.announcement_board.pending",
            "iam.workflow_workbench.todo", "platform.retained_reminder.pending");
    private static final Set<String> ICONS = Set.of("mail", "announcement", "check", "notification", "safety",
            "help", "user", "settings", "app");
    private static final Settings EMPTY = new Settings(List.of(), Map.of());

    private final NotificationSourceConfigurationDao configurations;
    private final Map<String, NotificationSourceContribution> catalog = new LinkedHashMap<>();
    private final ActionExecutionPolicyService authorization;
    private final PlatformModuleActionService actions;
    private final ObjectMapper json;

    public NotificationSourceConfigurationService(NotificationSourceConfigurationDao configurations,
                                                  List<NotificationSourceContribution> contributions,
                                                  ActionExecutionPolicyService authorization, PlatformModuleActionService actions,
                                                  ObjectMapper json) {
        this.configurations = configurations;
        this.authorization = authorization;
        this.actions = actions;
        this.json = json;
        for (var contribution : contributions) {
            if (!validId(contribution.key()) || PLATFORM_KEYS.contains(contribution.key())
                    || catalog.putIfAbsent(contribution.key(), contribution) != null) {
                throw new IllegalArgumentException("Invalid or duplicate notification source contribution");
            }
            validateTargets(contribution.counts().stream().map(NotificationSourceContribution.CountTarget::id).toList());
            validateTargets(contribution.displays().stream().map(NotificationSourceContribution.DisplayTarget::id).toList());
        }
    }

    @Transactional(readOnly = true)
    public Effective effective() {
        var tenantId = effectiveTenant();
        var settings = tenantId == null ? EMPTY : read(select(tenantId));
        var business = new LinkedHashMap<String, BusinessSettings>();
        catalog.forEach((key, source) -> {
            var selected = selected(settings, source);
            if (tenantId != null && allowed(source, selected)) business.put(key, selected);
        });
        return new Effective(visibleOrder(settings, business.keySet()), business);
    }

    @Transactional(readOnly = true)
    public Management management() {
        return management(select(manager()));
    }

    @Transactional
    public Management save(Save request) {
        String tenantId = manager();
        var row = select(tenantId);
        if (request == null || request.version() == null || !request.version().equals(version(row))) throw conflict();
        var settings = read(row);
        var options = choices();
        var allowedKeys = new HashSet<>(PLATFORM_KEYS);
        options.forEach(source -> allowedKeys.add(source.key()));
        validateOrder(request.order(), allowedKeys);
        var changes = request.business();
        if (changes == null || changes.size() > catalog.size()) throw invalid();
        var nextBusiness = new LinkedHashMap<>(settings.business());
        changes.forEach((key, value) -> {
            var source = catalog.get(key);
            if (source == null || !allowedKeys.contains(key) || value == null || !allowed(source, value)) throw invalid();
            nextBusiness.put(key, normalize(value));
        });

        var reordered = request.order().iterator();
        var order = new ArrayList<String>();
        for (String key : settings.order()) {
            if (!request.order().contains(key)) order.add(key);
            else if (reordered.hasNext()) order.add(reordered.next());
        }
        reordered.forEachRemaining(order::add);
        var next = new Settings(order, nextBusiness);
        var now = Instant.now();
        if (row == null) {
            row = new NotificationSourceConfiguration();
            row.setId(tenantId);
            row.setTenantId(tenantId);
            row.setSettings(write(next));
            EntityLifecycle.prepareInsert(row, now);
            try {
                configurations.insert(row);
            } catch (RuntimeException failure) {
                for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                    if (cause instanceof SQLException sql && "23505".equals(sql.getSQLState())) throw conflict();
                }
                throw failure;
            }
        } else {
            row.setSettings(write(next));
            EntityLifecycle.prepareUpdate(row, now);
            if (configurations.updateByIdAndVersion(row, request.version()) != 1) throw conflict();
        }
        return management(row);
    }

    private Management management(NotificationSourceConfiguration row) {
        var settings = read(row);
        var options = choices();
        var business = new LinkedHashMap<String, BusinessSettings>();
        options.forEach(choice -> {
            var source = catalog.get(choice.key());
            var value = selected(settings, source);
            business.put(choice.key(), allowed(source, value) ? value : new BusinessSettings(false,
                    value.title(), value.icon(), null, null));
        });
        return new Management(version(row), visibleOrder(settings, business.keySet()), business, options);
    }

    private static List<String> visibleOrder(Settings settings, Set<String> businessKeys) {
        return settings.order().stream()
                .filter(key -> PLATFORM_KEYS.contains(key) || businessKeys.contains(key)).toList();
    }

    private List<SourceChoices> choices() {
        return catalog.values().stream().flatMap(source -> {
            var counts = source.counts().stream().filter(target -> authorized(target.permission()))
                    .map(target -> new Choice(target.id(), target.label(), null)).toList();
            var displays = source.displays().stream().filter(target -> authorized(target.permission()))
                    .map(target -> new Choice(target.id(), target.label(), target.mode())).toList();
            return counts.isEmpty() || displays.isEmpty() ? Stream.empty() :
                    Stream.of(new SourceChoices(source.key(), counts, displays));
        }).toList();
    }

    private boolean allowed(NotificationSourceContribution source, BusinessSettings setting) {
        return source.counts().stream().anyMatch(target -> target.id().equals(setting.countTarget()) && authorized(target.permission()))
                && source.displays().stream().anyMatch(target -> target.id().equals(setting.displayTarget()) && authorized(target.permission()));
    }

    private boolean authorized(NotificationSourceContribution.Permission permission) {
        if (permission == null) return false;
        try {
            var policy = actions.requireExecutionPolicy(permission.moduleAlias(), permission.actionCode());
            if (policy.level() != PlatformActionLevel.LIST) return false;
            authorization.requireAuthorized(ActionExecutionContext.ofPolicy(permission.moduleAlias(), policy, Set.of(),
                    CurrentUserContext.currentUser()));
            return true;
        } catch (PlatformAccessDeniedException denied) {
            return false;
        }
    }

    private String manager() {
        String tenantId = effectiveTenant();
        if (tenantId == null) throw new PlatformAccessDeniedException("Notification source management requires a tenant.");
        requirePermission(MODULE_ALIAS, MANAGE);
        return tenantId;
    }

    private void requirePermission(String module, String action) {
        authorization.requireAuthorized(ActionExecutionContext.ofActionCode(module, action, Set.of(),
                CurrentUserContext.currentUser()));
    }

    private static String effectiveTenant() {
        var user = CurrentUserContext.currentUser()
                .orElseThrow(() -> new AuthenticationRequiredException("An authenticated user is required."));
        var tenantId = TenantContext.currentTenantId().orElse(null);
        if ((!user.system() && !Objects.equals(user.tenantId(), tenantId)) || user.passwordChangeRequired()) {
            throw new PlatformAccessDeniedException("The current account cannot use this notification configuration.");
        }
        return tenantId;
    }

    private NotificationSourceConfiguration select(String tenantId) {
        var row = configurations.findById(tenantId);
        return row != null && tenantId.equals(row.getTenantId()) ? row : null;
    }

    private static int version(NotificationSourceConfiguration row) {
        return row == null ? -1 : row.getVersion();
    }

    private static BusinessSettings selected(Settings settings, NotificationSourceContribution source) {
        return settings.business().getOrDefault(source.key(), new BusinessSettings(source.defaultEnabled(),
                null, null, source.counts().getFirst().id(), source.displays().getFirst().id()));
    }

    private static void validateTargets(List<String> ids) {
        if (ids.isEmpty() || ids.stream().anyMatch(id -> !validId(id)) || Set.copyOf(ids).size() != ids.size()) {
            throw new IllegalArgumentException("Notification source requires unique, well-formed target IDs");
        }
    }

    private static boolean validId(String id) {
        return id != null && id.matches("[a-z][a-z0-9_.-]{0,127}");
    }

    private static void validateOrder(List<String> order, Set<String> allowedKeys) {
        if (order == null || order.size() > allowedKeys.size()
                || order.stream().anyMatch(key -> key == null || !allowedKeys.contains(key))
                || Set.copyOf(order).size() != order.size()) throw invalid();
    }

    private static BusinessSettings normalize(BusinessSettings value) {
        String title = value.title() == null ? null : value.title().trim();
        if (title != null && (title.isBlank() || title.length() > 80 || title.codePoints().anyMatch(Character::isISOControl))
                || value.icon() != null && !ICONS.contains(value.icon())) throw invalid();
        return new BusinessSettings(value.enabled(), title, value.icon(), value.countTarget(), value.displayTarget());
    }

    private Settings read(NotificationSourceConfiguration row) {
        if (row == null) return EMPTY;
        try {
            return json.readValue(row.getSettings(), Settings.class);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Stored notification source configuration is invalid", failure);
        }
    }

    private String write(Settings settings) {
        try {
            return json.writeValueAsString(settings);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Notification source configuration could not be serialized", failure);
        }
    }

    private static OptimisticLockException conflict() {
        return new OptimisticLockException("Notification source configuration has changed.");
    }

    private static RuntimeException invalid() {
        return PlatformErrors.badRequest("platform.notification-source.invalid", "Invalid notification source configuration or unavailable target.");
    }

    public record BusinessSettings(@JsonProperty(required = true) boolean enabled, String title, String icon,
                                   String countTarget, String displayTarget) {
        @JsonAnySetter void rejectUnknownField(String name, Object value) { throw invalid(); }
    }
    private record Settings(List<String> order, Map<String, BusinessSettings> business) {}
    public record Save(Integer version, List<String> order, Map<String, BusinessSettings> business) {
        @JsonAnySetter void rejectUnknownField(String name, Object value) { throw invalid(); }
    }
    public record Effective(List<String> order, Map<String, BusinessSettings> business) {}
    public record Management(int version, List<String> order, Map<String, BusinessSettings> business,
                             List<SourceChoices> choices) {}
    public record SourceChoices(String key, List<Choice> counts, List<Choice> displays) {}
    public record Choice(String id, String label, NotificationSourceContribution.DisplayMode mode) {}
}
