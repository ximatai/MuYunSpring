package net.ximatai.muyun.spring.platform.notification;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class BusinessNotificationContractTest {
    @Test
    void shouldNormalizeRecipientDimensionsAndKeepActionsDeclarative() {
        BusinessNotification notification = new BusinessNotification(
                "notice-1", "workflow.approval-arrived", "有新的审批", "采购申请", "请及时处理", false,
                new BusinessNotificationRecipients(false, List.of("tenant-a", " tenant-a "),
                        List.of(), List.of("department-a"), List.of("position-a"), List.of("user-a", "user-a")),
                List.of(
                        new BusinessNotificationNavigateAction("view", "查看", "workflow.task", "task-1", "DETAIL",
                                Map.of(), false),
                        new BusinessNotificationRecordAction("approve", "同意", "workflow.approval", "task-1",
                                "approve", Map.of(), false, null, true),
                        new BusinessNotificationRecordAction("reject", "拒绝", "mr.remote_support", "support-1",
                                "rejectKnowledge", Map.of(), true, "确认拒绝？", true)));

        assertThat(notification.dismissible()).isFalse();
        assertThat(notification.recipients().tenantIds()).containsExactly("tenant-a");
        assertThat(notification.recipients().userIds()).containsExactly("user-a");
        assertThat(notification.actions()).hasSize(3);
        assertThat(notification.actions().get(1)).isInstanceOf(BusinessNotificationRecordAction.class);
        assertThat(notification.actions().get(2)).isInstanceOf(BusinessNotificationRecordAction.class);
        assertThat((BusinessNotificationRecordAction) notification.actions().get(2))
                .extracting(BusinessNotificationRecordAction::actionCode)
                .isEqualTo("rejectKnowledge");
    }

    @Test
    void shouldRequireAnActionCodeRatherThanAnEndpointPath() {
        assertThatIllegalArgumentException().isThrownBy(() -> new BusinessNotificationRecordAction(
                "reject", "拒绝", "mr.remote_support", "support-1", "knowledge/reject",
                Map.of(), true, "确认拒绝？", true))
                .withMessage("invalid business notification action code: knowledge/reject");
    }

    @Test
    void shouldKeepPresentationMetadataOptionalForExistingCallers() {
        BusinessNotification existingNotification = new BusinessNotification(
                "notice-1", "demo.notice", "标题", null, "正文", true,
                BusinessNotificationRecipients.none(), List.of());
        Instant occurredAt = Instant.parse("2026-09-11T06:57:39Z");
        BusinessNotification presenceNotification = new BusinessNotification(
                "notice-2", "helmet.presence.online", "安全帽已上线", "设备：HELMET-LOCAL-001", "已连接到设备接入服务。",
                true, BusinessNotificationRecipients.none(), List.of(), BusinessNotificationTone.SUCCESS, occurredAt);

        assertThat(existingNotification.tone()).isNull();
        assertThat(existingNotification.occurredAt()).isNull();
        assertThat(presenceNotification.tone()).isEqualTo(BusinessNotificationTone.SUCCESS);
        assertThat(presenceNotification.occurredAt()).isEqualTo(occurredAt);
    }

    @Test
    void shouldDeferDeliveryUntilTransactionCommit() {
        RecordingDelivery delivery = new RecordingDelivery();
        TransactionalBusinessNotificationService publisher = new TransactionalBusinessNotificationService(delivery);
        BusinessNotification notification = new BusinessNotification("notice-1", "demo.notice", "标题", null, "正文", true,
                BusinessNotificationRecipients.none(), List.of());

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            publisher.publish(notification);
            assertThat(delivery.notifications).isEmpty();
            TransactionSynchronizationUtils.triggerAfterCommit();
            assertThat(delivery.notifications).containsExactly(notification);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void shouldDeliverImmediatelyWhenSynchronizationExistsWithoutActualTransaction() {
        RecordingDelivery delivery = new RecordingDelivery();
        TransactionalBusinessNotificationService publisher = new TransactionalBusinessNotificationService(delivery);
        BusinessNotification notification = new BusinessNotification("notice-1", "demo.notice", "标题", null, "正文", true,
                BusinessNotificationRecipients.none(), List.of());

        TransactionSynchronizationManager.initSynchronization();
        try {
            publisher.publish(notification);
            assertThat(delivery.notifications).containsExactly(notification);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void doesNotPublishEarlyWhenAnActualTransactionHasNoSynchronization() {
        var delivery = new RecordingDelivery();
        var publisher = new TransactionalBusinessNotificationService(delivery);
        var notification = new BusinessNotification("notice-1", "demo.notice", "Title", null, "Body", true,
                BusinessNotificationRecipients.none(), List.of());
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> publisher.publish(notification))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("requires transaction synchronization");
            assertThat(delivery.notifications).isEmpty();
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void failingDeliveryIsInvokedOnceAndReportedFromTheCommitCallback() {
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var failure = new IllegalStateException("delivery failed");
        var publisher = new TransactionalBusinessNotificationService(notification -> {
            calls.incrementAndGet();
            throw failure;
        });
        var notification = new BusinessNotification("notice-1", "demo.notice", "Title", null, "Body", true,
                BusinessNotificationRecipients.none(), List.of());
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            publisher.publish(notification);
            assertThat(calls.get()).isZero();
            org.assertj.core.api.Assertions.assertThatThrownBy(TransactionSynchronizationUtils::triggerAfterCommit)
                    .isInstanceOf(net.ximatai.muyun.spring.ability.TransactionScopeSupport.AfterCommitActionException.class)
                    .hasCause(failure);
            assertThat(calls.get()).isOne();
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private static final class RecordingDelivery implements BusinessNotificationDelivery {
        private final List<BusinessNotification> notifications = new java.util.ArrayList<>();

        @Override
        public void deliver(BusinessNotification notification) {
            notifications.add(notification);
        }
    }
}
