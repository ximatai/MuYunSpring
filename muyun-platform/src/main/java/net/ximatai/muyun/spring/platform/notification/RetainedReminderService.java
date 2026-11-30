package net.ximatai.muyun.spring.platform.notification;

import net.ximatai.muyun.spring.ability.OptimisticLockException;
import net.ximatai.muyun.spring.common.exception.AuthenticationRequiredException;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.common.util.Preconditions;
import net.ximatai.muyun.spring.platform.application.PlatformApplication;
import net.ximatai.muyun.spring.platform.module.PlatformStaticModule;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
@PlatformStaticModule(application = PlatformApplication.class, tenantAccessible = true,
        alias = RetainedReminderService.MODULE_ALIAS, title = "业务提醒")
public class RetainedReminderService {
    public static final String MODULE_ALIAS = "platform.retained_reminder";
    public static final String SECTION_KEY = MODULE_ALIAS + ".pending";
    public static final int PAGE_SIZE = 20;

    private final RetainedReminderStore store;
    private final ObjectProvider<NotificationAudienceResolver> audiences;
    private final NotificationSectionChanges sectionChanges;

    RetainedReminderService(RetainedReminderStore store, ObjectProvider<NotificationAudienceResolver> audiences,
                            NotificationSectionChanges sectionChanges) {
        this.store = store;
        this.audiences = audiences;
        this.sectionChanges = sectionChanges;
    }

    /**
     * Publishes in the source transaction. The producer authorizes the supplied selector and owns
     * its source namespace, severity rules and lifecycle. A recovered occurrence is terminal.
     */
    @Transactional
    public String publish(RetainedReminderUpdate update) {
        Objects.requireNonNull(update, "update");
        String tenant = effectiveTenant();
        var reminder = store.lockSource(tenant, update);
        boolean initial = reminder == null;
        if (initial) {
            reminder = new RetainedReminder();
            reminder.setSourceType(update.sourceType());
            reminder.setSourceId(update.sourceId());
        } else {
            if (update.revision() <= reminder.getRevision()) return reminder.getId();
            if (!reminder.getActive()) {
                throw new IllegalArgumentException("A recovered reminder cannot accept new revisions; use a new occurrence ID");
            }
        }

        Instant now = Instant.now();
        reminder.setRevision(update.revision());
        reminder.setTitle(update.title());
        reminder.setContent(update.content());
        reminder.setTargetModuleAlias(update.target() == null ? null : update.target().moduleAlias());
        reminder.setTargetRecordId(update.target() == null ? null : update.target().recordId());
        reminder.setActive(update.change() != RetainedReminderUpdate.Change.RESOLVE);
        if (update.change() == RetainedReminderUpdate.Change.REQUIRE_ACKNOWLEDGEMENT) {
            reminder.setAcknowledgementRevision(update.revision());
        }

        store.save(reminder, now);
        Set<String> users;
        if (initial) {
            users = audiences.getObject().resolve(update.recipients());
            store.createRecipients(reminder.getId(), users, now);
        } else {
            users = store.recipientIds(tenant, reminder.getId());
        }
        boolean escalated = update.change() == RetainedReminderUpdate.Change.REQUIRE_ACKNOWLEDGEMENT
                || update.change() == RetainedReminderUpdate.Change.ESCALATE;
        if (!reminder.getActive()) {
            sectionChanges.itemArrivalChanged(SECTION_KEY, reminder.getId(), users, null);
        } else if (initial || escalated) {
            sectionChanges.itemArrivalChanged(SECTION_KEY, reminder.getId(), users, new NotificationArrival(
                    reminder.getId() + ":" + update.revision(), "platform.notification.arrival.retained-reminder",
                    "有新的业务提醒", "请在业务提醒中查看详情", now,
                    update.target() == null ? null : new BusinessNotificationNavigateAction(
                            "open", "查看详情", update.target().moduleAlias(), update.target().recordId(),
                            "DETAIL", Map.of(), true)));
        } else {
            sectionChanges.changed(SECTION_KEY, users);
        }
        return reminder.getId();
    }

    /** The number of active reminders which are unread or still require acknowledgement. */
    public long count() {
        var identity = recipientIdentity();
        return store.count(identity.tenant(), identity.user());
    }

    /** Lists current states, including recovered reminders, without changing read status. */
    public InboxPage list(int page) {
        if (page < 1) throw new IllegalArgumentException("page must be positive");
        var identity = recipientIdentity();
        List<RetainedReminderView> items = store.list(identity.tenant(), identity.user(), PAGE_SIZE + 1,
                (page - 1L) * PAGE_SIZE);
        boolean hasMore = items.size() > PAGE_SIZE;
        return new InboxPage(hasMore ? items.subList(0, PAGE_SIZE) : items, hasMore);
    }

    @Transactional
    public void markRead(String id, int revision) {
        receive(id, revision, false);
    }

    /** Acknowledges the displayed revision and implicitly records its reading. */
    @Transactional
    public void acknowledge(String id, int revision) {
        receive(id, revision, true);
    }

    private void receive(String id, int revision, boolean acknowledge) {
        var identity = recipientIdentity();
        id = Preconditions.requireText(id, "reminder ID");
        if (store.recipient(identity.tenant(), identity.user(), id) == null) throw unavailable();
        var reminder = store.lockReminder(identity.tenant(), id);
        if (reminder == null) throw unavailable();
        var recipient = store.recipient(identity.tenant(), identity.user(), id);
        if (recipient == null) throw unavailable();

        if (revision != reminder.getRevision()) {
            throw new OptimisticLockException("Reminder changed. Reload it before responding.");
        }
        Instant now = Instant.now();
        boolean needsRead = recipient.getReadAt() == null;
        boolean needsAcknowledgement = false;
        if (acknowledge) {
            if (!reminder.getActive() || reminder.getAcknowledgementRevision() == null) {
                throw new OptimisticLockException("This reminder no longer requires acknowledgement.");
            }
            needsAcknowledgement = !Objects.equals(recipient.getAcknowledgementRevision(),
                    reminder.getAcknowledgementRevision());
        }
        if (!needsRead && !needsAcknowledgement) return;

        if (needsRead) recipient.setReadAt(now);
        if (needsAcknowledgement) {
            recipient.setAcknowledgementRevision(reminder.getAcknowledgementRevision());
            recipient.setAcknowledgedAt(now);
            store.recordAcknowledgement(reminder, recipient, now);
        }
        store.save(recipient, now);
        sectionChanges.changed(SECTION_KEY, Set.of(identity.user()));
    }

    private static RecipientIdentity recipientIdentity() {
        var user = CurrentUserContext.currentUser()
                .orElseThrow(() -> new AuthenticationRequiredException("authenticated user is required"));
        String tenant = effectiveTenant();
        if (user.system() || !tenant.equals(user.tenantId())) throw unavailable();
        return new RecipientIdentity(tenant, user.userId());
    }

    private static String effectiveTenant() {
        return TenantContext.currentTenantId()
                .orElseThrow(() -> new PlatformAccessDeniedException("retained reminders require a tenant"));
    }

    private static PlatformAccessDeniedException unavailable() {
        return new PlatformAccessDeniedException("reminder is unavailable to the current recipient");
    }

    private record RecipientIdentity(String tenant, String user) {}

    public record InboxPage(List<RetainedReminderView> items, boolean hasMore) {
        public InboxPage {
            items = List.copyOf(items);
        }
    }
}
