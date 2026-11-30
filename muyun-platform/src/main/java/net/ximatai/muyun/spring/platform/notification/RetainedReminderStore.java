package net.ximatai.muyun.spring.platform.notification;

import net.ximatai.muyun.database.core.IDatabaseOperations;
import net.ximatai.muyun.database.core.builder.sql.SchemaBuildRules;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.spring.ability.OptimisticLockException;
import net.ximatai.muyun.spring.common.model.EntityLifecycle;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Component
class RetainedReminderStore {
    private static final String PENDING = """
            (reminder.acknowledgement_revision IS NOT NULL
              AND recipient.acknowledgement_revision IS DISTINCT FROM reminder.acknowledgement_revision)
            """;

    private final IDatabaseOperations<?> database;
    private final RetainedReminderDao reminders;
    private final RetainedReminderRecipientDao recipients;
    private final RetainedReminderAcknowledgementDao acknowledgements;

    RetainedReminderStore(IDatabaseOperations<?> database, RetainedReminderDao reminders,
                          RetainedReminderRecipientDao recipients, RetainedReminderAcknowledgementDao acknowledgements) {
        this.database = database;
        this.reminders = reminders;
        this.recipients = recipients;
        this.acknowledgements = acknowledgements;
    }

    RetainedReminder lockSource(String tenantId, RetainedReminderUpdate update) {
        // Serialize creation as well as edits. Length framing keeps distinct sources distinct.
        String key = RetainedReminderService.MODULE_ALIAS + ":" + tenantId.length() + ":" + tenantId
                + update.sourceType().length() + ":" + update.sourceType() + update.sourceId();
        database.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", key);
        var found = reminders.query(Criteria.of().eq("tenantId", tenantId).eq("sourceType", update.sourceType())
                .eq("sourceId", update.sourceId()), PageRequest.of(1, 1));
        return found.isEmpty() ? null : lockReminder(tenantId, found.getFirst().getId());
    }

    RetainedReminder lockReminder(String tenantId, String id) {
        var rows = database.query("SELECT id FROM " + table("platform_retained_reminder")
                + " WHERE tenant_id = ? AND id = ? FOR UPDATE", tenantId, id);
        return rows.isEmpty() ? null : reminders.findById(id);
    }

    void save(RetainedReminder reminder, Instant now) {
        if (reminder.getId() == null) {
            EntityLifecycle.prepareInsert(reminder, now);
            reminders.insert(reminder);
        } else {
            int version = reminder.getVersion();
            EntityLifecycle.prepareUpdate(reminder, now);
            if (reminders.updateByIdAndVersion(reminder, version) != 1) {
                throw new OptimisticLockException("Reminder changed");
            }
        }
    }

    void createRecipients(String id, Set<String> users, Instant now) {
        for (var user : users) {
            var row = new RetainedReminderRecipient();
            row.setReminderId(id);
            row.setUserId(user);
            EntityLifecycle.prepareInsert(row, now);
            recipients.insert(row);
        }
    }

    Set<String> recipientIds(String tenantId, String id) {
        return database.query("SELECT user_id FROM " + table("platform_retained_reminder_recipient")
                        + " WHERE tenant_id = ? AND reminder_id = ?", tenantId, id).stream()
                .map(row -> (String) row.get("user_id")).collect(Collectors.toUnmodifiableSet());
    }

    RetainedReminderRecipient recipient(String tenantId, String userId, String id) {
        var rows = recipients.query(Criteria.of().eq("tenantId", tenantId).eq("userId", userId)
                .eq("reminderId", id), PageRequest.of(1, 1));
        return rows.isEmpty() ? null : rows.getFirst();
    }

    void save(RetainedReminderRecipient recipient, Instant now) {
        int version = recipient.getVersion();
        EntityLifecycle.prepareUpdate(recipient, now);
        if (recipients.updateByIdAndVersion(recipient, version) != 1) {
            throw new OptimisticLockException("Reminder recipient changed");
        }
    }

    void recordAcknowledgement(RetainedReminder reminder, RetainedReminderRecipient recipient, Instant now) {
        var fact = new RetainedReminderAcknowledgement();
        fact.setRecipientId(recipient.getId());
        fact.setRequirementRevision(reminder.getAcknowledgementRevision());
        fact.setReadRevision(reminder.getRevision());
        fact.setTitle(reminder.getTitle());
        fact.setContent(reminder.getContent());
        EntityLifecycle.prepareInsert(fact, now);
        acknowledgements.insert(fact);
    }

    long count(String tenantId, String userId) {
        return ((Number) database.row("SELECT count(*) AS count " + inbox()
                + " AND reminder.active AND (recipient.read_at IS NULL OR " + PENDING + ")",
                tenantId, userId).get("count")).longValue();
    }

    List<RetainedReminderView> list(String tenantId, String userId, int limit, long offset) {
        String select = """
                SELECT reminder.id, reminder.revision, reminder.title, reminder.content, reminder.active,
                       reminder.target_module_alias, reminder.target_record_id, reminder.updated_at, recipient.read_at,
                       reminder.active AND %s AS pending,
                       CASE WHEN recipient.acknowledgement_revision = reminder.acknowledgement_revision
                            THEN recipient.acknowledged_at
                       END AS acknowledged_at
                """.formatted(PENDING);
        return database.query(select + inbox()
                        + " ORDER BY reminder.active DESC, reminder.updated_at DESC, reminder.id DESC LIMIT ? OFFSET ?",
                        tenantId, userId, limit, offset)
                .stream().map(RetainedReminderStore::view).toList();
    }

    private String inbox() {
        return """
                FROM %s recipient JOIN %s reminder
                  ON reminder.tenant_id = recipient.tenant_id AND reminder.id = recipient.reminder_id
                WHERE recipient.tenant_id = ? AND recipient.user_id = ?
                """.formatted(table("platform_retained_reminder_recipient"), table("platform_retained_reminder"));
    }

    private String table(String name) {
        return SchemaBuildRules.qualifiedName(database.getDefaultSchemaName(), name, database.getDBInfo().getDatabaseType());
    }

    private static RetainedReminderView view(Map<String, Object> row) {
        boolean pending = Boolean.TRUE.equals(row.get("pending"));
        var target = row.get("target_module_alias") instanceof String alias
                ? new RetainedReminderTarget(alias, (String) row.get("target_record_id"))
                : null;
        return new RetainedReminderView((String) row.get("id"), ((Number) row.get("revision")).intValue(),
                (String) row.get("title"), (String) row.get("content"), Boolean.TRUE.equals(row.get("active")),
                instant(row, "updated_at"), instant(row, "read_at"), pending,
                instant(row, "acknowledged_at"), target);
    }

    private static Instant instant(Map<String, Object> row, String field) {
        return switch (row.get(field)) {
            case null -> null;
            case Timestamp timestamp -> timestamp.toInstant();
            case OffsetDateTime timestamp -> timestamp.toInstant();
            case Instant timestamp -> timestamp;
            default -> throw new IllegalStateException("Unexpected reminder timestamp: " + field);
        };
    }
}
