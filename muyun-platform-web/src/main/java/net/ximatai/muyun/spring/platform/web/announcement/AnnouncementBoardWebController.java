package net.ximatai.muyun.spring.platform.web.announcement;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.spring.common.platform.ActionAccessMode;
import net.ximatai.muyun.spring.common.platform.CustomActionEndpoint;
import net.ximatai.muyun.spring.common.platform.PlatformActionLevel;
import net.ximatai.muyun.spring.platform.announcement.AnnouncementBoard;
import net.ximatai.muyun.spring.platform.announcement.AnnouncementService;
import net.ximatai.muyun.spring.platform.web.PlatformMenu;
import net.ximatai.muyun.spring.platform.web.PlatformMenuGroups;
import net.ximatai.muyun.spring.platform.web.PlatformStaticActionDeclaration;
import net.ximatai.muyun.spring.web.BusinessMutation;
import net.ximatai.muyun.spring.web.WebPageRequest;
import net.ximatai.muyun.spring.web.WebPageResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequestMapping("/" + AnnouncementBoard.MODULE_ALIAS)
@PlatformStaticActionDeclaration(module = AnnouncementBoard.MODULE_ALIAS)
@PlatformMenu(parent = PlatformMenuGroups.BUSINESS_SUPPORT, title = "公告栏", order = 30,
        accessMode = ActionAccessMode.LOGIN_REQUIRED)
public class AnnouncementBoardWebController {
    private final AnnouncementService announcements;

    public AnnouncementBoardWebController(AnnouncementService announcements) {
        this.announcements = announcements;
    }

    @GetMapping("/pending/count")
    @CustomActionEndpoint(value = "pendingCount", title = "统计我的待签公告", level = PlatformActionLevel.LIST,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false)
    public AnnouncementService.PendingCount pendingCount() {
        return announcements.pendingCount();
    }

    @PostMapping("/page")
    @CustomActionEndpoint(value = "boardPage", title = "查看公告列表", level = PlatformActionLevel.LIST,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false)
    public BoardPageResponse page(@RequestBody(required = false) Query query) {
        WebPageRequest page = query == null || query.page() == null ? WebPageRequest.DEFAULT : query.page();
        var result = announcements.boardPage(query != null && query.pendingOnly(),
                PageRequest.of(page.pageNum(), page.pageSize()));
        return new BoardPageResponse(WebPageResponse.from(result.page()), result.evaluatedAt(), result.nextExpiresAt());
    }

    @GetMapping("/{id}/versions/{versionId}")
    @CustomActionEndpoint(value = "readAnnouncement", title = "阅读公告版本", level = PlatformActionLevel.RECORD,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false)
    public AnnouncementService.BoardVersionStatus versionStatus(@PathVariable String id, @PathVariable String versionId) {
        return announcements.boardVersionStatus(id, versionId);
    }

    @PostMapping("/{id}/versions/{versionId}/read")
    @BusinessMutation(actionContextRequired = false)
    @CustomActionEndpoint(value = "readAnnouncement", title = "阅读公告版本", level = PlatformActionLevel.RECORD,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false)
    public AnnouncementService.BoardDetail read(@PathVariable String id, @PathVariable String versionId) {
        return announcements.read(id, versionId);
    }

    @PostMapping("/{id}/versions/{versionId}/sign")
    @BusinessMutation(actionContextRequired = false)
    @CustomActionEndpoint(value = "signAnnouncement", title = "签收公告版本", level = PlatformActionLevel.RECORD,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false)
    public AnnouncementService.BoardItem sign(@PathVariable String id, @PathVariable String versionId) {
        return announcements.sign(id, versionId);
    }

    public record BoardPageResponse(@JsonUnwrapped WebPageResponse<AnnouncementService.BoardItem> page,
                                    Instant evaluatedAt, Instant nextExpiresAt) {}

    public record Query(boolean pendingOnly, WebPageRequest page) {}
}
