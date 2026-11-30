package net.ximatai.muyun.spring.platform.web.announcement;

import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.spring.common.platform.CustomActionEndpoint;
import net.ximatai.muyun.spring.common.platform.PlatformActionLevel;
import net.ximatai.muyun.spring.platform.announcement.AnnouncementContent;
import net.ximatai.muyun.spring.platform.announcement.AnnouncementService;
import net.ximatai.muyun.spring.platform.notification.NotificationAudienceDirectory.Candidate;
import net.ximatai.muyun.spring.platform.notification.NotificationAudienceDirectory.Dimension;
import net.ximatai.muyun.spring.platform.web.PlatformMenu;
import net.ximatai.muyun.spring.platform.web.PlatformMenuGroups;
import net.ximatai.muyun.spring.platform.web.PlatformStaticActionDeclaration;
import net.ximatai.muyun.spring.web.BusinessMutation;
import net.ximatai.muyun.spring.web.WebPageRequest;
import net.ximatai.muyun.spring.web.WebPageResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;

import static net.ximatai.muyun.spring.platform.announcement.AnnouncementService.EDIT;
import static net.ximatai.muyun.spring.platform.announcement.AnnouncementService.MANAGE;
import static net.ximatai.muyun.spring.platform.announcement.AnnouncementService.PUBLISH;
import static net.ximatai.muyun.spring.platform.announcement.AnnouncementService.WITHDRAW;

@RestController
@RequestMapping("/" + AnnouncementService.MODULE_ALIAS)
@PlatformStaticActionDeclaration(module = AnnouncementService.MODULE_ALIAS)
@PlatformMenu(parent = PlatformMenuGroups.BUSINESS_SUPPORT, title = "公告发布管理", order = 40)
public class AnnouncementManagementWebController {
    private final AnnouncementService announcements;

    public AnnouncementManagementWebController(AnnouncementService announcements) {
        this.announcements = announcements;
    }

    @GetMapping("/access")
    @CustomActionEndpoint(value = MANAGE, title = "查看公告发布记录", level = PlatformActionLevel.LIST)
    public AnnouncementService.ManagementAccess access() {
        return announcements.managementAccess();
    }

    @PostMapping("/page")
    @CustomActionEndpoint(value = MANAGE, title = "查看公告发布记录", level = PlatformActionLevel.LIST)
    public WebPageResponse<AnnouncementService.ManagementItem> page(@RequestBody(required = false) WebPageRequest request) {
        return WebPageResponse.from(announcements.managementPage(pageRequest(request)));
    }

    @GetMapping("/{id}")
    @CustomActionEndpoint(value = MANAGE, title = "查看公告发布记录", level = PlatformActionLevel.LIST)
    public AnnouncementService.ManagementDetail detail(@PathVariable String id) {
        return announcements.managementDetail(id);
    }

    @GetMapping("/{id}/versions/{versionId}")
    @CustomActionEndpoint(value = MANAGE, title = "查看公告发布记录", level = PlatformActionLevel.LIST)
    public AnnouncementService.VersionDetail version(@PathVariable String id, @PathVariable String versionId) {
        return announcements.versionDetail(id, versionId);
    }

    @PostMapping("/{id}/versions/{versionId}/receipts/page")
    @CustomActionEndpoint(value = MANAGE, title = "查看公告发布记录", level = PlatformActionLevel.LIST)
    public WebPageResponse<AnnouncementService.ReceiptView> receipts(
            @PathVariable String id, @PathVariable String versionId, @RequestBody(required = false) WebPageRequest request) {
        return WebPageResponse.from(announcements.versionReceipts(id, versionId, pageRequest(request)));
    }

    @PostMapping("/audience/{dimension}/search")
    @CustomActionEndpoint(value = EDIT, title = "编辑公告草稿", level = PlatformActionLevel.LIST)
    public WebPageResponse<Candidate> searchAudience(@PathVariable String dimension, @RequestBody AudienceSearch request) {
        WebPageRequest page = request.page() == null ? WebPageRequest.DEFAULT : request.page();
        return WebPageResponse.from(announcements.searchAudience(audienceDimension(dimension),
                request.keyword(), PageRequest.of(page.pageNum(), Math.min(100, page.pageSize()))));
    }

    @PostMapping("/audience/{dimension}/resolve")
    @CustomActionEndpoint(value = EDIT, title = "编辑公告草稿", level = PlatformActionLevel.LIST)
    public WebPageResponse<Candidate> resolveAudience(@PathVariable String dimension, @RequestBody AudienceResolve request) {
        return WebPageResponse.fromList(announcements.resolveAudience(audienceDimension(dimension),
                request.ids()));
    }

    @PostMapping("/drafts")
    @ResponseStatus(HttpStatus.CREATED)
    @BusinessMutation(actionContextRequired = false)
    @CustomActionEndpoint(value = EDIT, title = "编辑公告草稿", level = PlatformActionLevel.LIST)
    public AnnouncementService.ManagementItem create(@RequestBody AnnouncementContent content) {
        return announcements.createDraft(content);
    }

    @PostMapping("/{id}/draft")
    @BusinessMutation(actionContextRequired = false)
    @CustomActionEndpoint(value = EDIT, title = "编辑公告草稿", level = PlatformActionLevel.LIST)
    public AnnouncementService.ManagementItem save(@PathVariable String id, @RequestBody SaveDraft request) {
        return announcements.saveDraft(id, request.revision(), request.content());
    }

    @PostMapping("/{id}/publish")
    @BusinessMutation(actionContextRequired = false)
    @CustomActionEndpoint(value = PUBLISH, title = "发布公告版本", level = PlatformActionLevel.LIST)
    public AnnouncementService.ManagementItem publish(@PathVariable String id, @RequestBody Publish request) {
        return announcements.publish(id, request.revision());
    }

    @PostMapping("/{id}/withdraw")
    @BusinessMutation(actionContextRequired = false)
    @CustomActionEndpoint(value = WITHDRAW, title = "撤下公告版本", level = PlatformActionLevel.LIST)
    public AnnouncementService.ManagementItem withdraw(@PathVariable String id, @RequestBody Withdraw request) {
        return announcements.withdraw(id, request.revision(), request.versionId(), request.reason());
    }

    private static Dimension audienceDimension(String dimension) {
        try {
            return Dimension.valueOf(dimension.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown audience dimension");
        }
    }

    private static PageRequest pageRequest(WebPageRequest request) {
        WebPageRequest page = request == null ? WebPageRequest.DEFAULT : request;
        return PageRequest.of(page.pageNum(), page.pageSize());
    }

    public record AudienceSearch(String keyword, WebPageRequest page) {}
    public record AudienceResolve(List<String> ids) {}

    public record SaveDraft(Integer revision, AnnouncementContent content) {}
    public record Publish(Integer revision) {}
    public record Withdraw(Integer revision, String versionId, String reason) {}
}
