package net.ximatai.muyun.spring.iam.web.realtime;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.iam.user.UserSessionService;
import net.ximatai.muyun.spring.platform.notification.BusinessNotification;
import net.ximatai.muyun.spring.platform.notification.BusinessNotificationDelivery;
import net.ximatai.muyun.spring.platform.notification.BusinessNotificationRecipients;
import net.ximatai.muyun.spring.platform.notification.DefaultBusinessNotificationRecipientResolver;
import net.ximatai.muyun.spring.platform.notification.WorkflowNotificationAdapter;
import net.ximatai.muyun.spring.platform.workflow.WorkflowInstance;
import net.ximatai.muyun.spring.platform.workflow.WorkflowInstanceDao;
import net.ximatai.muyun.spring.platform.workflow.WorkflowInstanceStatus;
import net.ximatai.muyun.spring.platform.workflow.WorkflowNodeInstanceDao;
import net.ximatai.muyun.spring.platform.workflow.WorkflowRuntimePluginContext;
import net.ximatai.muyun.spring.platform.workflow.WorkflowRuntimePluginEventType;
import net.ximatai.muyun.spring.platform.workflow.WorkflowTask;
import net.ximatai.muyun.spring.platform.workflow.WorkflowTaskDao;
import net.ximatai.muyun.spring.platform.workflow.WorkflowTaskKind;
import net.ximatai.muyun.spring.platform.web.notification.BusinessNotificationNotifier;
import net.ximatai.muyun.spring.web.realtime.CurrentUserPrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class OnlineBusinessNotificationDeliveryTest {
    @Test
    void scopedCardsWithFixedRecipientsOnlyAuthenticateTargetConnections() {
        var sessions = mock(UserSessionService.class);
        var connections = new RealtimeConnectionRegistry();
        var user = CurrentUser.tenantUser("recipient", "Recipient", "tenant-a");
        connections.register("ws-one", new CurrentUserPrincipal(user, "token-target"));
        connections.register("ws-two", new CurrentUserPrincipal(user, "token-target"));
        connections.register("unrelated", new CurrentUserPrincipal(
                CurrentUser.tenantUser("other", "Other", "tenant-a"), "token-unrelated"));
        connections.register("wrong-tenant", new CurrentUserPrincipal(
                CurrentUser.tenantUser(user.userId(), "Recipient", "tenant-b"), "token-wrong-tenant"));
        var other = CurrentUser.tenantUser("second-assignee", "Second", "tenant-a");
        connections.register("ws-other", new CurrentUserPrincipal(other, "token-other"));
        connections.register("ws-revoked", new CurrentUserPrincipal(user, "token-revoked"));
        connections.register("ws-moved", new CurrentUserPrincipal(user, "token-moved"));
        when(sessions.currentUserSnapshot("token-moved")).thenReturn(Optional.of(
                CurrentUser.tenantUser(user.userId(), "Moved", "tenant-b")));
        when(sessions.currentUserSnapshot("token-target")).thenReturn(Optional.of(user));
        when(sessions.currentUserSnapshot("token-other")).thenReturn(Optional.of(other));
        var calls = new ArrayList<String>();
        BusinessNotificationNotifier notifier = new BusinessNotificationNotifier() {
            @Override public void notifyUser(String userId, BusinessNotification notification) {
                throw new AssertionError("tenant delivery must be session scoped");
            }

            @Override public void notifySessions(String userId, List<String> sessionIds, boolean allSessionsEligible,
                                                 BusinessNotification notification) {
                assertThat(allSessionsEligible).isFalse();
                sessionIds.forEach(session -> calls.add(session + ":" + notification.id()));
            }
        };
        var delivery = new OnlineBusinessNotificationDelivery(connections, sessions,
                new DefaultBusinessNotificationRecipientResolver(), notifier);

        delivery.deliverBatchInTenant("tenant-a", List.of(
                card("todo-one", "recipient"), card("todo-two", "recipient", "second-assignee"),
                card("todo-three", "second-assignee")));

        verify(sessions).currentUserSnapshot("token-target");
        verify(sessions).currentUserSnapshot("token-other");
        verify(sessions).currentUserSnapshot("token-revoked");
        verify(sessions).currentUserSnapshot("token-moved");
        verifyNoMoreInteractions(sessions);
        assertThat(calls).containsExactlyInAnyOrder(
                "ws-one:todo-one", "ws-two:todo-one", "ws-one:todo-two", "ws-two:todo-two",
                "ws-other:todo-two", "ws-other:todo-three");
    }

    @Test
    void userOnlyHostNotifierDiagnosesTenantWorkflowCardsWithoutBroadcasting(CapturedOutput output) {
        var sessions = mock(UserSessionService.class);
        var connections = new RealtimeConnectionRegistry();
        var recipient = CurrentUser.tenantUser("recipient", "Recipient", "tenant-a");
        connections.register("ws-one", new CurrentUserPrincipal(recipient, "token-one"));
        connections.register("ws-foreign", new CurrentUserPrincipal(
                CurrentUser.tenantUser(recipient.userId(), "Recipient", "tenant-b"), "token-foreign"));
        when(sessions.currentUserSnapshot("token-one")).thenReturn(Optional.of(recipient));
        var oldUserQueue = new ArrayList<BusinessNotification>();
        BusinessNotificationNotifier notifier = (userId, notification) -> oldUserQueue.add(notification);
        BusinessNotificationDelivery delivery = new OnlineBusinessNotificationDelivery(connections, sessions,
                new DefaultBusinessNotificationRecipientResolver(), notifier);

        var instance = new WorkflowInstance();
        instance.setId("instance");
        instance.setTenantId("tenant-a");
        instance.setModuleAlias("demo.approval");
        instance.setInstanceStatus(WorkflowInstanceStatus.COMPLETED);
        instance.setStartedBy(recipient.userId());
        var notice = new WorkflowTask();
        notice.setId("notice");
        notice.setTaskKind(WorkflowTaskKind.NOTICE);
        notice.setAssigneeId(recipient.userId());
        var instances = mock(WorkflowInstanceDao.class);
        var tasks = mock(WorkflowTaskDao.class);
        when(instances.findById(instance.getId())).thenReturn(instance);
        when(tasks.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(notice));
        var host = new StaticListableBeanFactory();
        host.addBean("businessNotificationDelivery", delivery);
        var workflow = new WorkflowNotificationAdapter(tasks, mock(WorkflowNodeInstanceDao.class), instances,
                host.getBeanProvider(BusinessNotificationDelivery.class));
        workflow.handle(new WorkflowRuntimePluginContext(WorkflowRuntimePluginEventType.AFTER_COMPLETE, "complete",
                instance.getModuleAlias(), "record", instance.getId(), null, null, recipient.userId(),
                null, null, null, null, instance, null, null));

        assertThat(oldUserQueue).isEmpty();
        assertThat(output.getAll().lines().filter(line -> line.contains("implement notifySessions"))).hasSize(2);
        verify(sessions).currentUserSnapshot("token-one");
        verifyNoMoreInteractions(sessions);
    }

    private static BusinessNotification card(String id, String... users) {
        var recipients = new BusinessNotificationRecipients(false, null, null, null, null, List.of(users));
        return new BusinessNotification(id, "test.card", "Card", null, "Body", true, recipients, List.of());
    }

    @Test
    void legacyNotifierStillRunsOnceForAnAccountWhoseObservedConnectionsAreAllValid() {
        var sessions = mock(UserSessionService.class);
        var connections = new RealtimeConnectionRegistry();
        var user = CurrentUser.tenantUser("recipient", "Recipient", "tenant-a");
        connections.register("ws-one", new CurrentUserPrincipal(user, "token-one"));
        connections.register("ws-two", new CurrentUserPrincipal(user, "token-two"));
        when(sessions.currentUserSnapshot("token-one")).thenReturn(Optional.of(user));
        when(sessions.currentUserSnapshot("token-two")).thenReturn(Optional.of(user));
        var calls = new ArrayList<String>();
        BusinessNotificationNotifier notifier = (userId, card) -> calls.add(userId + ":" + card.id());
        var delivery = new OnlineBusinessNotificationDelivery(connections, sessions,
                new DefaultBusinessNotificationRecipientResolver(), notifier);
        var recipients = new BusinessNotificationRecipients(false, null, null, null, null, List.of(user.userId()));
        var card = new BusinessNotification("card", "test.card", "Card", null, "Body", true, recipients, List.of());

        delivery.deliver(card);
        assertThat(calls).containsExactly("recipient:card");

        calls.clear();
        when(sessions.currentUserSnapshot("token-two")).thenReturn(Optional.empty());
        delivery.deliver(card);
        assertThat(calls).isEmpty();

        connections.unregister("ws-two");
        delivery.deliver(card);
        assertThat(calls).containsExactly("recipient:card");
    }
}
