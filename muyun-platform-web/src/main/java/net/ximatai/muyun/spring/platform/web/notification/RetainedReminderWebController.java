package net.ximatai.muyun.spring.platform.web.notification;

import net.ximatai.muyun.spring.common.platform.ActionAccessMode;
import net.ximatai.muyun.spring.common.platform.CustomActionEndpoint;
import net.ximatai.muyun.spring.common.platform.PlatformActionLevel;
import net.ximatai.muyun.spring.platform.notification.RetainedReminderService;
import net.ximatai.muyun.spring.platform.web.PlatformStaticActionDeclaration;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@PlatformStaticActionDeclaration(module = RetainedReminderService.MODULE_ALIAS)
@RequestMapping("/" + RetainedReminderService.MODULE_ALIAS)
public class RetainedReminderWebController {
    private final RetainedReminderService reminders;

    public RetainedReminderWebController(RetainedReminderService reminders) {
        this.reminders = reminders;
    }

    @GetMapping("/count")
    @CustomActionEndpoint(value = "count", title = "统计我的待关注提醒", level = PlatformActionLevel.LIST,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public ReminderCount count() {
        return new ReminderCount(reminders.count());
    }

    @GetMapping("/inbox")
    @CustomActionEndpoint(value = "inbox", title = "查询我的业务提醒", level = PlatformActionLevel.LIST,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public RetainedReminderService.InboxPage list(@RequestParam(defaultValue = "1") int page) {
        return reminders.list(page);
    }

    @PostMapping("/{id}/read")
    @CustomActionEndpoint(value = "read", title = "标记提醒为已读", level = PlatformActionLevel.RECORD,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public void markRead(@PathVariable String id, @RequestBody ReminderRevision action) {
        reminders.markRead(id, action.revision());
    }

    @PostMapping("/{id}/acknowledge")
    @CustomActionEndpoint(value = "acknowledge", title = "确认知悉业务提醒", level = PlatformActionLevel.RECORD,
            accessMode = ActionAccessMode.LOGIN_REQUIRED, actionAuth = false, dataAuth = false)
    public void acknowledge(@PathVariable String id, @RequestBody ReminderRevision action) {
        reminders.acknowledge(id, action.revision());
    }

    public record ReminderCount(long count) {}
    public record ReminderRevision(int revision) {}
}
