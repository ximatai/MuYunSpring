package net.ximatai.muyun.spring.platform.notification.mail;

import net.ximatai.muyun.spring.platform.application.PlatformApplication;
import net.ximatai.muyun.spring.platform.module.PlatformStaticModule;
import org.springframework.stereotype.Component;

@Component
@PlatformStaticModule(application = PlatformApplication.class, alias = InternalMailModule.ALIAS, title = "站内信",
        tenantAccessible = true, route = InternalMailModule.ROUTE)
public class InternalMailModule {
    public static final String ALIAS = "platform.internal_mail";
    public static final String ROUTE = "/platform/internal-mail";
}
