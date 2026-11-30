package net.ximatai.muyun.spring.platform.notification.mail;

import net.ximatai.muyun.database.core.IDatabaseOperations;
import net.ximatai.muyun.database.core.builder.sql.SchemaBuildRules;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.PageResult;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.ability.BaseDao;
import net.ximatai.muyun.spring.ability.OptimisticLockException;
import net.ximatai.muyun.spring.common.model.EntityLifecycle;
import net.ximatai.muyun.spring.common.model.contract.EntityContract;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import static net.ximatai.muyun.spring.platform.notification.mail.InternalMailViews.*;

@Repository
class InternalMailStore {
    private static final String MY_MAIL = """
            FROM %s member
            JOIN %s mail ON mail.id = member.mail_id AND mail.tenant_id = member.tenant_id
            WHERE member.tenant_id = ? AND member.user_id = ?
            """;
    private static final String INBOX = "member.recipient AND member.inbox_removed_at IS NULL";
    private static final String SENT = "mail.created_by = member.user_id AND mail.sent_removed_at IS NULL";
    private static final String VISIBLE = "((" + INBOX + ") OR (" + SENT + "))";
    private static final String UNREAD = """
            mail.recalled_at IS NULL AND (
                %sEXISTS (
                    SELECT 1 FROM %s reply
                    WHERE reply.tenant_id = mail.tenant_id AND reply.mail_id = mail.id
                      AND reply.reply_number > member.seen_reply_number AND reply.created_by <> member.user_id
                )
            )
            """;
    private static final String ORIGINAL_UNREAD = "(" + INBOX + " AND member.read_at IS NULL) OR ";

    private final IDatabaseOperations<?> database;
    private final InternalMailDao mails;
    private final InternalMailMemberDao members;
    private final InternalMailReplyDao replies;
    private final InternalMailAccounts accounts;
    private final String myMail;
    private final String replyTable;

    InternalMailStore(IDatabaseOperations<?> database, InternalMailDao mails, InternalMailMemberDao members,
                      InternalMailReplyDao replies, InternalMailAccounts accounts) {
        this.database = database;
        this.mails = mails;
        this.members = members;
        this.replies = replies;
        this.accounts = accounts;
        this.myMail = MY_MAIL.formatted(table("platform_internal_mail_member"), table("platform_internal_mail"));
        this.replyTable = table("platform_internal_mail_reply");
    }

    InternalMail lock(String tenantId, String mailId, String userId) {
        var rows = database.query("SELECT mail.id " + myMail + " AND mail.id = ? FOR UPDATE OF mail",
                tenantId, userId, mailId);
        return rows.isEmpty() ? null : mails.findById(mailId);
    }

    List<InternalMailMember> members(InternalMail mail) {
        return members.list(thread(mail), Sort.asc("userId"));
    }

    List<InternalMailReply> replies(InternalMail mail) {
        return replies.list(thread(mail), Sort.asc("replyNumber"));
    }

    InternalMailReply reply(InternalMail mail, String replyId) {
        return replies.list(thread(mail).eq("id", replyId), Sort.asc("id")).stream().findFirst().orElse(null);
    }

    void insert(InternalMail mail, Instant now) {
        insert(mails, mail, now);
    }

    void insert(InternalMailMember member, Instant now) {
        insert(members, member, now);
    }

    void insert(InternalMailReply reply, Instant now) {
        insert(replies, reply, now);
    }

    void update(InternalMail mail, Instant now) {
        update(mails, mail, now);
    }

    void update(InternalMailMember member, Instant now) {
        update(members, member, now);
    }

    private static <T extends EntityContract> void insert(BaseDao<T, String> dao, T entity, Instant now) {
        EntityLifecycle.prepareInsert(entity, now);
        dao.insert(entity);
    }

    private static <T extends EntityContract> void update(BaseDao<T, String> dao, T entity, Instant now) {
        int version = entity.getVersion();
        EntityLifecycle.prepareUpdate(entity, now);
        if (dao.updateByIdAndVersion(entity, version) != 1) {
            throw new OptimisticLockException("Internal mail changed");
        }
    }

    long unreadCount(String tenantId, String userId) {
        return count(myMail + " AND " + VISIBLE + " AND " + UNREAD.formatted(ORIGINAL_UNREAD, replyTable),
                tenantId, userId);
    }

    List<Summary> preview(String tenantId, String userId) {
        String filter = myMail + " AND " + VISIBLE + " AND " + UNREAD.formatted(ORIGINAL_UNREAD, replyTable);
        String box = "CASE WHEN " + INBOX + " THEN 'INBOX' ELSE 'SENT' END";
        return summaries(tenantId, userId, filter, box, "TRUE", 10, 0);
    }

    PageResult<Summary> list(String tenantId, String userId, Box box, PageRequest page) {
        String filter = myMail + " AND " + (box == Box.INBOX ? INBOX : SENT);
        long total = count(filter, tenantId, userId);
        if (total == 0) return PageResult.of(List.of(), 0, page);
        String unread = UNREAD.formatted(box == Box.INBOX ? ORIGINAL_UNREAD : "", replyTable);
        return PageResult.of(summaries(tenantId, userId, filter, "'" + box.name() + "'", unread,
                page.getLimit(), page.getOffset()), total, page);
    }

    private List<Summary> summaries(String tenantId, String userId, String filter, String box, String unread,
                                    int limit, int offset) {
        String projection = """
                SELECT mail.id, mail.subject, mail.created_by AS sender, mail.activity_at,
                    mail.recalled_at IS NOT NULL AS recalled, (%s) AS unread, (%s) AS box
                """.formatted(unread, box);
        var rows = database.query(projection + filter + " ORDER BY mail.activity_at DESC, mail.id DESC LIMIT ? OFFSET ?",
                tenantId, userId, limit, offset);
        var labels = accounts.labels(tenantId, rows.stream().map(row -> (String) row.get("sender")).distinct().toList());
        return rows.stream().map(row -> {
            String sender = (String) row.get("sender");
            return new Summary((String) row.get("id"), (String) row.get("subject"),
                    labels.getOrDefault(sender, new Account(sender, sender)),
                    ((Timestamp) row.get("activity_at")).toInstant(),
                    Boolean.TRUE.equals(row.get("unread")), Boolean.TRUE.equals(row.get("recalled")),
                    Box.valueOf((String) row.get("box")));
        }).toList();
    }

    private long count(String sql, String tenantId, String userId) {
        return ((Number) database.row("SELECT count(*) AS total " + sql, tenantId, userId).get("total")).longValue();
    }

    private String table(String name) {
        return SchemaBuildRules.qualifiedName(database.getDefaultSchemaName(), name,
                database.getDBInfo().getDatabaseType());
    }

    private static Criteria thread(InternalMail mail) {
        return Criteria.of().eq("tenantId", mail.getTenantId()).eq("mailId", mail.getId());
    }
}
