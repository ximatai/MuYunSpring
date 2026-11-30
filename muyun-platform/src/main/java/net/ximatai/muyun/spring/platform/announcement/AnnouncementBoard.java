package net.ximatai.muyun.spring.platform.announcement;

import net.ximatai.muyun.spring.platform.application.PlatformApplication;
import net.ximatai.muyun.spring.platform.module.PlatformStaticModule;
import org.springframework.stereotype.Component;

/** Stable identity of the personal announcement board. */
@Component
@PlatformStaticModule(application = PlatformApplication.class, alias = AnnouncementBoard.MODULE_ALIAS,
        title = "公告栏", route = AnnouncementBoard.ROUTE, tenantAccessible = true)
public final class AnnouncementBoard {
    public static final String MODULE_ALIAS = "platform.announcement_board";
    public static final String ROUTE = "/platform/announcements";
    public static final String SECTION_KEY = MODULE_ALIAS + ".pending";

    private AnnouncementBoard() {}
}
