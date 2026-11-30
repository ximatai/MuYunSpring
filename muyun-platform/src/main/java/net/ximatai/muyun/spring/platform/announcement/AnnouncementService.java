package net.ximatai.muyun.spring.platform.announcement;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.PageResult;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.ability.BaseDao;
import net.ximatai.muyun.spring.ability.PlatformAbilityRuntime;
import net.ximatai.muyun.spring.common.exception.AuthenticationRequiredException;
import net.ximatai.muyun.spring.common.exception.ErrorScope;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.exception.PlatformErrorCodes;
import net.ximatai.muyun.spring.common.exception.PlatformErrors;
import net.ximatai.muyun.spring.common.i18n.TextReference;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.model.EntityLifecycle;
import net.ximatai.muyun.spring.common.model.standard.StandardEntity;
import net.ximatai.muyun.spring.common.platform.ActionAccessMode;
import net.ximatai.muyun.spring.common.platform.ActionDefaultGrantPolicy;
import net.ximatai.muyun.spring.common.platform.ActionExecutionContext;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicy;
import net.ximatai.muyun.spring.common.platform.ActionExecutionPolicyService;
import net.ximatai.muyun.spring.common.platform.PlatformActionLevel;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.platform.application.PlatformApplication;
import net.ximatai.muyun.spring.platform.module.PlatformStaticModule;
import net.ximatai.muyun.spring.platform.notification.NotificationAudienceDirectory;
import net.ximatai.muyun.spring.platform.notification.NotificationAudienceDirectory.Candidate;
import net.ximatai.muyun.spring.platform.notification.NotificationAudienceDirectory.Dimension;
import net.ximatai.muyun.spring.platform.notification.NotificationAudienceResolver;
import net.ximatai.muyun.spring.platform.notification.BusinessNotificationNavigateAction;
import net.ximatai.muyun.spring.platform.notification.NotificationArrival;
import net.ximatai.muyun.spring.platform.notification.NotificationSectionChanges;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.Collection;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@PlatformStaticModule(application = PlatformApplication.class, alias = AnnouncementService.MODULE_ALIAS,
        title = "公告发布管理", route = AnnouncementService.ROUTE, tenantAccessible = true)
public class AnnouncementService {
    public static final String MODULE_ALIAS = "platform.announcement";
    public static final String ROUTE = "/platform/announcements/manage";
    public static final String MANAGE = "manage";
    public static final String EDIT = "edit";
    public static final String PUBLISH = "publish";
    public static final String WITHDRAW = "withdraw";

    private static final PageRequest FIRST = PageRequest.of(1, 1);
    private static final PageRequest ALL = new PageRequest(0, Integer.MAX_VALUE);

    private final AnnouncementDao announcements;
    private final AnnouncementVersionDao versions;
    private final AnnouncementReceiptDao receipts;
    private final AnnouncementVersionContentDao versionContents;
    private final AnnouncementVisibilityScopeDao visibilityScopes;
    private final AnnouncementBoardQuery boardQuery;
    private final NotificationAudienceResolver audienceResolver;
    private final NotificationAudienceDirectory audienceDirectory;
    private final NotificationSectionChanges sectionChanges;
    private final ActionExecutionPolicyService authorization;
    private final ObjectMapper json;

    AnnouncementService(AnnouncementDao announcements, AnnouncementVersionDao versions, AnnouncementReceiptDao receipts,
                        AnnouncementVersionContentDao versionContents, AnnouncementVisibilityScopeDao visibilityScopes,
                        AnnouncementBoardQuery boardQuery, NotificationAudienceResolver audienceResolver,
                        NotificationAudienceDirectory audienceDirectory,
                        NotificationSectionChanges sectionChanges, ActionExecutionPolicyService authorization, ObjectMapper json) {
        this.announcements = announcements;
        this.versions = versions;
        this.receipts = receipts;
        this.versionContents = versionContents;
        this.visibilityScopes = visibilityScopes;
        this.boardQuery = boardQuery;
        this.audienceResolver = audienceResolver;
        this.audienceDirectory = audienceDirectory;
        this.sectionChanges = sectionChanges;
        this.authorization = authorization;
        this.json = json;
    }

