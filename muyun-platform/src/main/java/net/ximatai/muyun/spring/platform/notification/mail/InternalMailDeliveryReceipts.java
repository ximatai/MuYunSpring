package net.ximatai.muyun.spring.platform.notification.mail;

import net.ximatai.muyun.spring.ability.PlatformAbilityRuntime;
import net.ximatai.muyun.spring.common.exception.PlatformErrors;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.i18n.TextReference;
import net.ximatai.muyun.spring.common.model.EntityLifecycle;
import net.ximatai.muyun.spring.platform.notification.BusinessNotificationRecipients;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static net.ximatai.muyun.spring.platform.save.RecordSaveReceiptService.digest;

@Component
class InternalMailDeliveryReceipts {
    private static final String CONFLICT = "platform.internal-mail.delivery-request-conflict";

    private final InternalMailDeliveryReceiptDao receipts;

    InternalMailDeliveryReceipts(InternalMailDeliveryReceiptDao receipts) {
        this.receipts = receipts;
    }

    /** The partition lock, delivery and receipt share the caller's transaction. */
    String execute(String tenantId, String userId, String requestId, Supplier<String> fingerprint,
                   Supplier<String> deliver) {
        if (requestId == null) return deliver.get();
        if (!requestId.matches("[a-zA-Z0-9-]{16,80}")) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "platform.internal-mail.invalid-delivery-request", "站内信发送请求标识无效"));
        }
        String requestDigest = fingerprint(tenantId, userId, requestId);
        String recordId = requestDigest.substring(0, 32);
        String payloadDigest = fingerprint.get();
        PlatformAbilityRuntime.lockMutationPartition(InternalMailModule.ALIAS + ".delivery", requestDigest);

        var existing = receipts.findById(recordId);
        if (existing != null) {
            if (!requestDigest.equals(existing.getRequestDigest())
                    || !tenantId.equals(existing.getTenantId()) || !userId.equals(existing.getCreatedBy())) {
                throw new IllegalStateException("Internal mail delivery request identity collision");
            }
            if (!payloadDigest.equals(existing.getPayloadDigest())) {
                var conflict = TextReference.code(CONFLICT, "该请求标识已用于不同的发信或回复内容");
                throw new PlatformException(CONFLICT, 409, conflict.originalText(),
                        null, null, List.of(), Map.of(), Map.of(), conflict);
            }
            // Replay only the actor's original result identifier, even after the mailbox item changes.
            return existing.getDeliveryId();
        }

        String deliveryId = deliver.get();
        var receipt = new InternalMailDeliveryReceipt();
        receipt.setId(recordId);
        receipt.setTenantId(tenantId);
        receipt.setCreatedBy(userId);
        receipt.setRequestDigest(requestDigest);
        receipt.setPayloadDigest(payloadDigest);
        receipt.setDeliveryId(deliveryId);
        EntityLifecycle.prepareInsert(receipt, Instant.now());
        receipts.insert(receipt);
        return deliveryId;
    }

    static String sendFingerprint(String subject, InternalMailBody body, String receiptMode, boolean repliesAllowed,
                                  BusinessNotificationRecipients recipients) {
        return fingerprint(operation("send", body), subject, body.value(), receiptMode, Boolean.toString(repliesAllowed),
                Boolean.toString(recipients.systemWide()), selector(recipients.tenantIds()),
                selector(recipients.organizationIds()), selector(recipients.departmentIds()),
                selector(recipients.positionIds()), selector(recipients.userIds()));
    }

    static String replyFingerprint(String mailId, String box, InternalMailBody body) {
        return fingerprint(operation("reply", body), mailId, box, body.value());
    }

    private static String operation(String name, InternalMailBody body) {
        return body.format() == null ? name : name + "/" + body.format();
    }

    private static String selector(List<String> values) {
        return fingerprint(values.stream().sorted().toArray(String[]::new));
    }

    private static String fingerprint(String... values) {
        var canonical = new StringBuilder();
        for (String value : values) canonical.append(value.length()).append(':').append(value);
        return digest(canonical.toString());
    }
}
