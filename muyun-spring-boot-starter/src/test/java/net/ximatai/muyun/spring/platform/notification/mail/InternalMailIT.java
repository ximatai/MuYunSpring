package net.ximatai.muyun.spring.platform.notification.mail;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.spring.ability.action.BusinessException;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.model.EntityLifecycle;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.tenant.Tenant;
import net.ximatai.muyun.spring.iam.tenant.TenantDao;
import net.ximatai.muyun.spring.iam.tenant.TenantService;
import net.ximatai.muyun.spring.iam.user.PasswordHashingService;
import net.ximatai.muyun.spring.iam.user.PasswordStatus;
import net.ximatai.muyun.spring.iam.user.UserAccount;
import net.ximatai.muyun.spring.iam.user.UserAccountDao;
import net.ximatai.muyun.spring.platform.attachment.FileTransferAccess;
import net.ximatai.muyun.spring.platform.attachment.FileTransferClient;
import net.ximatai.muyun.spring.platform.attachment.FileTransferFileMetadata;
import net.ximatai.muyun.spring.platform.attachment.FileTransferOperation;
import net.ximatai.muyun.spring.platform.attachment.FileTransferUploadFacts;
import net.ximatai.muyun.spring.platform.attachment.FileReferenceUploadService;
import net.ximatai.muyun.spring.platform.attachment.FileReferenceUploadRequest;
import net.ximatai.muyun.spring.platform.attachment.FileReferenceUploadFile;
import net.ximatai.muyun.spring.platform.attachment.FileReferenceUploadIntent;
import net.ximatai.muyun.spring.platform.attachment.FileReferenceBindingService;
import net.ximatai.muyun.spring.platform.notification.BusinessNotification;
import net.ximatai.muyun.spring.platform.notification.BusinessNotificationDelivery;
import net.ximatai.muyun.spring.platform.notification.BusinessNotificationRecipients;
import net.ximatai.muyun.spring.platform.notification.NotificationSectionChanged;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import static net.ximatai.muyun.spring.platform.notification.mail.InternalMailViews.Box.INBOX;
import static net.ximatai.muyun.spring.platform.notification.mail.InternalMailViews.Box.SENT;
import static net.ximatai.muyun.spring.platform.notification.mail.InternalMailViews.ReceiptMode.ACKNOWLEDGMENT;
import static net.ximatai.muyun.spring.platform.notification.mail.InternalMailViews.ReceiptMode.NONE;
import static net.ximatai.muyun.spring.platform.notification.mail.InternalMailViews.ReceiptMode.READ;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@AutoConfigureMockMvc
@SpringBootTest(classes = InternalMailIT.Application.class, properties = {
        "muyun.database.repository-schema-mode=ENSURE", "muyun.runtime.mode=development",
        "spring.http.converters.preferred-json-mapper=jackson2",
        "muyun.i18n.enabled-languages=zh-CN,en,fr",
        "muyun.initial-admin.initial-password=MailIntegration!123"
})
class InternalMailIT {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
    private static final String PATH = "/" + InternalMailModule.ALIAS;
    private static final String PASSWORD = "MailIntegration!123";
    private static final PageRequest FIRST = PageRequest.of(1, 20);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired InternalMailService mail;
    @Autowired PlatformTransactionManager transactions;
    @Autowired TenantDao tenants;
    @Autowired TenantService tenantService;
    @Autowired UserAccountDao users;
    @Autowired PasswordHashingService hashing;
    @Autowired Changes changes;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MailTestClock clock;
    @Autowired FileReferenceUploadService uploads;
    @MockitoBean BusinessNotificationDelivery notificationDelivery;
    @MockitoBean FileTransferClient files;

    private static final byte[] IMAGE_BYTES = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aC1sAAAAASUVORK5CYII=");
    private static final String IMAGE_FORMAT = "rich-text-v2";

    String tenant;
    CurrentUser sender;
    CurrentUser reader;
    CurrentUser outsider;

    @BeforeEach
    void prepare() {
        clock.now.set(Instant.now());
        tenant = createTenant();
        sender = account(tenant, "sender", true, true);
        reader = account(tenant, "reader", true, true);
        outsider = account(createTenant(), "outsider", true, true);
        changes.events.clear();
    }

