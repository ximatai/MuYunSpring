package net.ximatai.muyun.spring.platform.notification.mail;

import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.PageResult;
import net.ximatai.muyun.spring.common.exception.AuthenticationRequiredException;
import net.ximatai.muyun.spring.ability.action.BusinessException;
import net.ximatai.muyun.spring.ability.action.BusinessExceptions;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.i18n.LanguageCatalog;
import net.ximatai.muyun.spring.common.i18n.TextReference;
import net.ximatai.muyun.spring.common.i18n.TextResolver;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.tenant.ActiveTenantVerifier;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.platform.notification.BusinessNotificationNavigateAction;
import net.ximatai.muyun.spring.platform.notification.BusinessNotificationRecipients;
import net.ximatai.muyun.spring.platform.notification.NotificationArrival;
import net.ximatai.muyun.spring.common.id.Ids;
import net.ximatai.muyun.spring.common.richtext.RichTextDocument;
import net.ximatai.muyun.spring.platform.attachment.RichTextImageService;
import net.ximatai.muyun.spring.platform.attachment.RichTextImageService.Target;
import net.ximatai.muyun.spring.platform.notification.NotificationAudienceResolver;
import net.ximatai.muyun.spring.platform.notification.NotificationSectionChanges;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static net.ximatai.muyun.spring.platform.notification.mail.InternalMailViews.*;

@Service
@Transactional(readOnly = true)
public class InternalMailService {
    private static final TextReference IMAGE_PLACEHOLDER = TextReference.code(
            "platform.rich-text.image-placeholder", RichTextDocument.DEFAULT_IMAGE_PLACEHOLDER);
    private final InternalMailStore store;
    private final InternalMailAccounts accounts;
    private final ActiveTenantVerifier tenants;
    private final NotificationAudienceResolver audiences;
    private final NotificationSectionChanges changes;
    private final InternalMailDeliveryReceipts deliveries;
    private final RichTextImageService images;
    private final TransactionTemplate imageAuthorization;
    private final TextResolver texts;
    private final ObjectProvider<LanguageCatalog> languages;
    private final Clock clock;

    InternalMailService(InternalMailStore store, InternalMailAccounts accounts, ActiveTenantVerifier tenants,
                        NotificationAudienceResolver audiences, NotificationSectionChanges changes,
                        InternalMailDeliveryReceipts deliveries, RichTextImageService images, TextResolver texts,
                        ObjectProvider<LanguageCatalog> languages, PlatformTransactionManager transactions,
                        Clock clock) {
        this.store = store;
        this.accounts = accounts;
        this.tenants = tenants;
        this.audiences = audiences;
        this.changes = changes;
        this.deliveries = deliveries;
        this.images = images;
        this.texts = texts;
        this.languages = languages;
        this.clock = Objects.requireNonNull(clock);
        this.imageAuthorization = new TransactionTemplate(transactions);
    }

    public record SendRequest(String subject, String body, BusinessNotificationRecipients recipients,
                              ReceiptMode receiptMode, boolean repliesAllowed, String requestId, String bodyFormat) {
        public SendRequest(String subject, String body, BusinessNotificationRecipients recipients,
                           ReceiptMode receiptMode, boolean repliesAllowed, String requestId) {
            this(subject, body, recipients, receiptMode, repliesAllowed, requestId, null);
        }

        public SendRequest(String subject, String body, BusinessNotificationRecipients recipients,
                           ReceiptMode receiptMode, boolean repliesAllowed) {
            this(subject, body, recipients, receiptMode, repliesAllowed, null);
        }
    }

    @Transactional
    public String send(SendRequest request) {
        Actor actor = actor();
        var mail = new InternalMail();
        mail.setSubject(subject(request.subject()));
        var body = InternalMailBody.parse(request.body(), request.bodyFormat());
        mail.setBody(body.value());
        mail.setBodyFormat(body.format());
        mail.setReceiptMode(Objects.requireNonNullElse(request.receiptMode(), ReceiptMode.NONE).name());
        mail.setRepliesAllowed(request.repliesAllowed());
        var selector = Objects.requireNonNullElse(request.recipients(), BusinessNotificationRecipients.none());
        return deliveries.execute(actor.tenantId(), actor.userId(), request.requestId(),
                () -> InternalMailDeliveryReceipts.sendFingerprint(mail.getSubject(), body,
                        mail.getReceiptMode(), mail.isRepliesAllowed(), selector),
                () -> send(actor, mail, selector, request.requestId()));
    }

