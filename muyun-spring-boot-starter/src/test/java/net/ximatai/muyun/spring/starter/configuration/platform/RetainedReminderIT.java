package net.ximatai.muyun.spring.starter.configuration.platform;

import com.jayway.jsonpath.JsonPath;
import net.ximatai.muyun.database.core.IDatabaseOperations;
import net.ximatai.muyun.spring.common.model.EntityLifecycle;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.tenant.Tenant;
import net.ximatai.muyun.spring.iam.tenant.TenantDao;
import net.ximatai.muyun.spring.iam.user.AuthenticationMethod;
import net.ximatai.muyun.spring.iam.user.UserAccount;
import net.ximatai.muyun.spring.iam.user.UserAccountDao;
import net.ximatai.muyun.spring.iam.user.UserSessionService;
import net.ximatai.muyun.spring.platform.notification.BusinessNotificationDelivery;
import net.ximatai.muyun.spring.platform.notification.BusinessNotificationRecipients;
import net.ximatai.muyun.spring.platform.notification.NotificationSectionChanged;
import net.ximatai.muyun.spring.platform.notification.RetainedReminderService;
import net.ximatai.muyun.spring.platform.notification.RetainedReminderTarget;
import net.ximatai.muyun.spring.platform.notification.RetainedReminderUpdate;
import net.ximatai.muyun.spring.platform.notification.RetainedReminderUpdate.Change;
import net.ximatai.muyun.spring.platform.module.StaticModuleActionDefinition;
import net.ximatai.muyun.spring.platform.web.StaticModuleDefinitionCatalog;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes = RetainedReminderIT.Application.class, properties = {
        "muyun.runtime.mode=development", "spring.http.converters.preferred-json-mapper=jackson2"
})
@AutoConfigureMockMvc
@RecordApplicationEvents
class RetainedReminderIT {
    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    private static final String PATH = "/" + RetainedReminderService.MODULE_ALIAS;