    public ManagementAccess managementAccess() {
        manager(MANAGE);
        return new ManagementAccess(allowed(EDIT), allowed(PUBLISH), allowed(WITHDRAW));
    }

    @Transactional(readOnly = true)
    public PageResult<Candidate> searchAudience(Dimension dimension, String keyword, PageRequest page) {
        Actor actor = manager(EDIT);
        String search = keyword == null ? "" : keyword.strip();
        if (search.length() > 180) throw invalid("audience-size", "The announcement audience exceeds the allowed selection size.");
        return audienceDirectory.search(actor.tenantId(), dimension, search, page);
    }

    @Transactional(readOnly = true)
    public List<Candidate> resolveAudience(Dimension dimension, List<String> ids) {
        Actor actor = manager(EDIT);
        if (ids == null || ids.isEmpty()) return List.of();
        var scope = new AnnouncementAudience(false, null, null, null, ids);
        if (ids.size() > 1000 || scope.exceedsLimits()) {
            throw invalid("audience-size", "The announcement audience exceeds the allowed selection size.");
        }
        return audienceDirectory.resolve(actor.tenantId(), dimension, scope.userIds());
    }

    @Transactional(readOnly = true)
    public PageResult<ManagementItem> managementPage(PageRequest page) {
        Actor actor = manager(MANAGE);
        var result = announcements.pageQuery(actor.owned(), page, Sort.desc("updatedAt"), Sort.asc("id"));
        return PageResult.of(result.getRecords().stream().map(AnnouncementService::managementItem).toList(), result.getTotal(), page);
    }

    @Transactional(readOnly = true)
    public ManagementDetail managementDetail(String id) {
        Actor actor = manager(MANAGE);
        Announcement announcement = announcement(actor, id);
        var history = versions.query(actor.owned().eq("announcementId", id), ALL, Sort.desc("versionNumber"))
                .stream().map(AnnouncementService::summary).toList();
        return new ManagementDetail(managementItem(announcement), content(announcement.getDraftText()), history);
    }

    @Transactional(readOnly = true)
    public VersionDetail versionDetail(String id, String versionId) {
        Actor actor = manager(MANAGE);
        AnnouncementVersion release = version(actor, id, versionId);
        Criteria receiptScope = actor.owned().eq("announcementVersionId", versionId);
        var actorIds = java.util.stream.Stream.of(release.getCreatedBy(), release.getWithdrawnBy())
                .filter(Objects::nonNull).distinct().toList();
        var labels = audienceDirectory.accountLabels(actor.tenantId(), actorIds);
        return new VersionDetail(summary(release), versionContent(actor, release.getId()), release.getCreatedBy(),
                accountLabel(labels, release.getCreatedBy()), release.getSupersededAt(), release.getWithdrawnAt(),
                release.getWithdrawnBy(), accountLabel(labels, release.getWithdrawnBy()), release.getWithdrawalReason(),
                receipts.count(Criteria.copyOf(receiptScope).eq("signatureRequired", true)),
                receipts.count(Criteria.copyOf(receiptScope).isNotNull("signedAt")),
                receipts.count(Criteria.copyOf(receiptScope).isNotNull("readAt")));
    }

    @Transactional(readOnly = true)
    public PageResult<ReceiptView> versionReceipts(String id, String versionId, PageRequest page) {
        Actor actor = manager(MANAGE);
        version(actor, id, versionId);
        var result = receipts.pageQuery(actor.owned().eq("announcementVersionId", versionId), page,
                Sort.desc("signatureRequired"), Sort.asc("userId"));
        var labels = audienceDirectory.accountLabels(actor.tenantId(),
                result.getRecords().stream().map(AnnouncementReceipt::getUserId).distinct().toList());
        return PageResult.of(result.getRecords().stream().map(receipt -> new ReceiptView(receipt.getUserId(),
                accountLabel(labels, receipt.getUserId()), receipt.getSignatureRequired(), receipt.getReadAt(),
                receipt.getSignedAt())).toList(), result.getTotal(), page);
    }