    private String send(Actor actor, InternalMail mail, BusinessNotificationRecipients selector, String requestId) {
        var recipients = audiences.resolve(selector);
        if (recipients.isEmpty()) {
            throw warning("no-recipients", "请选择至少一名有效收件人");
        }
        var now = Instant.now();
        mail.setActivityAt(now);
        mail.setId(Ids.newId());
        bindImages(actor.tenantId(), null, requestId, mail.getId(), null, imageBody(mail.getBody(), mail.getBodyFormat()));
        store.insert(mail, now);
        var participantIds = new HashSet<>(recipients);
        participantIds.add(actor.userId());
        for (String userId : participantIds) {
            var member = new InternalMailMember();
            member.setMailId(mail.getId());
            member.setUserId(userId);
            member.setRecipient(recipients.contains(userId));
            store.insert(member, now);
        }
        var arriving = new HashSet<>(recipients);
        arriving.remove(actor.userId());
        changes.arrived(InternalMailModule.ALIAS, participantIds, arriving,
                arrival(mail.getId(), mail.getId(), now, false));
        return mail.getId();
    }

    public PageResult<Summary> list(Box box, PageRequest page) {
        Actor actor = actor();
        return store.list(actor.tenantId(), actor.userId(), Objects.requireNonNull(box), page);
    }

    public List<Summary> preview() {
        Actor actor = actor();
        return store.preview(actor.tenantId(), actor.userId());
    }

    public long unreadCount() {
        Actor actor = actor();
        return store.unreadCount(actor.tenantId(), actor.userId());
    }

    public PageResult<Account> candidates(String keyword, List<String> ids, PageRequest page) {
        Actor actor = actor();
        return accounts.candidates(actor.tenantId(), keyword, ids, page);
    }

    @Transactional
    public Detail open(String id, Box box) {
        return open(id, box, false);
    }

    @Transactional
    public Detail open(String id, Box box, boolean richText) {
        return open(id, box, richText ? 1 : 0);
    }

    @Transactional
    public Detail open(String id, Box box, int richTextVersion) {
        var thread = thread(actor(), id, box);
        var mail = thread.mail();
        if (mail.getRecalledAt() != null) {
            return new Detail(mail.getId(), mail.getRecalledAt(), null);
        }
        var member = thread.member();
        var now = receiptTime();
        boolean firstRead = box == Box.INBOX && member.getReadAt() == null;
        if (firstRead) {
            member.setReadAt(now);
            // The thread row is also the concurrency fence for callers using snapshot isolation.
            store.update(mail, now);
        }
        if (firstRead || member.getSeenReplyNumber() < mail.getLastReplyNumber()) {
            member.setSeenReplyNumber(mail.getLastReplyNumber());
            store.update(member, now);
            if (firstRead) thread.changed(changes);
            else changes.changed(InternalMailModule.ALIAS, List.of(member.getUserId()));
        }
        return detail(thread, box, richTextVersion);
    }

    @Transactional
    public void acknowledge(String id) {
        var thread = thread(actor(), id, Box.INBOX);
        var member = thread.member();
        thread.requireActive();
        if (receiptMode(thread.mail()) != ReceiptMode.ACKNOWLEDGMENT || member.getReadAt() == null) {
            throw warning("acknowledgment-unavailable", "请先阅读需要签收的站内信");
        }
        if (member.getAcknowledgedAt() != null) return;
        var now = receiptTime();
        member.setAcknowledgedAt(now);
        store.update(member, now);
        thread.changed(changes);
    }

