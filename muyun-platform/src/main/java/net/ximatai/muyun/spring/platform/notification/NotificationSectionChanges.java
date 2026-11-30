package net.ximatai.muyun.spring.platform.notification;

import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.common.util.Preconditions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class NotificationSectionChanges {
    private static final Logger LOG = LoggerFactory.getLogger(NotificationSectionChanges.class);
    private final ApplicationEventPublisher events;

    private final ObjectProvider<BusinessNotificationDelivery> deliveries;

    public NotificationSectionChanges(ApplicationEventPublisher events,
                                      ObjectProvider<BusinessNotificationDelivery> deliveries) {
        this.events = Objects.requireNonNull(events, "events");
        this.deliveries = Objects.requireNonNull(deliveries, "deliveries");
    }

    /** Records a section change in the source business transaction, using its effective tenant. */
    public void changed(String sectionKey, Collection<String> userIds) {
        Set<String> recipients = recipientIds(userIds);
        if (!recipients.isEmpty()) pending().entries.add(new Changed(currentSection(sectionKey), recipients));
    }

    /** Records both the invalidation and the new arrival in the same business transaction. */
    public void arrived(String sectionKey, Collection<String> affectedUsers, Collection<String> arrivingUsers,
                        NotificationArrival arrival) {
        Set<String> affected = recipientIds(affectedUsers);
        Set<String> recipients = recipientIds(arrivingUsers);
        if (affected.isEmpty() && recipients.isEmpty()) return;
        var section = currentSection(sectionKey);
        var entries = pending().entries;
        if (!affected.isEmpty()) entries.add(new Changed(section, affected));
        if (!recipients.isEmpty()) entries.add(new Arrived(section, Objects.requireNonNull(arrival), recipients));
    }

    /** Replaces this item's buffered arrival, or withdraws it when the item is resolved. */
    void itemArrivalChanged(String sectionKey, String itemId, Set<String> users, NotificationArrival arrival) {
        Set<String> recipients = recipientIds(users);
        if (recipients.isEmpty()) return;
        var section = currentSection(sectionKey);
        var item = new SectionItem(section, Preconditions.requireText(itemId, "itemId"));
        pending().entries.add(new ItemArrivalChanged(item, arrival, recipients));
    }

    private static Set<String> recipientIds(Collection<String> userIds) {
        return userIds.stream().map(id -> Preconditions.requireText(id, "userId"))
                .collect(Collectors.toUnmodifiableSet());
    }

    private static Section currentSection(String sectionKey) {
        String tenantId = TenantContext.currentTenantId()
                .orElseThrow(() -> new PlatformAccessDeniedException("notification section change requires a tenant"));
        return new Section(tenantId, Preconditions.requireText(sectionKey, "sectionKey"));
    }

    /**
     * Records a successful change in a specific item's membership of an authoritative section.
     * The tenant is the item's persisted owner. Only changes surviving to commit affect delivery.
     */
    public void membershipChanged(String tenantId, String sectionKey, String itemId,
                                  Set<String> before, Set<String> after) {
        membershipChanged(tenantId, sectionKey, itemId, before, after, null);
    }

    /** Also alerts newly eligible recipients if their membership still exists at commit. */
    public void membershipChanged(String tenantId, String sectionKey, String itemId,
                                  Set<String> before, Set<String> after, NotificationArrival arrival) {
        if (before.equals(after)) return;
        var section = new Section(Preconditions.requireText(tenantId, "tenantId"),
                Preconditions.requireText(sectionKey, "sectionKey"));
        var item = new SectionItem(section, Preconditions.requireText(itemId, "itemId"));
        pending().entries.add(new MembershipChanged(item, Set.copyOf(before), Set.copyOf(after), arrival));
    }

    private Pending pending() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("notification section change requires an active transaction");
        }
        for (var synchronization : TransactionSynchronizationManager.getSynchronizations()) {
            if (synchronization instanceof Pending pending && pending.owner() == this) return pending;
        }
        var pending = new Pending();
        TransactionSynchronizationManager.registerSynchronization(pending);
        return pending;
    }

    private final class Pending implements TransactionSynchronization {
        private final List<Change> entries = new ArrayList<>();
        private final Map<Object, Integer> savepointOffsets = new HashMap<>();

        private NotificationSectionChanges owner() {
            return NotificationSectionChanges.this;
        }

        @Override
        public void savepoint(Object savepoint) {
            savepointOffsets.put(savepoint, entries.size());
        }

        @Override
        public void savepointRollback(Object savepoint) {
            // A savepoint opened before this synchronization predates all buffered entries.
            int offset = savepointOffsets.getOrDefault(savepoint, 0);
            entries.subList(offset, entries.size()).clear();
            savepointOffsets.values().removeIf(start -> start > offset);
        }

        @Override
        public void afterCompletion(int status) {
            // Spring still invokes completion when an earlier afterCommit callback throws.
            if (status != STATUS_COMMITTED) return;
            Map<Section, Set<String>> affected = new LinkedHashMap<>();
            Map<SectionItem, MembershipChanged> memberships = new LinkedHashMap<>();
            Map<SectionItem, Arrived> arrivals = new LinkedHashMap<>();
            Map<SectionItem, Arrived> itemArrivals = new LinkedHashMap<>();
            for (Change entry : entries) {
                switch (entry) {
                    case Changed changed -> affected.computeIfAbsent(changed.section(), key -> new HashSet<>())
                            .addAll(changed.userIds());
                    case Arrived arrived -> addArrival(arrivals, arrived);
                    case ItemArrivalChanged changed -> {
                        affected.computeIfAbsent(changed.item().section(), key -> new HashSet<>())
                                .addAll(changed.userIds());
                        if (changed.arrival() == null) {
                            itemArrivals.remove(changed.item());
                        } else {
                            itemArrivals.put(changed.item(), new Arrived(
                                    changed.item().section(), changed.arrival(), changed.userIds()));
                        }
                    }
                    case MembershipChanged changed -> memberships.merge(changed.item(), changed,
                            (first, last) -> new MembershipChanged(first.item(), first.before(), last.after(), last.arrival()));
                }
            }
            for (var changed : memberships.values()) {
                Set<String> users = affected.computeIfAbsent(changed.item().section(), key -> new HashSet<>());
                changed.before().stream().filter(id -> !changed.after().contains(id)).forEach(users::add);
                Set<String> added = new HashSet<>(changed.after());
                added.removeAll(changed.before());
                users.addAll(added);
                if (changed.arrival() != null && !added.isEmpty()) {
                    addArrival(arrivals, new Arrived(changed.item().section(), changed.arrival(), added));
                }
            }
            affected.forEach(NotificationSectionChanges.this::publish);
            itemArrivals.values().forEach(arrival -> addArrival(arrivals, arrival));
            Map<String, List<BusinessNotification>> byTenant = new LinkedHashMap<>();
            for (var entry : arrivals.values()) {
                byTenant.computeIfAbsent(entry.section().tenantId(), ignored -> new ArrayList<>())
                        .add(entry.arrival().notification(entry.section().key(), entry.userIds()));
            }
            byTenant.forEach(NotificationSectionChanges.this::deliver);
        }
    }

    private static void addArrival(Map<SectionItem, Arrived> arrivals, Arrived arrival) {
        arrivals.merge(new SectionItem(arrival.section(), arrival.arrival().id()), arrival, (first, next) -> {
            var users = new HashSet<>(first.userIds());
            users.addAll(next.userIds());
            return new Arrived(first.section(), first.arrival(), users);
        });
    }

    private void deliver(String tenantId, List<BusinessNotification> notifications) {
        try {
            var delivery = deliveries.getIfAvailable();
            if (delivery == null) return;
            if (notifications.size() == 1) delivery.deliverInTenant(tenantId, notifications.getFirst());
            else delivery.deliverBatchInTenant(tenantId, List.copyOf(notifications));
        } catch (RuntimeException failure) {
            LOG.warn("Failed to deliver notification arrivals for tenant {}", tenantId, failure);
        }
    }

    private void publish(Section section, Set<String> users) {
        if (users.isEmpty()) return;
        try {
            events.publishEvent(new NotificationSectionChanged(section.tenantId(), section.key(), users));
        } catch (RuntimeException failure) {
            LOG.warn("Failed to publish notification section change for {}", section.key(), failure);
        }
    }

    private record Section(String tenantId, String key) {}
    private record SectionItem(Section section, String itemId) {}
    private sealed interface Change permits Changed, MembershipChanged, Arrived, ItemArrivalChanged {}
    private record Changed(Section section, Set<String> userIds) implements Change {}
    private record MembershipChanged(SectionItem item, Set<String> before, Set<String> after,
                                     NotificationArrival arrival) implements Change {}
    private record ItemArrivalChanged(SectionItem item, NotificationArrival arrival, Set<String> userIds)
            implements Change {}
    private record Arrived(Section section, NotificationArrival arrival, Set<String> userIds) implements Change {}
}