    @Autowired RetainedReminderService reminders;
    @Autowired TenantDao tenants;
    @Autowired UserAccountDao accounts;
    @Autowired UserSessionService sessions;
    @Autowired IDatabaseOperations<?> database;
    @Autowired MockMvc mvc;
    @Autowired StaticModuleDefinitionCatalog staticModules;
    @Autowired ApplicationEvents events;
    @Autowired PlatformTransactionManager transactions;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    BusinessNotificationDelivery notificationDelivery;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", postgres::getJdbcUrl);
        properties.add("spring.datasource.username", postgres::getUsername);
        properties.add("spring.datasource.password", postgres::getPassword);
    }

    @Test
    void offlineMonitoringRecipientsQueryAndRespondToTheCurrentOccurrence() throws Exception {
        String tenant = tenant("reminder_monitoring");
        String alice = account(tenant, "alice", true);
        String bob = account(tenant, "bob", true);
        String outsider = account(tenant, "not-a-recipient", true);
        String disabled = account(tenant, "disabled", false);
        String otherTenant = tenant("reminder_other");
        String carol = account(otherTenant, "carol", true);
        var recipients = new BusinessNotificationRecipients(false, null, null, null, null,
                List.of(alice, bob, disabled, alice, carol));

        // The monitoring source owns the sampling policy and the stable occurrence and sample IDs.
        var first = observation("helmet-7:round-1", 1, "10", Change.REQUIRE_ACKNOWLEDGEMENT, recipients);
        Instant beforePublication = Instant.now();
        String id = inTenant(tenant, () -> {
            var tx = new TransactionTemplate(transactions);
            return tx.execute(status -> {
                String published = reminders.publish(first);
                assertThat(changes()).isEmpty();
                return published;
            });
        });
        assertThat(changes()).containsExactly(new NotificationSectionChanged(tenant,
                RetainedReminderService.SECTION_KEY, Set.of(alice, bob)));
        assertThat(publish(tenant, first)).isEqualTo(id);
        assertThat(changes()).hasSize(1);
        assertArrivals(tenant, id + ":1");

        mvc.perform(get(PATH + "/count")).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH + "/inbox")).andExpect(status().isUnauthorized());
        String aliceToken = token(tenant, alice);
        String bobToken = token(tenant, bob);
        String outsiderToken = token(tenant, outsider);
        String carolToken = token(otherTenant, carol);
        count(aliceToken, 1);
        count(bobToken, 1);
        count(outsiderToken, 0);
        count(carolToken, 0);
        mvc.perform(get(PATH + "/inbox").header("Authorization", outsiderToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get(PATH + "/inbox").header("Authorization", carolToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get(PATH + "/count").header("Authorization", carolToken)
                        .header("X-MuYun-Tenant-Id", tenant))
                .andExpect(status().isForbidden());
        response(outsiderToken, id, "read", 1).andExpect(status().isForbidden());
        response(carolToken, id, "acknowledge", 1).andExpect(status().isForbidden());

        mvc.perform(get(PATH + "/inbox").header("Authorization", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].revision").value(1))
                .andExpect(jsonPath("$.items[0].readAt").doesNotExist())
                .andExpect(jsonPath("$.items[0].acknowledgementPending").value(true))
                .andExpect(result -> {
                    String updatedAt = JsonPath.read(result.getResponse().getContentAsString(), "$.items[0].updatedAt");
                    assertThat(Instant.parse(updatedAt)).isBetween(beforePublication.minusSeconds(1), Instant.now());
                });
        count(aliceToken, 1);
        response(aliceToken, id, "read", 1).andExpect(status().isOk());
        count(aliceToken, 1);
        response(aliceToken, id, "acknowledge", 1).andExpect(status().isOk());
        response(aliceToken, id, "acknowledge", 1).andExpect(status().isOk());
        count(aliceToken, 0);
        count(bobToken, 1);

        assertThat(publish(tenant, observation("helmet-7:round-1", 2, "20", Change.UPDATE, null))).isEqualTo(id);
        assertThat(publish(tenant, first)).isEqualTo(id);
        mvc.perform(get(PATH + "/inbox").header("Authorization", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].content").value("Latest sample: 20"))
                .andExpect(jsonPath("$.items[0].readAt").exists())
                .andExpect(jsonPath("$.items[0].acknowledgedAt").exists());
        count(aliceToken, 0);

        assertArrivals(tenant, id + ":1");
        publish(tenant, observation("helmet-7:round-1", 3, "35", Change.REQUIRE_ACKNOWLEDGEMENT, null));
        count(aliceToken, 1);
        response(aliceToken, id, "acknowledge", 2).andExpect(status().isConflict());
        response(aliceToken, id, "acknowledge", 3).andExpect(status().isOk());
        count(aliceToken, 0);
        assertThat(database.query("""
                SELECT read_revision, content FROM platform_retained_reminder_ack
                WHERE tenant_id = ? ORDER BY read_revision
                """, tenant)).hasSize(2).satisfiesExactly(
                fact -> assertThat(fact).containsEntry("read_revision", 1).containsEntry("content", "Latest sample: 10"),
                fact -> assertThat(fact).containsEntry("read_revision", 3).containsEntry("content", "Latest sample: 35"));

        var recovered = observation("helmet-7:round-1", 4, "normal", Change.RESOLVE, null);
        publish(tenant, recovered);
        count(bobToken, 0);
        response(bobToken, id, "acknowledge", 4).andExpect(status().isConflict());
        assertThatThrownBy(() -> publish(tenant, observation("helmet-7:round-1", 5, "40", Change.UPDATE, null)))
                .isInstanceOf(IllegalArgumentException.class);
        String next = publish(tenant, observation("helmet-7:round-2", 1, "12", Change.UPDATE, recipients));
        assertThat(next).isNotEqualTo(id);
        assertArrivals(tenant, id + ":1", id + ":3", next + ":1");
        count(bobToken, 1);
        mvc.perform(get(PATH + "/inbox").header("Authorization", bobToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(next))
                .andExpect(jsonPath("$.items[1].id").value(id))
                .andExpect(jsonPath("$.items[1].active").value(false))
                .andExpect(jsonPath("$.items[1].acknowledgementPending").value(false));
    }

    @Test
    void scannedDomainModuleProjectsActionsAndSourceTargetsKeepOrdinaryRecordAuthorization() throws Exception {
        var definition = staticModules.find(RetainedReminderService.MODULE_ALIAS).orElseThrow();
        assertThat(definition.tenantAccessible()).isTrue();
        assertThat(definition.actions()).extracting(StaticModuleActionDefinition::actionCode)
                .containsExactlyInAnyOrder("count", "inbox", "read", "acknowledge");
        assertThat(definition.capabilities()).isEmpty();

        String tenant = tenant("reminder_source_target");
        String reader = account(tenant, "reader", true);
        String firstRecord = account(tenant, "source-one", true);
        String nextRecord = account(tenant, "source-two", true);
        var recipients = new BusinessNotificationRecipients(false, null, null, null, null, List.of(reader));
        String occurrence = "helmet-11:round-1";
        var first = new RetainedReminderTarget("iam.user", firstRecord);
        var next = new RetainedReminderTarget("iam.user", nextRecord);
        var initial = new RetainedReminderUpdate("test.helmet-monitoring", occurrence, 1, "Helmet 11",
                "A source target is available", Change.REQUIRE_ACKNOWLEDGEMENT, recipients, first);
        String reminderId = publish(tenant, initial);
        String token = token(tenant, reader);
        mvc.perform(get(PATH + "/inbox").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].target.moduleAlias").value(first.moduleAlias()))
                .andExpect(jsonPath("$.items[0].target.recordId").value(first.recordId()));

        mvc.perform(get("/iam.user/view/{id}", first.recordId()).header("Authorization", token))
                .andExpect(status().isForbidden());
        count(token, 1);
        mvc.perform(get(PATH + "/inbox").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].readAt").doesNotExist())
                .andExpect(jsonPath("$.items[0].acknowledgementPending").value(true));

        assertThat(publish(tenant, new RetainedReminderUpdate("test.helmet-monitoring", occurrence, 2,
                "Helmet 11", "The source record changed", Change.UPDATE, null, next))).isEqualTo(reminderId);
        assertThat(publish(tenant, initial)).isEqualTo(reminderId);
        mvc.perform(get(PATH + "/inbox").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].target.recordId").value(next.recordId()));

        publish(tenant, observation(occurrence, 3, "normal", Change.RESOLVE, null));
        mvc.perform(get(PATH + "/inbox").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].target").doesNotExist());
        assertThatThrownBy(() -> new RetainedReminderTarget("https://example.org/alert", firstRecord))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sourceTransactionsAndConcurrentRetryShareOneStableReminder() throws Exception {
        String tenant = tenant("reminder_transaction");
        String id = account(tenant, "recipient", true);
        var selection = new BusinessNotificationRecipients(false, null, null, null, null, List.of(id));
        var update = observation("helmet-9:round-1", 1, "15", Change.UPDATE, selection);
        inTenant(tenant, () -> {
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                reminders.publish(update);
                status.setRollbackOnly();
            });
            var nested = new TransactionTemplate(transactions);
            nested.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
            new TransactionTemplate(transactions).executeWithoutResult(outer ->
                    nested.executeWithoutResult(savepoint -> {
                        reminders.publish(update);
                        savepoint.setRollbackOnly();
                    }));
            return null;
        });
        assertThat(changes()).isEmpty();
        assertArrivals(tenant);
        String token = token(tenant, id);
        count(token, 0);

        try (var pool = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var work = (java.util.concurrent.Callable<String>) () -> {
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start timed out");
                return publish(tenant, update);
            };
            var left = pool.submit(work);
            var right = pool.submit(work);
            start.countDown();
            assertThat(left.get(10, TimeUnit.SECONDS)).isEqualTo(right.get(10, TimeUnit.SECONDS));
        }
        count(token, 1);
        mvc.perform(get(PATH + "/inbox").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1));
    }

    @Test
    void escalationWithoutAcknowledgementStillArrivesAndKeepsTheReadState() throws Exception {
        String tenant = tenant("reminder_escalation");
        String reader = account(tenant, "reader", true);
        var users = new BusinessNotificationRecipients(false, null, null, null, null, List.of(reader));
        String id = publish(tenant, observation("equipment:1", 1, "10", Change.UPDATE, users));
        String token = token(tenant, reader);
        response(token, id, "read", 1).andExpect(status().isOk());
        publish(tenant, observation("equipment:1", 2, "20", Change.ESCALATE, null));
        assertArrivals(tenant, id + ":1", id + ":2");
        count(token, 0);
    }

    @Test
    void arrivalFollowsTheFinalCommittedOccurrenceStateAndSavepointRollbacks() {
        String tenant = tenant("reminder_arrival_commit");
        String reader = account(tenant, "reader", true);
        var users = new BusinessNotificationRecipients(false, null, null, null, null, List.of(reader));
        var tx = new TransactionTemplate(transactions);
        var nested = new TransactionTemplate(transactions);
        nested.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
        String occurrence = "equipment:resolved-in-one-transaction";
        inTenant(tenant, () -> tx.execute(status -> {
            reminders.publish(observation(occurrence, 1, "10", Change.UPDATE, users));
            reminders.publish(observation(occurrence, 2, "50", Change.ESCALATE, null));
            return reminders.publish(observation(occurrence, 3, "normal", Change.RESOLVE, null));
        }));
        assertArrivals(tenant);
        assertThat(changes()).containsExactly(new NotificationSectionChanged(
                tenant, RetainedReminderService.SECTION_KEY, Set.of(reader)));

        String active = "equipment:savepoint";
        var escalated = observation(active, 2, "60", Change.REQUIRE_ACKNOWLEDGEMENT, null);
        var recovered = observation(active, 3, "normal", Change.RESOLVE, null);
        var id = inTenant(tenant, () -> tx.execute(status -> {
            reminders.publish(observation(active, 1, "10", Change.UPDATE, users));
            nested.executeWithoutResult(savepoint -> {
                reminders.publish(observation(active, 4, "70", Change.ESCALATE, null));
                savepoint.setRollbackOnly();
            });
            reminders.publish(escalated);
            nested.executeWithoutResult(savepoint -> {
                reminders.publish(recovered);
                savepoint.setRollbackOnly();
            });
            return reminders.publish(escalated);
        }));
        assertArrivals(tenant, id + ":2");
        publish(tenant, recovered);
        assertArrivals(tenant, id + ":2");

        String existing = "equipment:existing";
        String existingId = publish(tenant, observation(existing, 1, "10", Change.UPDATE, users));
        inTenant(tenant, () -> tx.execute(status -> {
            reminders.publish(observation(existing, 2, "60", Change.ESCALATE, null));
            return reminders.publish(observation(existing, 3, "normal", Change.RESOLVE, null));
        }));
        assertArrivals(tenant, id + ":2", existingId + ":1");
    }

    private void assertArrivals(String tenant, String... ids) {
        var notices = org.mockito.ArgumentCaptor.forClass(
                net.ximatai.muyun.spring.platform.notification.BusinessNotification.class);
        org.mockito.Mockito.verify(notificationDelivery, org.mockito.Mockito.times(ids.length))
                .deliverInTenant(org.mockito.ArgumentMatchers.eq(tenant), notices.capture());
        assertThat(notices.getAllValues()).extracting(notice -> notice.id())
                .containsExactly(java.util.Arrays.stream(ids)
                        .map(id -> RetainedReminderService.SECTION_KEY + ":" + id).toArray(String[]::new));
        assertThat(notices.getAllValues()).allSatisfy(notice ->
                assertThat(notice.content()).doesNotContain("Latest sample"));
    }

    private List<NotificationSectionChanged> changes() {
        return events.stream(NotificationSectionChanged.class)
                .filter(event -> RetainedReminderService.SECTION_KEY.equals(event.sectionKey())).toList();
    }

    private static RetainedReminderUpdate observation(String occurrence, int revision, String sample, Change change,
                                                     BusinessNotificationRecipients recipients) {
        return new RetainedReminderUpdate("test.helmet-monitoring", occurrence, revision, "Helmet 7",
                "Latest sample: " + sample, change, recipients);
    }

    private String publish(String tenant, RetainedReminderUpdate update) {
        return inTenant(tenant, () -> reminders.publish(update));
    }

    private String tenant(String alias) {
        try (var scope = TenantContext.system("retained reminder test setup")) {
            var tenant = new Tenant();
            tenant.setAlias(alias);
            tenant.setTitle(alias);
            tenant.setEnabled(true);
            EntityLifecycle.prepareInsert(tenant, Instant.now());
            tenants.insert(tenant);
            return tenant.getId();
        }
    }

    private String account(String tenant, String username, boolean enabled) {
        return inTenant(tenant, () -> {
            var user = new UserAccount();
            user.setUsername(username);
            user.setTitle(username);
            user.setEnabled(enabled);
            EntityLifecycle.prepareInsert(user, Instant.now());
            accounts.insert(user);
            return user.getId();
        });
    }

    private String token(String tenant, String id) {
        return "Bearer " + sessions.loginWithVerifiedIdentity(tenant, id, new AuthenticationMethod("test"),
                id, null, null).token();
    }

    private void count(String token, int expected) throws Exception {
        mvc.perform(get(PATH + "/count").header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.count").value(expected));
    }

    private org.springframework.test.web.servlet.ResultActions response(String token, String id, String action, int revision)
            throws Exception {
        return mvc.perform(post(PATH + "/{id}/" + action, id).header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"revision\":" + revision + "}"));
    }

    private static <T> T inTenant(String tenant, Supplier<T> work) {
        try (var scope = TenantContext.use(tenant)) {
            return work.get();
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class Application {}
}