    private static String accountLabel(Map<String, String> labels, String id) {
        return id == null ? null : labels.getOrDefault(id, id);
    }

    @Transactional
    public ManagementItem createDraft(AnnouncementContent input) {
        manager(EDIT);
        var announcement = new Announcement();
        applyDraft(announcement, input);
        EntityLifecycle.prepareInsert(announcement, now());
        announcements.insert(announcement);
        return managementItem(announcement);
    }

    @Transactional
    public ManagementItem saveDraft(String id, Integer revision, AnnouncementContent input) {
        Actor actor = manager(EDIT);
        Announcement announcement = lock(actor, id, revision);
        applyDraft(announcement, input);
        update(announcements, announcement, now());
        return managementItem(announcement);
    }

    @Transactional
    public ManagementItem publish(String id, Integer revision) {
        Actor actor = manager(PUBLISH);
        Announcement announcement = lock(actor, id, revision);
        if (!announcement.getDraftPending()) {
            throw invalid("publish-draft-required", "Save a draft before publishing a new version.");
        }
        Instant now = now();
        AnnouncementContent draft = content(announcement.getDraftText());
        validateForPublish(actor, draft, now);
        Set<String> signers = draft.signatureRequired()
                ? resolve(actor, draft.signatureAudience()) : Set.of();
        Set<String> visibleUsers = resolve(actor, draft.visibility());
        if (!visibleUsers.containsAll(signers)) {
            throw invalid("signature-outside-visibility", "Everyone required to sign must be able to view the announcement.");
        }

        boolean firstPublication = announcement.getCurrentVersionId() == null;
        Set<String> affected = new HashSet<>(visibleUsers);
        if (!firstPublication) {
            AnnouncementVersion previous = version(actor, id, announcement.getCurrentVersionId());
            affected.addAll(unsignedUsers(actor, previous, now));
            var previousVisibility = versionContent(actor, previous.getId()).visibility();
            if (!draft.visibility().equals(previousVisibility)) affected.addAll(resolve(actor, previousVisibility));
            previous.setSupersededAt(now);
            update(versions, previous, now);
        }

        var release = new AnnouncementVersion();
        release.setAnnouncementId(id);
        release.setVersionNumber(announcement.getCurrentVersionNumber() + 1);
        release.setTitle(draft.title());
        release.setPublishedAt(now);
        release.setExpiresAt(draft.expiresAt());
        EntityLifecycle.prepareInsert(release, now);
        versions.insert(release);
        var snapshot = new AnnouncementVersionContent();
        snapshot.setId(release.getId());
        snapshot.setContentText(announcement.getDraftText());
        EntityLifecycle.prepareInsert(snapshot, now);
        versionContents.insert(snapshot);
        saveVisibility(actor, release.getId(), draft.visibility(), now);
        for (String userId : signers) {
            insertReceipt(release, userId, true, null, now);
        }

        announcement.setCurrentVersionId(release.getId());
        announcement.setCurrentVersionNumber(release.getVersionNumber());
        announcement.setDraftPending(false);
        update(announcements, announcement, now);
        var arriving = firstPublication ? visibleUsers : signers;
        sectionChanges.arrived(AnnouncementBoard.SECTION_KEY, affected, arriving,
                new NotificationArrival(release.getId(), "platform.notification.arrival.announcement",
                        "有新公告", "请在公告栏查看详情", now,
                        new BusinessNotificationNavigateAction("open", "查看详情", AnnouncementBoard.MODULE_ALIAS,
                                null, "LIST", Map.of(), true), release.getExpiresAt()));
        return managementItem(announcement);
    }