    @Test
    void httpCountAndListRequireLoginAndEnforceRecordMembership() throws Exception {
        try (var scope = TenantContext.system("provision internal mail test tenant");
             var actor = CurrentUserContext.use(CurrentUser.systemUser("mail-it", "Mail IT"))) {
            tenantService.provisionTenant(tenant);
        }
        var senderToken = login(sender);
        var readerToken = login(reader);
        var outsiderToken = login(outsider);
        var tenantNonparticipant = login(account(tenant, "nonparticipant", true, true));
        mvc.perform(get(PATH + "/count")).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH + "/preview")).andExpect(status().isUnauthorized());
        mvc.perform(post(PATH + "/inbox/page")).andExpect(status().isUnauthorized());
        var menus = mvc.perform(get("/platform.menu/mine").header("Authorization", senderToken)
                        .header("Accept-Language", "en"))
                .andExpect(status().isOk()).andReturn();
        assertThat(menus.getResponse().getContentAsString()).contains(InternalMailModule.ROUTE, "Internal mail");

        mvc.perform(post(PATH + "/recipients/query").header("Authorization", senderToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"keyword\":\"reader\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.records[0].id").value(reader.userId()));
        mvc.perform(post(PATH + "/recipients/query").header("Authorization", senderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of("ids", List.of(outsider.userId())))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.records").isEmpty());

        String request = json.writeValueAsString(new InternalMailService.SendRequest("合同", "待核对正文",
                direct(List.of(reader.userId())), READ, true));
        var response = mvc.perform(post(PATH).header("Authorization", senderToken)
                        .contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isCreated()).andReturn();
        String id = json.readTree(response.getResponse().getContentAsString()).get("id").asText();

        mvc.perform(get(PATH + "/count").header("Authorization", readerToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.count").value(1));
        mvc.perform(get(PATH + "/preview").header("Authorization", readerToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.records[0].box").value("INBOX"))
                .andExpect(jsonPath("$.records[0].body").doesNotExist());
        mvc.perform(post(PATH + "/inbox/page").header("Authorization", readerToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.records[0].subject").value("合同"))
                .andExpect(jsonPath("$.records[0].unread").value(true))
                .andExpect(jsonPath("$.records[0].body").doesNotExist());
        mvc.perform(get(PATH + "/count").header("Authorization", outsiderToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.count").value(0));
        for (String unauthorized : List.of(outsiderToken, tenantNonparticipant, senderToken)) {
            mvc.perform(post(PATH + "/inbox/{id}/open", id).header("Authorization", unauthorized))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(post(PATH + "/sent/{id}/recall", id).header("Authorization", readerToken))
                .andExpect(status().isForbidden());
        var opened = mvc.perform(post(PATH + "/inbox/{id}/open", id).header("Authorization", readerToken))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.message.body").value("待核对正文")).andReturn();
        var responseBody = json.readTree(opened.getResponse().getContentAsString());
        assertThat(Instant.parse(responseBody.at("/message/receipts/0/readAt").asText())).isNotNull();
        mvc.perform(get(PATH + "/count").header("Authorization", readerToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.count").value(0));
        mvc.perform(post(PATH + "/inbox/{id}/replies", id).header("Authorization", readerToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"收到\"}"))
                .andExpect(status().isCreated());
        mvc.perform(get(PATH + "/preview").header("Authorization", senderToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.records[0].id").value(id))
                .andExpect(jsonPath("$.records[0].box").value("SENT"));
        mvc.perform(delete(PATH + "/inbox/{id}", id).header("Authorization", readerToken))
                .andExpect(status().isNoContent());
        mvc.perform(post(PATH + "/sent/{id}/open", id).header("Authorization", senderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message.receipts[0].readAt").isNotEmpty());
    }

    @Test
    void httpKeepsReadAndAcknowledgmentTimesIndependentAndReplaysCreatedIdentities() throws Exception {
        var senderToken = login(sender);
        var readerToken = login(reader);
        var other = account(tenant, "another-reader", true, false);
        String sendKey = UUID.randomUUID().toString();
        var request = new InternalMailService.SendRequest("签收提醒", "请阅读后签收",
                direct(List.of(reader.userId(), other.userId())), ACKNOWLEDGMENT, true, sendKey);
        String id = postCreated(PATH, senderToken, request);
        assertThat(postCreated(PATH, senderToken, request)).isEqualTo(id);
        mvc.perform(post(PATH).header("Authorization", senderToken).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new InternalMailService.SendRequest("签收提醒", "修改正文",
                                request.recipients(), ACKNOWLEDGMENT, true, sendKey))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(
                        "platform.internal-mail.delivery-request-conflict"));

        var senderReceipts = httpMessage(senderToken, "sent", id).path("receipts");
        assertThat(senderReceipts).allSatisfy(receipt -> {
            assertThat(receipt.path("readAt").isNull()).isTrue();
            assertThat(receipt.path("acknowledgedAt").isNull()).isTrue();
        });
        var recipient = httpMessage(readerToken, "inbox", id).path("receipts").findValuesAsText("id");
        assertThat(recipient).containsExactlyInAnyOrder(reader.userId(), other.userId());
        var before = receiptFor(httpMessage(senderToken, "sent", id), reader.userId());
        Instant readAt = Instant.parse(before.path("readAt").asText());
        assertThat(before.path("acknowledgedAt").isNull()).isTrue();
        assertThat(receiptFor(httpMessage(senderToken, "sent", id), other.userId()).path("readAt").isNull()).isTrue();

        Instant acknowledgmentTime = readAt.plusSeconds(1).plusNanos(789);
        clock.now.set(acknowledgmentTime);
        mvc.perform(post(PATH + "/inbox/{id}/acknowledge", id).header("Authorization", readerToken))
                .andExpect(status().isNoContent());
        var after = receiptFor(httpMessage(senderToken, "sent", id), reader.userId());
        assertThat(Instant.parse(after.path("readAt").asText())).isEqualTo(readAt);
        assertThat(Instant.parse(after.path("acknowledgedAt").asText())).isEqualTo(readAt.plusSeconds(1));

        String replyKey = UUID.randomUUID().toString();
        var reply = Map.of("body", "已处理", "requestId", replyKey);
        String replies = PATH + "/inbox/" + id + "/replies";
        String replyId = postCreated(replies, readerToken, reply);
        assertThat(postCreated(replies, readerToken, reply)).isEqualTo(replyId);
        mvc.perform(post(replies).header("Authorization", readerToken).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("body", "另一段正文", "requestId", replyKey))))
                .andExpect(status().isConflict());
        assertThat(httpMessage(senderToken, "sent", id).path("replies")).singleElement()
                .satisfies(item -> assertThat(item.path("id").asText()).isEqualTo(replyId));

        String plainId = postCreated(PATH, senderToken, new InternalMailService.SendRequest("普通信", "正文",
                direct(List.of(reader.userId())), NONE, false));
        var plainReceipt = receiptFor(httpMessage(readerToken, "inbox", plainId), reader.userId());
        assertThat(plainReceipt.path("readAt").isNull()).isTrue();
        assertThat(plainReceipt.path("acknowledgedAt").isNull()).isTrue();
    }

    @Test
    void mailImageHttpRequiresFirstReadAndCurrentReference() throws Exception {
        String senderToken = login(sender);
        String readerToken = login(reader);
        String nonrecipientToken = login(account(tenant, "nonrecipient", true, true));
        String outsiderToken = login(outsider);
        String draft = UUID.randomUUID().toString();
        String image = uploadImage(senderToken, draft);
        String id = sendWithImages(senderToken, draft, image);

        mvc.perform(get(imagePath("inbox", id, image)).header("Authorization", readerToken))
                .andExpect(status().isForbidden());
        mvc.perform(get(PATH + "/preview").header("Authorization", readerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.records[0].unread").value(true))
                .andExpect(jsonPath("$.records[0].body").doesNotExist());
        for (var token : List.of(nonrecipientToken, outsiderToken)) {
            mvc.perform(get(imagePath("inbox", id, image)).header("Authorization", token))
                    .andExpect(status().isForbidden());
        }
        var opened = mvc.perform(post(PATH + "/inbox/{id}/open", id).queryParam("richTextVersion", "2")
                        .header("Authorization", readerToken)).andExpect(status().isOk()).andReturn();
        var message = json.readTree(opened.getResponse().getContentAsString()).path("message");
        assertThat(message.path("body").asText()).contains(image);
        assertThat(receiptFor(message, reader.userId()).path("readAt").isTextual()).isTrue();
        assertImageReadable(readerToken, "inbox", id, image);
        for (var token : List.of(nonrecipientToken, outsiderToken)) {
            mvc.perform(get(imagePath("inbox", id, image)).header("Authorization", token))
                    .andExpect(status().isForbidden());
        }

        String editableDraft = UUID.randomUUID().toString();
        String removed = uploadImage(senderToken, editableDraft);
        String editable = sendWithImages(senderToken, editableDraft, removed);
        assertImageReadable(senderToken, "sent", editable, removed);
        mvc.perform(patch(PATH + "/sent/{id}", editable).header("Authorization", senderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("subject", "修订", "body", textDocument("不含图片"),
                                "bodyFormat", IMAGE_FORMAT))))
                .andExpect(status().isNoContent());
        mvc.perform(get(imagePath("sent", editable, removed)).header("Authorization", senderToken))
                .andExpect(status().isForbidden());
        httpMessage(readerToken, "inbox", editable);
        mvc.perform(get(imagePath("inbox", editable, removed)).header("Authorization", readerToken))
                .andExpect(status().isForbidden());
        verify(files).delete(removed);
    }

    @Test
    void downgradedClientsCanEchoTheirProjectionWithoutChangingTheRichBodyOrImage() throws Exception {
        String token = login(sender);
        String draft = UUID.randomUUID().toString();
        String image = uploadImage(token, draft);
        String id = sendWithImages(token, draft, image);
        String revision = PATH + "/sent/" + id;
        var stored = mvc.perform(post(revision + "/open").queryParam("richTextVersion", "2")
                        .header("Authorization", token))
                .andExpect(status().isOk()).andReturn();
        String originalBody = json.readTree(stored.getResponse().getContentAsString()).at("/message/body").asText();
        for (String readLanguage : List.of("zh-CN", "en", "fr")) {
            String projection = readLanguage.equals("zh-CN") ? "[图片]" : "[Image]";
            var legacy = mvc.perform(post(revision + "/open").header("Authorization", token)
                            .header("Accept-Language", readLanguage))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.message.body").value(projection))
                    .andExpect(jsonPath("$.message.bodyFormat").doesNotExist())
                    .andReturn();
            String echo = json.readTree(legacy.getResponse().getContentAsString()).at("/message/body").asText();
            String writeLanguage = readLanguage.equals("zh-CN") ? "en" : "zh-CN";
            mvc.perform(patch(revision).header("Authorization", token).header("Accept-Language", writeLanguage)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("subject", readLanguage, "body", echo))))
                    .andExpect(status().isNoContent());
            mvc.perform(post(revision + "/open").queryParam("richText", "true")
                            .header("Authorization", token).header("Accept-Language", readLanguage))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.message.body").value(echo))
                    .andExpect(jsonPath("$.message.bodyFormat").doesNotExist());
            mvc.perform(patch(revision).header("Authorization", token).header("Accept-Language", writeLanguage)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of("subject", "v1 " + readLanguage, "body",
                                    textDocument(echo), "bodyFormat", "rich-text-v1"))))
                    .andExpect(status().isNoContent());
        }
        for (var attemptedBody : List.of(
                Map.of("subject", "丢失", "body", "[Image]!", "bodyFormat", "rich-text-v0"),
                Map.of("subject", "丢失", "body", "[Image]!"),
                Map.of("subject", "丢失", "body", textDocument("[Image]!"), "bodyFormat", "rich-text-v1"),
                Map.of("subject", "丢失", "body", textDocument("[Image]").replace("\"text\":\"[Image]\"",
                        "\"text\":\"[Image]\",\"marks\":[{\"type\":\"bold\"}]"), "bodyFormat", "rich-text-v1"))) {
            mvc.perform(patch(revision).header("Authorization", token).header("Accept-Language", "fr")
                            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(attemptedBody)))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("platform.internal-mail.body-version-required"));
        }
        mvc.perform(patch(revision).header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":\"仅改主题\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(post(revision + "/open").queryParam("richTextVersion", "2").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message.subject").value("仅改主题"))
                .andExpect(jsonPath("$.message.body").value(originalBody))
                .andExpect(jsonPath("$.message.bodyFormat").value(IMAGE_FORMAT));
        assertImageReadable(token, "sent", id, image);
        verify(files, never()).delete(image);
    }

    @Test
    void subjectOnlyRevisionPreservesTheExactLongLegacyPlainText() throws Exception {
        String token = login(sender);
        String body = "正文\r\n".repeat(4096) + "<b>最后一行</b>";
        String id = postCreated(PATH, token, new InternalMailService.SendRequest(
                "原主题", body, direct(List.of(reader.userId())), NONE, true));

        mvc.perform(patch(PATH + "/sent/{id}", id).header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subject\":\"修改后\"}"))
                .andExpect(status().isNoContent());
        for (String version : List.of("0", "2")) {
            mvc.perform(post(PATH + "/sent/{id}/open", id).queryParam("richTextVersion", version)
                            .header("Authorization", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.message.subject").value("修改后"))
                    .andExpect(jsonPath("$.message.body").value(body))
                    .andExpect(jsonPath("$.message.bodyFormat").doesNotExist());
        }
    }

    @Test
    void imageReleaseSurvivesNeitherNestedNorOuterRollback() throws Exception {
        String token = login(sender);
        String draft = UUID.randomUUID().toString();
        String image = uploadImage(token, draft);
        String id = sendWithImages(token, draft, image);
        var outer = new TransactionTemplate(transactions);
        var nested = nestedTransaction();
        as(sender, () -> {
            outer.executeWithoutResult(status -> nested.executeWithoutResult(savepoint -> {
                mail.revise(id, "保存点", textDocument("不含图片"), IMAGE_FORMAT);
                savepoint.setRollbackOnly();
            }));
            return null;
        });
        verify(files, never()).delete(image);
        assertImageReadable(token, "sent", id, image);

        as(sender, () -> {
            outer.executeWithoutResult(status -> {
                mail.revise(id, "回滚", textDocument("不含图片"), IMAGE_FORMAT);
                status.setRollbackOnly();
            });
            return null;
        });
        verify(files, never()).delete(image);
        assertImageReadable(token, "sent", id, image);
    }

    @Test
    void imageReleaseUsesTheFinalCommittedReferenceSetAcrossRevisions() throws Exception {
        String token = login(sender);
        String draft = UUID.randomUUID().toString();
        String kept = uploadImage(token, draft);
        String removed = uploadImage(token, draft);
        String id = sendWithImages(token, draft, kept, removed);

        as(sender, () -> {
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                mail.revise(id, "移除", textDocument("不含图片"), IMAGE_FORMAT);
                mail.revise(id, "恢复", imageDocument(kept, removed), IMAGE_FORMAT);
                mail.revise(id, "保留一张", imageDocument(kept), IMAGE_FORMAT);
                nestedTransaction().executeWithoutResult(savepoint -> {
                    mail.revise(id, "暂时恢复", imageDocument(kept, removed), IMAGE_FORMAT);
                    savepoint.setRollbackOnly();
                });
                verify(files, never()).delete(anyString());
            });
            return null;
        });

        verify(files).delete(removed);
        verify(files, never()).delete(kept);
        assertImageReadable(token, "sent", id, kept);
        mvc.perform(get(imagePath("sent", id, removed)).header("Authorization", token))
                .andExpect(status().isForbidden());
        assertThatThrownBy(() -> as(sender, () -> {
            mail.revise(id, "单独事务不可复用", imageDocument(kept, removed), IMAGE_FORMAT);
            return null;
        })).isInstanceOf(PlatformAccessDeniedException.class);
    }

    @Test
    void attachedImageUsesAuthorizedSnapshotWithoutBlockingAnotherParticipantsReply() throws Exception {
        String author = login(sender);
        String recipient = login(reader);
        String draft = UUID.randomUUID().toString();
        String image = uploadImage(author, draft);
        String id = sendWithImages(author, draft, image);
        httpMessage(recipient, "inbox", id);
        var requested = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        doAnswer(invocation -> {
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            requested.countDown();
            await(resume);
            return new FileTransferClient.Content(imageMetadata(image, false), sender.userId(), tenant, IMAGE_BYTES);
        }).when(files).readContent(eq(image), anyInt());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var reading = executor.submit(() -> {
                assertImageReadable(recipient, "inbox", id, image);
                return null;
            });
            try {
                await(requested);
                var replying = executor.submit(() -> as(sender, () -> mail.reply(id, SENT, "读取过程中回复")));
                assertThat(replying.get(2, TimeUnit.SECONDS)).isNotBlank();
                assertThat(reading.isDone()).isFalse();
            } finally {
                resume.countDown();
            }
            reading.get(10, TimeUnit.SECONDS);
        }
    }

    @Test
    void completedImageStaysBindableAfterTransportCredentialsExpireAndExpiresWithinDraftWindow() throws Exception {
        String token = login(sender);
        String firstDraft = UUID.randomUUID().toString();
        String ready = uploadImage(token, firstDraft);
        String secondDraft = UUID.randomUUID().toString();
        String expires = uploadImage(token, secondDraft);
        clock.now.updateAndGet(time -> time.plus(Duration.ofHours(2)));
        assertThat(as(sender, () -> mail.send(new InternalMailService.SendRequest(
                "仍可提交", imageDocument(ready), direct(List.of(reader.userId())), READ, true, firstDraft, IMAGE_FORMAT))))
                .isNotBlank();

        // Use the service at the window boundary so the test does not depend on HTTP session expiry.
        clock.now.updateAndGet(time -> time.plus(Duration.ofHours(10)));
        assertThatThrownBy(() -> as(sender, () -> mail.send(new InternalMailService.SendRequest(
                "已过期草稿", imageDocument(expires), direct(List.of(reader.userId())), READ, true, secondDraft, IMAGE_FORMAT))))
                .isInstanceOf(PlatformAccessDeniedException.class);
        verify(files, never()).promote(expires);
    }

    @Test
    void stillAcceptsAnExistingCompletedLegacyRegistration() throws Exception {
        String draft = UUID.randomUUID().toString();
        String image = UUID.randomUUID().toString().replace("-", "");
        stubImage(image);
        as(sender, () -> new TransactionTemplate(transactions).execute(status -> {
            var registration = uploads.registerTicket(tenant, new FileReferenceUploadRequest(InternalMailModule.ALIAS,
                    null, "body", Map.of("id", draft), new FileReferenceUploadFile("image.png", "image/png", IMAGE_BYTES.length),
                    FileReferenceUploadIntent.APPEND), new FileTransferAccess(FileTransferOperation.UPLOAD,
                    null, "legacy-" + image, "https://storage.invalid", clock.instant().plusSeconds(60)));
            uploads.bindUploadedFile(InternalMailModule.ALIAS, registration, image);
            return null;
        }));
        assertThat(sendWithImages(login(sender), draft, image)).isNotBlank();
    }

    @Test
    void imageUploadAdmitsVerifiedBytesAtFiveMiBAndRejectsOversizeOrNonImagesBeforeStorage() throws Exception {
        int limit = 5 * 1024 * 1024;
        String token = login(sender);
        String draft = UUID.randomUUID().toString();
        for (byte[] invalid : List.of(java.util.Arrays.copyOf(IMAGE_BYTES, limit + 1), "plain text".getBytes(java.nio.charset.StandardCharsets.UTF_8))) {
            mvc.perform(post(PATH + "/rich-text-images").header("Authorization", token)
                            .queryParam("draftId", draft).contentType(MediaType.APPLICATION_OCTET_STREAM).content(invalid))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(files);
        byte[] boundary = java.util.Arrays.copyOf(IMAGE_BYTES, limit);
        String image = UUID.randomUUID().toString().replace("-", "");
        when(files.uploadTemporary(eq("image.png"), eq("image/png"), aryEq(boundary))).thenReturn(image);
        mvc.perform(post(PATH + "/rich-text-images").header("Authorization", token)
                        .queryParam("draftId", draft).contentType(MediaType.APPLICATION_OCTET_STREAM).content(boundary))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(image));
    }

    @Test
    void nestedPromotionRollbackAuditsOrphanEvenThoughOuterTransactionCommits() throws Exception {
        String token = login(sender);
        String draft = UUID.randomUUID().toString();
        String image = uploadImage(token, draft);
        var logger = (Logger) LoggerFactory.getLogger(FileReferenceBindingService.class);
        var audit = new ListAppender<ILoggingEvent>();
        audit.start();
        logger.addAppender(audit);
        var mailId = new AtomicReference<String>();
        try {
            as(sender, () -> new TransactionTemplate(transactions).execute(status -> {
                nestedTransaction().executeWithoutResult(savepoint -> {
                    mailId.set(mail.send(new InternalMailService.SendRequest(
                            "保存点中的发送", imageDocument(image), direct(List.of(reader.userId())), READ, true, draft, IMAGE_FORMAT)));
                    savepoint.setRollbackOnly();
                });
                assertThat(audit.list).isEmpty();
                return null;
            }));
            assertThat(audit.list).singleElement().satisfies(event -> {
                assertThat(event.getFormattedMessage()).contains(
                        "File reference was promoted but record save did not complete",
                        "tenantId=" + tenant, "moduleAlias=" + InternalMailModule.ALIAS,
                        "recordId=" + mailId.get(), "fieldName=body", "fileId=" + image,
                        "savepointRolledBack=true", "transactionStatus=0");
            });
        } finally {
            logger.detachAppender(audit);
            audit.stop();
        }
        verify(files).promote(image);
        mvc.perform(get(imagePath("sent", mailId.get(), image)).header("Authorization", token))
                .andExpect(status().isForbidden());
    }

    private TransactionTemplate nestedTransaction() {
        var nested = new TransactionTemplate(transactions);
        nested.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
        return nested;
    }

    private String uploadImage(String token, String draft) throws Exception {
        String image = UUID.randomUUID().toString().replace("-", "");
        stubImage(image);
        when(files.uploadTemporary(eq("image.png"), eq("image/png"), aryEq(IMAGE_BYTES))).thenReturn(image);
        var result = mvc.perform(post(PATH + "/rich-text-images").header("Authorization", token)
                        .queryParam("draftId", draft).contentType(MediaType.APPLICATION_OCTET_STREAM).content(IMAGE_BYTES))
                .andExpect(status().isOk()).andReturn();
        assertThat(json.readTree(result.getResponse().getContentAsString()).path("id").asText()).isEqualTo(image);
        return image;
    }

    private void stubImage(String image) {
        var temporary = new AtomicBoolean(true);
        var deleted = new AtomicBoolean(false);
        when(files.readUploadFacts(image)).thenAnswer(invocation ->
                new FileTransferUploadFacts(imageMetadata(image, temporary.get()), sender.userId(), tenant));
        when(files.readMetadata(image)).thenAnswer(invocation -> imageMetadata(image, temporary.get()));
        when(files.promote(image)).thenAnswer(invocation -> {
            temporary.set(false);
            return imageMetadata(image, false);
        });
        doAnswer(invocation -> {
            deleted.set(true);
            return null;
        }).when(files).delete(image);
        when(files.readContent(eq(image), anyInt())).thenAnswer(invocation -> {
            if (deleted.get()) throw new IllegalStateException("Image is deleted");
            return new FileTransferClient.Content(imageMetadata(image, temporary.get()), sender.userId(), tenant, IMAGE_BYTES);
        });
    }

    private String sendWithImages(String token, String draft, String... images) throws Exception {
        return postCreated(PATH, token, new InternalMailService.SendRequest("交接图", imageDocument(images),
                direct(List.of(reader.userId())), READ, true, draft, IMAGE_FORMAT));
    }

    private static String imageDocument(String... images) {
        var paragraph = java.util.Arrays.stream(images)
                .map(id -> "{\"type\":\"inlineImage\",\"attrs\":{\"fileId\":\"" + id + "\"}}")
                .collect(java.util.stream.Collectors.joining(","));
        return "{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\",\"content\":[" + paragraph + "]}]}";
    }

    private static String textDocument(String text) {
        return """
                {"type":"doc","content":[{"type":"paragraph","content":[{"type":"text","text":%s}]}]}
                """.formatted(com.fasterxml.jackson.databind.node.TextNode.valueOf(text));
    }

    private static FileTransferFileMetadata imageMetadata(String id, boolean temporary) {
        return new FileTransferFileMetadata(id, "chart.png", "png", "image/png", IMAGE_BYTES.length,
                null, "READY", temporary, Instant.now(), null, null);
    }

    private void assertImageReadable(String token, String box, String id, String image) throws Exception {
        mvc.perform(get(imagePath(box, id, image)).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().bytes(IMAGE_BYTES));
    }

    private static String imagePath(String box, String id, String image) {
        return PATH + "/" + box + "/" + id + "/rich-text-images/" + image;
    }

    @Test
    void richMailPreservesFormatAcrossOpeningRevisionRepliesAndRetries() throws Exception {
        var senderToken = login(sender);
        var readerToken = login(reader);
        String key = UUID.randomUUID().toString();
        var recipients = direct(List.of(reader.userId()));
        String document = """
                {"type":"doc","content":[{"type":"paragraph","content":[
                  {"text":"检查设备","type":"text","marks":[{"type":"italic"},{"type":"bold"}]}]}]}
                """;
        String canonical = """
                {"type":"doc","content":[{"type":"paragraph","content":[{"type":"text","text":"检查设备","marks":[{"type":"bold"},{"type":"italic"}]}]}]}""";
        var request = new InternalMailService.SendRequest("交接记录", document, recipients, READ, true, key, "rich-text-v1");
        String id = postCreated(PATH, senderToken, request);
        String repeatedId = postCreated(PATH, senderToken, new InternalMailService.SendRequest(
                "交接记录", canonical, recipients, READ, true, key, "rich-text-v1"));
        assertThat(repeatedId).isEqualTo(id);
        mvc.perform(post(PATH).header("Authorization", senderToken).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new InternalMailService.SendRequest(
                                "交接记录", canonical, recipients, READ, true, key))))
                .andExpect(status().isConflict());

        var sent = httpRichMessage(senderToken, "sent", id);
        assertThat(sent.path("body").asText()).isEqualTo(canonical);
        assertThat(sent.path("bodyFormat").asText()).isEqualTo("rich-text-v1");
        mvc.perform(get(PATH + "/preview").header("Authorization", readerToken)).andExpect(status().isOk())
                .andExpect(jsonPath("$.records[0].subject").value("交接记录"))
                .andExpect(jsonPath("$.records[0].body").doesNotExist())
                .andExpect(jsonPath("$.records[0].bodyFormat").doesNotExist());
        var revision = PATH + "/sent/" + id;
        mvc.perform(patch(revision).header("Authorization", senderToken).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("subject", "纯文本", "body", "<b>请检查</b>"))))
                .andExpect(status().isNoContent());
        var plain = httpRichMessage(senderToken, "sent", id);
        assertThat(plain.path("body").asText()).isEqualTo("<b>请检查</b>");
        assertThat(plain.path("bodyFormat").isMissingNode()).isTrue();
        mvc.perform(patch(revision).header("Authorization", senderToken).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("subject", "交接记录", "body", document,
                                "bodyFormat", "rich-text-v1"))))
                .andExpect(status().isNoContent());

        Instant expectedReadAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        clock.now.set(expectedReadAt.plusNanos(201));
        var oldReader = httpMessage(readerToken, "inbox", id);
        assertThat(oldReader.path("body").asText()).isEqualTo("检查设备");
        assertThat(oldReader.path("bodyFormat").isMissingNode()).isTrue();
        var richReader = httpRichMessage(readerToken, "inbox", id);
        assertThat(richReader.path("body").asText()).isEqualTo(canonical);
        assertThat(receiptFor(richReader, reader.userId()).path("readAt"))
                .isEqualTo(receiptFor(oldReader, reader.userId()).path("readAt"));
        assertThat(receiptFor(richReader, reader.userId()).path("readAt").asText())
                .isEqualTo(expectedReadAt.toString());
        mvc.perform(patch(revision).header("Authorization", senderToken).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("subject", "更新", "body", "修订"))))
                .andExpect(status().isUnprocessableContent());
        String replyPath = PATH + "/inbox/" + id + "/replies";
        String replyKey = UUID.randomUUID().toString();
        String reply = postCreated(replyPath, readerToken, Map.of("body", document, "bodyFormat", "rich-text-v1",
                "requestId", replyKey));
        assertThat(postCreated(replyPath, readerToken, Map.of("body", canonical, "bodyFormat", "rich-text-v1",
                "requestId", replyKey))).isEqualTo(reply);
        mvc.perform(post(replyPath).header("Authorization", readerToken).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("body", canonical, "requestId", replyKey))))
                .andExpect(status().isConflict());
        postCreated(replyPath, readerToken, Map.of("body", "<b>普通回复</b>"));
        var replies = httpRichMessage(senderToken, "sent", id).path("replies");
        assertThat(replies).hasSize(2);
        assertThat(replies.get(0).path("bodyFormat").asText()).isEqualTo("rich-text-v1");
        assertThat(replies.get(0).path("body").asText()).isEqualTo(canonical);
        assertThat(replies.get(1).path("bodyFormat").isMissingNode()).isTrue();
        assertThat(replies.get(1).path("body").asText()).isEqualTo("<b>普通回复</b>");
        var oldReplies = httpMessage(senderToken, "sent", id).path("replies");
        assertThat(oldReplies.get(0).path("body").asText()).isEqualTo("检查设备");
        assertThat(oldReplies.get(0).path("bodyFormat").isMissingNode()).isTrue();
    }

    @Test
    void invalidRichContentNeverCreatesDeliveryOrReceipt() throws Exception {
        var token = login(sender);
        var key = UUID.randomUUID().toString();
        var recipients = direct(List.of(reader.userId()));
        for (String document : List.of("""
                {"type":"doc","content":[{"type":"paragraph","content":[
                  {"type":"text","text":"内容","marks":[{"type":"link","attrs":{"href":"https://example.org"}}]}]}]}
                """, """
                {"type":"doc","content":[{"type":"paragraph"}]}""")) {
            mvc.perform(post(PATH).header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(new InternalMailService.SendRequest(
                                    "交接记录", document, recipients, READ, true, key, "rich-text-v1"))))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("platform.internal-mail.invalid-rich-body"));
        }
        assertThat(as(reader, mail::unreadCount)).isZero();
        String id = postCreated(PATH, token, new InternalMailService.SendRequest(
                "交接记录", "正常发信", recipients, READ, true, key));
        assertThat(httpMessage(token, "sent", id).path("body").asText()).isEqualTo("正常发信");
    }

    @Test
    void concurrentDeliveryRetriesShareOneFactAndIsolateAccountAndTenant() throws Exception {
        var other = account(tenant, "another-sender", true, false);
        String sendKey = UUID.randomUUID().toString();
        var send = new InternalMailService.SendRequest("并发邮件", "正文", direct(List.of(reader.userId())),
                READ, true, sendKey);
        var sent = orderedRace(sender, () -> mail.send(send), sender, () -> mail.send(send));
        assertThat(sent.first()).isEqualTo(sent.second());
        assertThat(as(sender, () -> mail.list(SENT, FIRST)).getRecords())
                .extracting(InternalMailViews.Summary::id).containsExactly(sent.first());
        assertThat(changes.events).hasSize(1);
        assertArrival(tenant, sent.first(), "mail", reader.userId());

        String independent = as(other, () -> mail.send(send));
        assertThat(independent).isNotEqualTo(sent.first());
        // Account IDs are globally unique in IAM. Reuse the actor id in a trusted test context to isolate the tenant dimension.
        var sameActorOtherTenant = CurrentUser.tenantUser(sender.userId(), sender.username(), outsider.tenantId());
        String otherTenant = as(sameActorOtherTenant, () -> mail.send(new InternalMailService.SendRequest(
                "另一租户邮件", "正文", direct(List.of(outsider.userId())), READ, true, sendKey)));
        assertThat(otherTenant).isNotEqualTo(sent.first()).isNotEqualTo(independent);
        assertThat(as(outsider, mail::preview)).extracting(InternalMailViews.Summary::id).containsExactly(otherTenant);
        assertThat(as(reader, mail::preview)).extracting(InternalMailViews.Summary::id)
                .containsExactlyInAnyOrder(sent.first(), independent);

        as(reader, () -> mail.open(sent.first(), INBOX));
        changes.events.clear();
        String replyKey = UUID.randomUUID().toString();
        var replies = orderedRace(reader, () -> mail.reply(sent.first(), INBOX, "确认收到", replyKey),
                reader, () -> mail.reply(sent.first(), INBOX, "确认收到", replyKey));
        assertThat(replies.first()).isEqualTo(replies.second());
        assertThat(changes.events).hasSize(1);
        assertArrival(tenant, replies.first(), "mail-reply", sender.userId());
        String senderReply = as(sender, () -> mail.reply(sent.first(), SENT, "另一账号", replyKey));
        assertThat(senderReply).isNotEqualTo(replies.first());
        assertThat(as(sender, () -> mail.open(sent.first(), SENT)).message().replies())
                .extracting(InternalMailViews.Reply::id).containsExactly(replies.first(), senderReply);
        assertThatThrownBy(() -> as(sender, () -> mail.reply(sent.first(), SENT, "混用原发信请求标识", sendKey)))
                .isInstanceOfSatisfying(PlatformException.class, failure -> assertThat(failure.httpStatus()).isEqualTo(409));
    }

    private void assertArrival(String targetTenant, String id, String code, String... users) {
        var deliveries = org.mockito.Mockito.mockingDetails(notificationDelivery).getInvocations().stream()
                .filter(call -> call.getMethod().getName().equals("deliverInTenant"))
                .filter(call -> targetTenant.equals(call.getArgument(0)))
                .map(call -> call.<BusinessNotification>getArgument(1))
                .filter(notice -> notice.id().equals(InternalMailModule.ALIAS + ":" + id))
                .toList();
        assertThat(deliveries).singleElement().satisfies(notice -> {
            assertThat(notice.code()).isEqualTo("platform.notification.arrival." + code);
            assertThat(notice.sectionKey()).isEqualTo(InternalMailModule.ALIAS);
            assertThat(notice.recipients().userIds()).containsExactlyInAnyOrder(users);
            assertThat(notice.content()).doesNotContain("正文", "确认收到");
        });
    }

    private String postCreated(String path, String token, Object payload) throws Exception {
        var result = mvc.perform(post(path).header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(payload)))
                .andExpect(status().isCreated()).andReturn();
        return json.readTree(result.getResponse().getContentAsString()).path("id").asText();
    }

    private JsonNode httpMessage(String token, String box, String id) throws Exception {
        var result = mvc.perform(post(PATH + "/" + box + "/{id}/open", id).header("Authorization", token))
                .andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsString()).path("message");
    }

    private JsonNode httpRichMessage(String token, String box, String id) throws Exception {
        var result = mvc.perform(post(PATH + "/" + box + "/{id}/open", id).queryParam("richText", "true")
                        .header("Authorization", token)).andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsString()).path("message");
    }

    private static JsonNode receiptFor(JsonNode message, String userId) {
        for (var receipt : message.path("receipts")) {
            if (userId.equals(receipt.at("/recipient/id").asText())) return receipt;
        }
        throw new AssertionError("Missing receipt for " + userId);
    }

    @Test
    void storesOneThreadAndTenDeduplicatedOfflineRecipientsAndPublishesOnlyAfterCommit() {
        var offline = IntStream.range(0, 8).mapToObj(i -> account(tenant, "offline-" + i, true, false)).toList();
        var expected = new ArrayList<>(offline);
        expected.add(reader);
        account(tenant, "disabled", false, false);
        for (var rejected : List.of(
                new BusinessNotificationRecipients(true, null, null, null, null, null),
                new BusinessNotificationRecipients(false, List.of(outsider.tenantId()), null, null, null, null))) {
            assertThatThrownBy(() -> as(sender, () -> mail.send(new InternalMailService.SendRequest(
                    "越界", "正文", rejected, NONE, false)))).isInstanceOf(PlatformAccessDeniedException.class);
        }
        // Sender and reader are both selected directly and by tenant. Sender remains a real recipient for self-mail.
        var selector = new BusinessNotificationRecipients(false, List.of(tenant), null, null, null,
                List.of(reader.userId(), reader.userId()));
        var tx = new TransactionTemplate(transactions);
        String requestId = UUID.randomUUID().toString();
        String rolledBack = as(sender, () -> tx.execute(status -> {
            String id = mail.send(new InternalMailService.SendRequest("回滚", "正文", selector,
                    ACKNOWLEDGMENT, true, requestId));
            assertThat(changes.events).isEmpty();
            status.setRollbackOnly();
            return id;
        }));
        assertThat(changes.events).isEmpty();
        org.mockito.Mockito.verifyNoInteractions(notificationDelivery);
        assertThat(as(sender, () -> mail.list(SENT, FIRST)).getRecords()).isEmpty();
        assertThat(as(reader, mail::unreadCount)).isZero();
        assertThatThrownBy(() -> as(reader, () -> mail.open(rolledBack, INBOX)))
                .isInstanceOf(PlatformAccessDeniedException.class);

        String id = as(sender, () -> mail.send(new InternalMailService.SendRequest("通知", "正文", selector,
                ACKNOWLEDGMENT, true, requestId)));
        assertThat(as(sender, () -> mail.list(SENT, FIRST)).getRecords())
                .extracting(InternalMailViews.Summary::id).containsExactly(id);
        for (CurrentUser recipient : expected) {
            assertThat(as(recipient, mail::unreadCount)).isEqualTo(1);
            assertThat(as(recipient, () -> mail.list(INBOX, FIRST)).getRecords())
                    .extracting(InternalMailViews.Summary::id).containsExactly(id);
        }
        assertThat(changes.events).singleElement().satisfies(event -> {
            assertThat(event.sectionKey()).isEqualTo(InternalMailModule.ALIAS);
            assertThat(event.tenantId()).isEqualTo(tenant);
            var ids = new ArrayList<>(expected.stream().map(CurrentUser::userId).toList());
            ids.add(sender.userId());
            assertThat(event.userIds()).containsExactlyInAnyOrderElementsOf(ids);
        });
        assertThat(as(sender, () -> mail.open(id, SENT)).message().mayReviseOrRecall()).isTrue();
        assertThat(as(sender, mail::unreadCount)).isEqualTo(1);
        assertThat(as(reader, () -> mail.open(id, INBOX)).message().receipts())
                .extracting(receipt -> receipt.recipient().id()).doesNotHaveDuplicates().hasSize(10);
    }

    @Test
    void readingSigningRepliesAndPersonalRemovalKeepIndependentFacts() {
        var other = account(tenant, "other", true, false);
        String id = as(sender, () -> send(ACKNOWLEDGMENT, true, reader, other));
        as(sender, () -> mail.open(id, SENT));
        as(other, () -> mail.open(id, INBOX));
        assertThat(as(other, mail::unreadCount)).isZero();
        assertThatThrownBy(() -> as(reader, () -> { mail.acknowledge(id); return null; }))
                .isInstanceOf(BusinessException.class);
        as(reader, () -> {
            var detail = mail.open(id, INBOX).message();
            assertThat(detail.mayAcknowledge()).isTrue();
            assertThat(detail.receipts()).allSatisfy(receipt -> assertThat(receipt.acknowledgedAt()).isNull());
            mail.acknowledge(id);
            mail.reply(id, INBOX, "已核对");
            mail.remove(id, INBOX);
            return null;
        });
        assertThat(as(reader, mail::unreadCount)).isZero();
        assertThat(as(reader, () -> mail.list(INBOX, FIRST)).getRecords()).isEmpty();
        assertThatThrownBy(() -> as(reader, () -> mail.open(id, INBOX)))
                .isInstanceOf(PlatformAccessDeniedException.class);

        assertThat(as(sender, mail::unreadCount)).isEqualTo(1);
        assertThat(as(other, mail::unreadCount)).isEqualTo(1);
        var sent = as(sender, () -> mail.open(id, SENT)).message();
        assertThat(sent.replies()).extracting(InternalMailViews.Reply::body).containsExactly("已核对");
        assertThat(sent.receipts()).hasSize(2).anySatisfy(receipt -> {
            assertThat(receipt.recipient().id()).isEqualTo(reader.userId());
            assertThat(receipt.acknowledgedAt()).isNotNull();
        }).anySatisfy(receipt -> {
            assertThat(receipt.recipient().id()).isEqualTo(other.userId());
            assertThat(receipt.acknowledgedAt()).isNull();
        });
        assertThat(as(sender, mail::unreadCount)).isZero();
        assertThat(as(other, () -> mail.open(id, INBOX)).message().replies()).hasSize(1);
        assertThat(as(other, mail::unreadCount)).isZero();
        assertThatThrownBy(() -> as(sender, () -> { mail.remove(id, SENT); return null; }))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> as(sender, () -> { mail.revise(id, "改", "新正文"); return null; }))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void readSignReviseAndRecallRefreshTheSectionWithoutAnotherArrival() {
        String toRead = as(sender, () -> send(ACKNOWLEDGMENT, true, reader));
        String toRecall = as(sender, () -> send(NONE, false, reader));
        org.mockito.Mockito.clearInvocations(notificationDelivery);
        changes.events.clear();

        as(reader, () -> mail.open(toRead, INBOX));
        as(reader, () -> { mail.acknowledge(toRead); return null; });
        as(sender, () -> { mail.revise(toRecall, "普通修订", "正文"); return null; });
        as(sender, () -> { mail.recall(toRecall); return null; });

        org.mockito.Mockito.verifyNoInteractions(notificationDelivery);
        assertThat(changes.events).isNotEmpty();
    }

    @Test
    void unreadRemovalDoesNotReadOrSignAndRecallKeepsOtherRecipientsOwnState() {
        var other = account(tenant, "other", true, false);
        String id = as(sender, () -> send(ACKNOWLEDGMENT, false, reader, other));
        as(reader, () -> { mail.remove(id, INBOX); return null; });
        as(sender, () -> {
            assertThat(mail.open(id, SENT).message()).satisfies(message -> {
                assertThat(message.mayReviseOrRecall()).isTrue();
                assertThat(message.mayReply()).isFalse();
                assertThat(message.receipts()).hasSize(2)
                        .allSatisfy(receipt -> {
                            assertThat(receipt.readAt()).isNull();
                            assertThat(receipt.acknowledgedAt()).isNull();
                        });
            });
            mail.revise(id, "修订", "新正文");
            assertThat(mail.open(id, SENT).message().body()).isEqualTo("新正文");
            mail.recall(id);
            mail.remove(id, SENT);
            assertThat(mail.list(SENT, FIRST).getRecords()).isEmpty();
            return null;
        });
        assertThat(as(other, mail::unreadCount)).isZero();
        assertThat(as(other, () -> mail.open(id, INBOX))).satisfies(detail -> {
            assertThat(detail.recalledAt()).isNotNull();
            assertThat(detail.message()).isNull();
        });
    }

    @Test
    void firstReadAndRecallSerializeInBothOrders() throws Exception {
        String readFirst = as(sender, () -> send(NONE, false, reader));
        var seen = orderedRace(reader, () -> mail.open(readFirst, INBOX),
                sender, () -> catchThrowable(() -> mail.recall(readFirst)));
        assertThat(seen.first().message().body()).isEqualTo("正文");
        assertThat(seen.second()).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> as(sender, () -> { mail.remove(readFirst, SENT); return null; }))
                .isInstanceOf(BusinessException.class);

        String recallFirst = as(sender, () -> send(NONE, false, reader));
        var recalled = orderedRace(sender, () -> { mail.recall(recallFirst); return true; },
                reader, () -> mail.open(recallFirst, INBOX));
        assertThat(recalled.second().recalledAt()).isNotNull();
        assertThat(recalled.second().message()).isNull();
    }

    private <T, U> Race<T, U> orderedRace(CurrentUser first, Supplier<T> firstAction,
                                           CurrentUser second, Supplier<U> secondAction) throws Exception {
        var ready = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var attempted = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var holder = executor.submit(() -> as(first, () -> new TransactionTemplate(transactions).execute(tx -> {
                T result = firstAction.get();
                ready.countDown();
                await(release);
                return result;
            })));
            try {
                await(ready);
                var waiter = executor.submit(() -> as(second, () -> {
                    attempted.countDown();
                    return secondAction.get();
                }));
                await(attempted);
                assertThatThrownBy(() -> waiter.get(200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                release.countDown();
                return new Race<>(holder.get(10, TimeUnit.SECONDS), waiter.get(10, TimeUnit.SECONDS));
            } finally {
                release.countDown();
            }
        }
    }

    private String send(InternalMailViews.ReceiptMode mode, boolean replies, CurrentUser... recipients) {
        var ids = List.of(recipients).stream().map(CurrentUser::userId).toList();
        return mail.send(new InternalMailService.SendRequest("主题", "正文", direct(ids), mode, replies));
    }

    private static BusinessNotificationRecipients direct(List<String> ids) {
        return new BusinessNotificationRecipients(false, null, null, null, null, ids);
    }

    private String login(CurrentUser user) throws Exception {
        var response = mvc.perform(post("/iam.auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of(
                                "tenantId", user.tenantId(), "username", user.username(), "password", PASSWORD))))
                .andExpect(status().isOk()).andReturn();
        return "Bearer " + json.readTree(response.getResponse().getContentAsString()).get("token").asText();
    }

    private String createTenant() {
        var row = new Tenant();
        row.setId("m" + UUID.randomUUID().toString().replace("-", "").substring(1));
        row.setTitle(row.getId());
        row.setEnabled(true);
        EntityLifecycle.prepareInsert(row, Instant.now());
        tenants.insert(row);
        return row.getId();
    }

    private CurrentUser account(String tenantId, String username, boolean enabled, boolean password) {
        var row = new UserAccount();
        row.setTenantId(tenantId);
        row.setUsername(username);
        row.setTitle(username);
        row.setEnabled(enabled);
        if (password) row.setPasswordHash(hashing.hash(PASSWORD));
        row.setPasswordStatus(password ? PasswordStatus.NORMAL : PasswordStatus.NONE);
        EntityLifecycle.prepareInsert(row, Instant.now());
        users.insert(row);
        return CurrentUser.tenantUser(row.getId(), username, tenantId);
    }

    private static <T> T as(CurrentUser user, Supplier<T> operation) {
        try (var tenant = TenantContext.use(user.tenantId()); var actor = CurrentUserContext.use(user)) {
            return operation.get();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    private record Race<T, U>(T first, U second) {}

    static class Changes {
        final List<NotificationSectionChanged> events = new CopyOnWriteArrayList<>();

        @EventListener
        void capture(NotificationSectionChanged change) {
            if (InternalMailModule.ALIAS.equals(change.sectionKey())) events.add(change);
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class Application {
        @Bean Changes changes() { return new Changes(); }
        @Bean @Primary MailTestClock mailTestClock() { return new MailTestClock(); }
    }

    private static class MailTestClock extends Clock {
        private final AtomicReference<Instant> now = new AtomicReference<>(Instant.now());

        @Override public Instant instant() { return now.get(); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
    }
}