    private Instant receiptTime() {
        // The first open returns the receipt before its timestamp is read back from PostgreSQL.
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    @Transactional
    public String reply(String id, Box box, String body) {
        return reply(id, box, body, null);
    }

    @Transactional
    public String reply(String id, Box box, String body, String requestId) {
        return reply(id, box, body, requestId, null);
    }

    @Transactional
    public String reply(String id, Box box, String body, String requestId, String bodyFormat) {
        var actor = actor();
        var message = InternalMailBody.parse(body, bodyFormat);
        return deliveries.execute(actor.tenantId(), actor.userId(), requestId,
                () -> InternalMailDeliveryReceipts.replyFingerprint(id, box.name(), message),
                () -> reply(thread(actor, id, box), message, requestId));
    }

    private String reply(ThreadAccess thread, InternalMailBody body, String requestId) {
        thread.requireActive();
        if (!thread.mayReply()) {
            throw warning("reply-unavailable", "当前站内信无法回复");
        }
        var mail = thread.mail();
        var now = Instant.now();
        mail.setLastReplyNumber(Math.incrementExact(mail.getLastReplyNumber()));
        mail.setActivityAt(now);

        var reply = new InternalMailReply();
        reply.setMailId(mail.getId());
        reply.setReplyNumber(mail.getLastReplyNumber());
        reply.setBody(body.value());
        reply.setBodyFormat(body.format());
        reply.setId(Ids.newId());
        bindImages(mail.getTenantId(), mail.getId(), requestId, reply.getId(), null, imageBody(body.value(), body.format()));
        store.insert(reply, now);
        store.update(mail, now);
        var participants = thread.visibleUsers();
        var arriving = participants.stream().filter(id -> !id.equals(thread.member().getUserId())).toList();
        changes.arrived(InternalMailModule.ALIAS, participants, arriving,
                arrival(reply.getId(), null, now, true));
        return reply.getId();
    }

    private static NotificationArrival arrival(String eventId, String mailId, Instant now, boolean reply) {
        return new NotificationArrival(eventId,
                reply ? "platform.notification.arrival.mail-reply" : "platform.notification.arrival.mail",
                reply ? "收到站内信回复" : "收到新站内信", "请在站内信中查看详情", now,
                new BusinessNotificationNavigateAction("open", "查看详情", InternalMailModule.ALIAS,
                        null, "LIST", mailId == null ? java.util.Map.of() : java.util.Map.of("mailId", mailId), true));
    }

    @Transactional
    public void revise(String id, String subject, String body) {
        revise(id, subject, body, null);
    }

    @Transactional
    public void revise(String id, String subject, String body, String bodyFormat) {
        var thread = thread(actor(), id, Box.SENT);
        thread.requireMutable();
        var mail = thread.mail();
        mail.setSubject(subject(subject));
        if (body != null || bodyFormat != null) {
            var previous = new InternalMailBody(mail.getBody(), mail.getBodyFormat());
            boolean downgrade = InternalMailBody.RICH_TEXT_EXTENDED.equals(previous.format())
                    && !InternalMailBody.RICH_TEXT_EXTENDED.equals(bodyFormat);
            if (downgrade) {
                if (!previous.echoesProjection(body, bodyFormat, imagePlaceholders())) {
                    throw warning("body-version-required", "请使用支持此富文本格式的客户端修改正文");
                }
            } else {
                var revised = InternalMailBody.parse(body, bodyFormat);
                if (!previous.equals(revised)) {
                    bindImages(mail.getTenantId(), null, id, id, imageBody(previous.value(), previous.format()),
                            imageBody(revised.value(), revised.format()));
                    mail.setBody(revised.value());
                    mail.setBodyFormat(revised.format());
                }
            }
        }
        store.update(mail, Instant.now());
        thread.changed(changes);
    }

    @Transactional
    public void recall(String id) {
        var thread = thread(actor(), id, Box.SENT);
        if (thread.mail().getRecalledAt() != null) return;
        thread.requireMutable();
        var now = Instant.now();
        var mail = thread.mail();
        bindImages(mail.getTenantId(), null, id, id, imageBody(mail.getBody(), mail.getBodyFormat()), null);
        for (var reply : store.replies(mail)) {
            bindImages(mail.getTenantId(), id, reply.getId(), reply.getId(), imageBody(reply.getBody(), reply.getBodyFormat()), null);
        }
        mail.setRecalledAt(now);
        store.update(thread.mail(), now);
        thread.changed(changes);
    }

    @Transactional
    public void remove(String id, Box box) {
        var thread = thread(actor(), id, box);
        var now = Instant.now();
        if (box == Box.SENT) {
            if (thread.mail().getRecalledAt() == null) {
                throw warning("sent-removal-unavailable", "只能删除已撤回的发件记录");
            }
            thread.mail().setSentRemovedAt(now);
            store.update(thread.mail(), now);
        } else {
            thread.member().setInboxRemovedAt(now);
            store.update(thread.member(), now);
        }
        changes.changed(InternalMailModule.ALIAS, List.of(thread.member().getUserId()));
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public String uploadImage(String draftId, String mailId, Box box, boolean revision, InputStream stream) {
        var target = imageAuthorization.execute(status -> authorizeImageUpload(draftId, mailId, box, revision));
        return images.upload(target, stream);
    }

    private Target authorizeImageUpload(String draftId, String mailId, Box box, boolean revision) {
        var actor = actor();
        if (mailId != null) {
            if (box == null) throw unavailable();
            var thread = thread(actor, mailId, box);
            if (revision) {
                if (box != Box.SENT || !mailId.equals(draftId)) throw unavailable();
                thread.requireMutable();
            } else {
                thread.requireActive();
                if (!thread.mayReply()) throw unavailable();
            }
        } else if (revision || box != null) {
            throw unavailable();
        }
        return imageTarget(revision ? null : mailId, draftId);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public RichTextImageService.Content pendingImage(String draftId, String replyTo, String fileId) {
        actor();
        return images.readPending(imageTarget(replyTo, draftId), fileId);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public RichTextImageService.Content attachedImage(String id, Box box, String replyId, String fileId) {
        var authorized = imageAuthorization.execute(status -> {
            var thread = thread(actor(), id, box);
            if (thread.mail().getRecalledAt() != null || box == Box.INBOX && thread.member().getReadAt() == null) {
                throw unavailable();
            }
            if (replyId == null) {
                return images.authorizeBound(thread.mail().getTenantId(), imageTarget(null, id),
                        imageBody(thread.mail().getBody(), thread.mail().getBodyFormat()), fileId);
            }
            var reply = store.reply(thread.mail(), replyId);
            if (reply == null) throw unavailable();
            return images.authorizeBound(thread.mail().getTenantId(), imageTarget(id, replyId),
                    imageBody(reply.getBody(), reply.getBodyFormat()), fileId);
        });
        return authorized.get();
    }

    private void bindImages(String tenantId, String replyTo, String draftId, String recordId, String previous, String next) {
        if (RichTextDocument.imageFileIds(previous).isEmpty() && RichTextDocument.imageFileIds(next).isEmpty()) return;
        if (draftId == null) throw warning("invalid-rich-body", "富文本正文无效或超出支持范围");
        images.bindChanges(tenantId, imageTarget(replyTo, draftId), imageTarget(replyTo, recordId), previous, next);
    }

    private static Target imageTarget(String replyTo, String id) {
        return new Target(InternalMailModule.ALIAS, replyTo, id, "body");
    }

    private static String imageBody(String body, String format) {
        return InternalMailBody.RICH_TEXT_EXTENDED.equals(format) ? body : null;
    }

    private Detail detail(ThreadAccess thread, Box box, int richTextVersion) {
        var mail = thread.mail();
        var member = thread.member();
        var mode = receiptMode(mail);
        var labels = accounts.labels(mail.getTenantId(), thread.members().stream()
                .map(InternalMailMember::getUserId).toList());
        var receipts = thread.members().stream().filter(InternalMailMember::isRecipient)
                .map(recipient -> new Receipt(account(labels, recipient.getUserId()),
                        mode != ReceiptMode.NONE ? recipient.getReadAt() : null,
                        mode == ReceiptMode.ACKNOWLEDGMENT ? recipient.getAcknowledgedAt() : null))
                .toList();
        String imagePlaceholder = richTextVersion >= 2 ? RichTextDocument.DEFAULT_IMAGE_PLACEHOLDER : imagePlaceholder();
        var replies = store.replies(mail).stream()
                .map(reply -> {
                    var body = InternalMailBody.forReader(reply.getBody(), reply.getBodyFormat(), richTextVersion, imagePlaceholder);
                    return new Reply(reply.getId(), account(labels, reply.getCreatedBy()), body.value(),
                            reply.getCreatedAt(), body.format());
                })
                .toList();
        boolean mayAcknowledge = mode == ReceiptMode.ACKNOWLEDGMENT && box == Box.INBOX
                && member.getReadAt() != null && member.getAcknowledgedAt() == null;
        var body = InternalMailBody.forReader(mail.getBody(), mail.getBodyFormat(), richTextVersion, imagePlaceholder);
        var message = new Message(mail.getSubject(), body.value(), account(labels, mail.getCreatedBy()),
                mail.getCreatedAt(), mode, receipts, replies, thread.mayReply(), mayAcknowledge, thread.mayModify(),
                body.format());
        return new Detail(mail.getId(), null, message);
    }

    private String imagePlaceholder() {
        return texts.resolve(IMAGE_PLACEHOLDER, Map.of()).text();
    }

    private Set<String> imagePlaceholders() {
        // The legacy client may have changed language since opening the mail.
        var placeholders = new HashSet<String>();
        placeholders.add(RichTextDocument.DEFAULT_IMAGE_PLACEHOLDER);
        var prepared = texts.prepare(List.of(IMAGE_PLACEHOLDER));
        placeholders.add(prepared.resolve(IMAGE_PLACEHOLDER, Map.of()).text());
        var catalog = languages.getIfAvailable();
        if (catalog != null) {
            for (var language : catalog.languages()) {
                if (language.enabled()) {
                    placeholders.add(prepared.resolve(IMAGE_PLACEHOLDER, Map.of(), language.tag()).text());
                }
            }
        }
        return placeholders;
    }

    private ThreadAccess thread(Actor actor, String id, Box box) {
        Objects.requireNonNull(box);
        var mail = store.lock(actor.tenantId(), id, actor.userId());
        if (mail == null) throw unavailable();
        var members = store.members(mail);
        var own = members.stream().filter(member -> actor.userId().equals(member.getUserId()))
                .findFirst().orElseThrow(InternalMailService::unavailable);
        var thread = new ThreadAccess(mail, members, own);
        if (!(box == Box.SENT ? thread.visibleSent() : thread.visibleInbox())) throw unavailable();
        return thread;
    }

    private Actor actor() {
        var user = CurrentUserContext.currentUser()
                .orElseThrow(() -> new AuthenticationRequiredException("authenticated user is required"));
        String tenantId = TenantContext.currentTenantId().filter(id -> id.equals(user.tenantId()))
                .orElseThrow(() -> new PlatformAccessDeniedException("internal mail requires the account's tenant"));
        tenants.verifyActiveTenant(tenantId);
        return new Actor(tenantId, user.userId());
    }

    private static Account account(Map<String, Account> labels, String userId) {
        return labels.getOrDefault(userId, new Account(userId, userId));
    }

    private static ReceiptMode receiptMode(InternalMail mail) {
        return ReceiptMode.valueOf(mail.getReceiptMode());
    }

    private static String subject(String value) {
        if (value == null || value.isBlank() || value.strip().length() > 200) {
            throw warning("invalid-subject", "请输入不超过 200 字的站内信主题");
        }
        return value.strip();
    }

    private static PlatformAccessDeniedException unavailable() {
        return new PlatformAccessDeniedException("internal mail is unavailable for this account");
    }

    static BusinessException warning(String key, String fallback) {
        String code = "platform.internal-mail." + key;
        return BusinessExceptions.warningText(code, TextReference.code(code, fallback));
    }

    private record Actor(String tenantId, String userId) {}

    private record ThreadAccess(InternalMail mail, List<InternalMailMember> members, InternalMailMember member) {
        boolean visibleInbox() {
            return member.isRecipient() && member.getInboxRemovedAt() == null;
        }

        boolean visibleSent() {
            return mail.getCreatedBy().equals(member.getUserId()) && mail.getSentRemovedAt() == null;
        }

        boolean mayReply() {
            return mail.isRepliesAllowed() && (visibleSent() || member.getReadAt() != null);
        }

        boolean mayModify() {
            return visibleSent() && members.stream().filter(InternalMailMember::isRecipient)
                    .noneMatch(recipient -> recipient.getReadAt() != null || recipient.getAcknowledgedAt() != null);
        }

        void requireActive() {
            if (mail.getRecalledAt() != null) throw warning("recalled", "该站内信已撤回");
        }

        void requireMutable() {
            requireActive();
            if (!mayModify()) throw warning("already-read", "已有收件人阅读，无法修改或撤回");
        }

        void changed(NotificationSectionChanges changes) {
            changes.changed(InternalMailModule.ALIAS, visibleUsers());
        }

        List<String> visibleUsers() {
            return members.stream()
                    .filter(item -> (item.isRecipient() && item.getInboxRemovedAt() == null)
                            || (mail.getCreatedBy().equals(item.getUserId()) && mail.getSentRemovedAt() == null))
                    .map(InternalMailMember::getUserId).toList();
        }
    }
}