    @Transactional
    public ManagementItem withdraw(String id, Integer revision, String versionId, String reason) {
        Actor actor = manager(WITHDRAW);
        Announcement announcement = lock(actor, id, revision);
        if (versionId == null || !versionId.equals(announcement.getCurrentVersionId())) throw stale();
        AnnouncementVersion release = version(actor, id, versionId);
        if (release.getWithdrawnAt() != null) throw stale();
        if (reason == null || reason.isBlank() || reason.strip().length() > 2000) {
            throw invalid("withdrawal-reason", "Enter a withdrawal reason up to 2000 characters.");
        }

        Instant now = now();
        var affected = new HashSet<>(unsignedUsers(actor, release, now));
        affected.addAll(resolve(actor, versionContent(actor, release.getId()).visibility()));
        release.setWithdrawnAt(now);
        release.setWithdrawnBy(actor.userId());
        release.setWithdrawalReason(reason.strip());
        update(versions, release, now);
        update(announcements, announcement, now);
        sectionChanges.changed(AnnouncementBoard.SECTION_KEY, affected);
        return managementItem(announcement);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BoardPage boardPage(boolean pendingOnly, PageRequest page) {
        Actor actor = actor();
        Instant evaluatedAt = now();
        var visible = boardQuery.visible(actor.tenantId(), actor.userId(), evaluatedAt, pendingOnly);
        if (visible.isEmpty()) return new BoardPage(PageResult.of(List.of(), 0, page), evaluatedAt, null);
        var result = versions.pageQuery(visible.get(), page, Sort.desc("publishedAt"), Sort.asc("id"));
        if (result.getRecords().isEmpty()) {
            return new BoardPage(PageResult.of(List.of(), result.getTotal(), page), evaluatedAt, null);
        }
        var mine = receiptMap(receipts.query(actor.owned().eq("userId", actor.userId())
                .in("announcementVersionId", result.getRecords().stream().map(AnnouncementVersion::getId).toList()), ALL));
        var items = result.getRecords().stream().map(release -> boardItem(release, mine.get(release.getId()))).toList();
        return new BoardPage(PageResult.of(items, result.getTotal(), page), evaluatedAt, nextExpiry(visible.get()));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PendingCount pendingCount() {
        Actor actor = actor();
        Instant evaluatedAt = now();
        var visible = boardQuery.visible(actor.tenantId(), actor.userId(), evaluatedAt, true);
        if (visible.isEmpty()) return new PendingCount(0, evaluatedAt, null);
        long count = versions.count(visible.get());
        return new PendingCount(count, evaluatedAt, count == 0 ? null : nextExpiry(visible.get()));
    }

    private Instant nextExpiry(Criteria scope) {
        return versions.query(Criteria.copyOf(scope).isNotNull("expiresAt"), FIRST, Sort.asc("expiresAt"))
                .stream().findFirst().map(AnnouncementVersion::getExpiresAt).orElse(null);
    }

    /** The body is delivered through an explicit read of the displayed version. */
    @Transactional
    public BoardDetail read(String id, String versionId) {
        Actor actor = actor();
        lockAnnouncement(actor, id);
        Instant now = now();
        AnnouncementVersion release = currentVisible(actor, id, versionId, now);
        AnnouncementReceipt receipt = receipt(actor, versionId);
        if (receipt == null) {
            receipt = insertReceipt(release, actor.userId(), false, now, now);
            sectionChanges.changed(AnnouncementBoard.SECTION_KEY, Set.of(actor.userId()));
        } else if (receipt.getReadAt() == null) {
            receipt.setReadAt(now);
            update(receipts, receipt, now);
            sectionChanges.changed(AnnouncementBoard.SECTION_KEY, Set.of(actor.userId()));
        }
        return new BoardDetail(boardItem(release, receipt), versionContent(actor, release.getId()).body(), now);
    }

    /** Revalidates an opened version without recording a read or returning the body again. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BoardVersionStatus boardVersionStatus(String id, String versionId) {
        Actor actor = actor();
        Instant evaluatedAt = now();
        AnnouncementVersion release = currentVisible(actor, id, versionId, evaluatedAt);
        return new BoardVersionStatus(boardItem(release, receipt(actor, versionId)), evaluatedAt);
    }

    @Transactional
    public BoardItem sign(String id, String versionId) {
        Actor actor = actor();
        lockAnnouncement(actor, id);
        AnnouncementVersion release = currentVisible(actor, id, versionId, now());
        AnnouncementReceipt receipt = receipt(actor, versionId);
        if (receipt == null || !receipt.getSignatureRequired()) {
            throw new PlatformAccessDeniedException("The current user is outside this version's required signature list.");
        }
        if (receipt.getReadAt() == null) {
            throw invalid("read-before-signing", "Open this version before signing it.");
        }
        if (receipt.getSignedAt() == null) {
            Instant now = now();
            receipt.setSignedAt(now);
            update(receipts, receipt, now);
            sectionChanges.changed(AnnouncementBoard.SECTION_KEY, Set.of(actor.userId()));
        }
        return boardItem(release, receipt);
    }

    private AnnouncementVersion currentVisible(Actor actor, String id, String versionId, Instant evaluatedAt) {
        Announcement announcement = announcement(actor, id);
        if (versionId == null || !versionId.equals(announcement.getCurrentVersionId())) throw missing();
        var visible = boardQuery.visible(actor.tenantId(), actor.userId(), evaluatedAt, false).orElseThrow(AnnouncementService::missing);
        return versions.query(visible.eq("id", versionId).eq("announcementId", id), FIRST)
                .stream().findFirst().orElseThrow(AnnouncementService::missing);
    }

    private AnnouncementContent versionContent(Actor actor, String versionId) {
        var record = versionContents.findById(versionId);
        if (!actor.owns(record)) throw missing();
        return content(record.getContentText());
    }

    private void saveVisibility(Actor actor, String versionId, AnnouncementAudience audience, Instant now) {
        if (audience.everyone()) {
            saveScopes(versionId, AnnouncementVisibilityScope.Kind.TENANT, List.of(actor.tenantId()), now);
            return;
        }
        saveScopes(versionId, AnnouncementVisibilityScope.Kind.USER, audience.userIds(), now);
        saveScopes(versionId, AnnouncementVisibilityScope.Kind.ORGANIZATION, audience.organizationIds(), now);
        saveScopes(versionId, AnnouncementVisibilityScope.Kind.DEPARTMENT, audience.departmentIds(), now);
        saveScopes(versionId, AnnouncementVisibilityScope.Kind.POSITION, audience.positionIds(), now);
    }

    private void saveScopes(String versionId, AnnouncementVisibilityScope.Kind kind, Collection<String> ids, Instant now) {
        for (String id : ids) {
            var scope = new AnnouncementVisibilityScope();
            scope.setAnnouncementVersionId(versionId);
            scope.setScopeKind(kind.name());
            scope.setScopeId(id);
            EntityLifecycle.prepareInsert(scope, now);
            visibilityScopes.insert(scope);
        }
    }

    private Set<String> resolve(Actor actor, AnnouncementAudience audience) {
        return audienceResolver.resolve(audience.recipients(actor.tenantId()));
    }

    private Set<String> unsignedUsers(Actor actor, AnnouncementVersion release, Instant now) {
        if (!active(release, now)) return Set.of();
        return receipts.query(pending(actor).eq("announcementVersionId", release.getId()), ALL)
                .stream().map(AnnouncementReceipt::getUserId).collect(Collectors.toSet());
    }

    private static Map<String, AnnouncementReceipt> receiptMap(List<AnnouncementReceipt> records) {
        return records.stream().collect(Collectors.toMap(AnnouncementReceipt::getAnnouncementVersionId, Function.identity()));
    }

    private static Criteria pending(Actor actor) {
        return actor.owned().eq("signatureRequired", true).isNull("signedAt");
    }

    private static boolean active(AnnouncementVersion release, Instant now) {
        return release.getSupersededAt() == null && release.getWithdrawnAt() == null
                && (release.getExpiresAt() == null || now.isBefore(release.getExpiresAt()));
    }

    private AnnouncementReceipt receipt(Actor actor, String versionId) {
        return receipts.query(actor.owned().eq("announcementVersionId", versionId)
                .eq("userId", actor.userId()), FIRST).stream().findFirst().orElse(null);
    }

    private AnnouncementReceipt insertReceipt(AnnouncementVersion release, String userId, boolean required,
                                               Instant readAt, Instant now) {
        var receipt = new AnnouncementReceipt();
        receipt.setAnnouncementVersionId(release.getId());
        receipt.setUserId(userId);
        receipt.setSignatureRequired(required);
        receipt.setReadAt(readAt);
        EntityLifecycle.prepareInsert(receipt, now);
        receipts.insert(receipt);
        return receipt;
    }

    private Announcement lock(Actor actor, String id, Integer revision) {
        lockAnnouncement(actor, id);
        Announcement announcement = announcement(actor, id);
        if (!Objects.equals(announcement.getVersion(), revision)) throw stale();
        return announcement;
    }

    private static void lockAnnouncement(Actor actor, String id) {
        if (id == null || id.isBlank() || id.length() > 32) throw missing();
        // Publish, withdrawal, first read and signature share the announcement's transaction lock.
        PlatformAbilityRuntime.lockMutationPartition(MODULE_ALIAS, actor.tenantId() + ":" + id);
    }

    private Announcement announcement(Actor actor, String id) {
        Announcement announcement = announcements.findById(id);
        if (!actor.owns(announcement)) throw missing();
        return announcement;
    }

    private AnnouncementVersion version(Actor actor, String id, String versionId) {
        AnnouncementVersion release = versions.findById(versionId);
        if (!actor.owns(release) || !release.getAnnouncementId().equals(id)) throw missing();
        return release;
    }

    private static <T extends StandardEntity> void update(BaseDao<T, String> dao,
                                                          T entity, Instant now) {
        Integer revision = entity.getVersion();
        EntityLifecycle.prepareUpdate(entity, now);
        if (dao.updateByIdAndVersion(entity, revision) != 1) throw stale();
    }

    private void applyDraft(Announcement announcement, AnnouncementContent input) {
        if (input == null || input.title() == null || input.title().isBlank() || input.title().strip().length() > 180) {
            throw invalid("title-required", "Enter an announcement title up to 180 characters.");
        }
        if (input.body() != null && input.body().length() > 100_000) {
            throw invalid("body-length", "Use at most 100000 characters for announcement content.");
        }
        if ((input.visibility() != null && input.visibility().exceedsLimits())
                || (input.signatureAudience() != null && input.signatureAudience().exceedsLimits())) {
            throw invalid("audience-size", "The announcement audience exceeds the allowed selection size.");
        }
        var normalized = new AnnouncementContent(input.title().strip(), input.body(), input.expiresAt(),
                input.visibility(), input.signatureRequired(), input.signatureRequired() ? input.signatureAudience() : null);
        announcement.setTitle(normalized.title());
        announcement.setDraftPending(true);
        try {
            announcement.setDraftText(json.writeValueAsString(normalized));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot encode announcement content", e);
        }
    }

    private void validateForPublish(Actor actor, AnnouncementContent draft, Instant now) {
        if (draft.body() == null || draft.body().isBlank()) {
            throw invalid("body-required", "Enter the announcement content before publishing.");
        }
        if (draft.expiresAt() != null && !draft.expiresAt().isAfter(now)) {
            throw invalid("expiry", "Choose an expiration time in the future.");
        }
        if (draft.visibility() == null || draft.visibility().empty()) {
            throw invalid("visibility-required", "Select who can see the announcement.");
        }
        if (draft.signatureRequired() && (draft.signatureAudience() == null || draft.signatureAudience().empty())) {
            throw invalid("signature-audience-required", "Select who must sign the announcement.");
        }
        // Validate the effective tenant even when the release has no signature recipients.
        resolve(actor, AnnouncementAudience.users(actor.userId()));
    }

    private AnnouncementContent content(String value) {
        try {
            return json.readValue(value, AnnouncementContent.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot decode announcement content", e);
        }
    }

    private Actor manager(String action) {
        Actor actor = actor();
        authorization.requireAuthorized(managementContext(action));
        return actor;
    }

    private boolean allowed(String action) {
        try {
            authorization.requireAuthorized(managementContext(action));
            return true;
        } catch (PlatformAccessDeniedException denied) {
            return false;
        }
    }

    private static ActionExecutionContext managementContext(String action) {
        var policy = new ActionExecutionPolicy(action, PlatformActionLevel.LIST, ActionAccessMode.AUTH_REQUIRED,
                true, false, ActionDefaultGrantPolicy.NONE, null);
        return ActionExecutionContext.ofPolicy(MODULE_ALIAS, policy, Set.of(), CurrentUserContext.currentUser());
    }

    private static Actor actor() {
        var user = CurrentUserContext.currentUser()
                .orElseThrow(() -> new AuthenticationRequiredException("An authenticated user is required for announcements."));
        var tenantId = TenantContext.currentTenantId()
                .orElseThrow(() -> new PlatformAccessDeniedException("Announcements require an effective tenant."));
        if (!user.system() && !tenantId.equals(user.tenantId())) {
            throw new PlatformAccessDeniedException("The effective tenant must match the current account.");
        }
        return new Actor(tenantId, user.userId());
    }

    private static ManagementItem managementItem(Announcement item) {
        return new ManagementItem(item.getId(), item.getTitle(), item.getVersion(), item.getCurrentVersionId(),
                item.getCurrentVersionNumber(), item.getDraftPending(), item.getUpdatedAt());
    }

    private static VersionSummary summary(AnnouncementVersion release) {
        return new VersionSummary(release.getId(), release.getTitle(), release.getVersionNumber(), release.getPublishedAt(),
                release.getExpiresAt(), release.getWithdrawnAt(), release.getSupersededAt());
    }

    private static BoardItem boardItem(AnnouncementVersion release, AnnouncementReceipt receipt) {
        return new BoardItem(release.getAnnouncementId(), release.getId(), release.getTitle(), release.getVersionNumber(),
                release.getPublishedAt(), release.getExpiresAt(), receipt != null && receipt.getSignatureRequired(),
                receipt == null ? null : receipt.getReadAt(), receipt == null ? null : receipt.getSignedAt());
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    private static RuntimeException missing() {
        return PlatformErrors.notFound("Announcement or version is unavailable.", ErrorScope.empty());
    }

    private static RuntimeException stale() {
        return PlatformErrors.conflict(PlatformErrorCodes.CONFLICT_VERSION, "The announcement changed. Reload it and try again.",
                Map.of());
    }

    private static RuntimeException invalid(String code, String message) {
        return PlatformErrors.badRequestText(TextReference.code("platform.rejection.announcement." + code, message));
    }

    private record Actor(String tenantId, String userId) {
        Criteria owned() { return Criteria.of().eq("tenantId", tenantId).eq("deleted", false); }

        boolean owns(StandardEntity record) {
            return record != null && tenantId.equals(record.getTenantId()) && !Boolean.TRUE.equals(record.getDeleted());
        }
    }

    public record ManagementAccess(boolean edit, boolean publish, boolean withdraw) {}

    public record ManagementItem(String id, String title, int revision, String currentVersionId,
                                 int currentVersionNumber, boolean draftPending, Instant updatedAt) {}

    public record ManagementDetail(ManagementItem item, AnnouncementContent draft, List<VersionSummary> versions) {}

    public record VersionSummary(String id, String title, int versionNumber, Instant publishedAt, Instant expiresAt,
                                 Instant withdrawnAt, Instant supersededAt) {}

    public record VersionDetail(VersionSummary version, AnnouncementContent content, String publishedBy, String publisherLabel,
                                Instant supersededAt, Instant withdrawnAt, String withdrawnBy, String withdrawerLabel,
                                String withdrawalReason,
                                long requiredCount, long signedCount, long readCount) {}

    public record ReceiptView(String userId, String userLabel, boolean signatureRequired, Instant readAt, Instant signedAt) {}

    public record BoardItem(String id, String versionId, String title, int versionNumber, Instant publishedAt,
                            Instant expiresAt, boolean signatureRequired, Instant readAt, Instant signedAt) {}

    public record BoardPage(PageResult<BoardItem> page, Instant evaluatedAt, Instant nextExpiresAt) {}

    public record BoardDetail(BoardItem item, String body, Instant evaluatedAt) {}

    public record BoardVersionStatus(BoardItem item, Instant evaluatedAt) {}

    public record PendingCount(long count, Instant evaluatedAt, Instant nextExpiresAt) {}
}
