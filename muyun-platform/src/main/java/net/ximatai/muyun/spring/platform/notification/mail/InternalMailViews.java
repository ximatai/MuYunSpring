package net.ximatai.muyun.spring.platform.notification.mail;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

public final class InternalMailViews {
    private InternalMailViews() {}

    public enum ReceiptMode { NONE, READ, ACKNOWLEDGMENT }

    public enum Box { INBOX, SENT }

    public record Account(String id, String username) {}

    public record Summary(String id, String subject, Account sender, Instant activityAt,
                          boolean unread, boolean recalled, Box box) {}

    public record Receipt(Account recipient, Instant readAt, Instant acknowledgedAt) {}

    public record Reply(String id, Account author, String body, Instant createdAt,
                        @JsonInclude(JsonInclude.Include.NON_NULL) String bodyFormat) {
        public Reply(String id, Account author, String body, Instant createdAt) {
            this(id, author, body, createdAt, null);
        }
    }

    public record Detail(String id, Instant recalledAt, Message message) {}

    public record Message(String subject, String body, Account sender, Instant sentAt, ReceiptMode receiptMode,
                          List<Receipt> receipts, List<Reply> replies, boolean mayReply,
                          boolean mayAcknowledge, boolean mayReviseOrRecall,
                          @JsonInclude(JsonInclude.Include.NON_NULL) String bodyFormat) {
        public Message(String subject, String body, Account sender, Instant sentAt, ReceiptMode receiptMode,
                       List<Receipt> receipts, List<Reply> replies, boolean mayReply,
                       boolean mayAcknowledge, boolean mayReviseOrRecall) {
            this(subject, body, sender, sentAt, receiptMode, receipts, replies, mayReply,
                    mayAcknowledge, mayReviseOrRecall, null);
        }
    }
}
