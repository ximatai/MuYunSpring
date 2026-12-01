package net.ximatai.muyun.spring.platform.web.notification;

import net.ximatai.muyun.spring.common.platform.CustomActionEndpoint;
import net.ximatai.muyun.spring.common.platform.PlatformActionLevel;
import net.ximatai.muyun.spring.platform.notification.NotificationSourceConfigurationService;
import net.ximatai.muyun.spring.platform.notification.NotificationSourceContribution;
import net.ximatai.muyun.spring.platform.web.PlatformMenu;
import net.ximatai.muyun.spring.platform.web.PlatformMenuGroups;
import net.ximatai.muyun.spring.platform.web.PlatformStaticActionDeclaration;
import net.ximatai.muyun.spring.web.BusinessMutation;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static net.ximatai.muyun.spring.platform.notification.NotificationSourceConfigurationService.MANAGE;
import static net.ximatai.muyun.spring.platform.notification.NotificationSourceConfigurationService.MODULE_ALIAS;

@RestController
@RequestMapping("/" + MODULE_ALIAS)
@PlatformStaticActionDeclaration(module = MODULE_ALIAS)
@PlatformMenu(parent = PlatformMenuGroups.SETTINGS, title = "小铃铛来源配置", order = 50)
public class NotificationSourceConfigurationWebController {
    private final NotificationSourceConfigurationService service;

    public NotificationSourceConfigurationWebController(NotificationSourceConfigurationService service) {
        this.service = service;
    }

    @GetMapping("/effective")
    @CustomActionEndpoint(value = "effective", title = "读取生效的小铃铛配置",
            level = PlatformActionLevel.LIST, actionAuth = false)
    public NotificationSourceConfigurationService.Effective effective() {
        return service.effective();
    }

    @GetMapping("/standard/{key}/{count}/{display}/count")
    @CustomActionEndpoint(value = "effective", title = "读取生效的小铃铛配置",
            level = PlatformActionLevel.LIST, actionAuth = false)
    public NotificationSourceContribution.Count count(@PathVariable String key, @PathVariable String count,
                                                       @PathVariable String display) {
        return service.standardCount(key, count, display);
    }

    @GetMapping("/standard/{key}/{count}/{display}/items")
    @CustomActionEndpoint(value = "effective", title = "读取生效的小铃铛配置",
            level = PlatformActionLevel.LIST, actionAuth = false)
    public List<NotificationSourceContribution.Item> items(@PathVariable String key, @PathVariable String count,
                                                            @PathVariable String display) {
        return service.standardItems(key, count, display);
    }

    @GetMapping
    @CustomActionEndpoint(value = MANAGE, title = "管理小铃铛来源配置", level = PlatformActionLevel.LIST)
    public NotificationSourceConfigurationService.Management management() {
        return service.management();
    }

    @PutMapping
    @BusinessMutation(actionContextRequired = false)
    @CustomActionEndpoint(value = MANAGE, title = "管理小铃铛来源配置", level = PlatformActionLevel.LIST)
    public NotificationSourceConfigurationService.Management save(@RequestBody NotificationSourceConfigurationService.Save request) {
        return service.save(request);
    }
}
