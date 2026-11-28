package net.ximatai.muyun.spring.platform.web;

import net.ximatai.muyun.spring.platform.menu.MenuOpenMode;
import net.ximatai.muyun.spring.common.platform.ActionAccessMode;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.annotation.Repeatable;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Repeatable(PlatformMenus.class)
public @interface PlatformMenu {
    String id() default "";

    String parent();

    String title() default "";

    /**
     * Optional canonical module opened by this menu. When omitted, the declaring static module
     * remains the target. This lets a business expose a scoped entry without duplicating CRUD.
     */
    String moduleAlias() default "";

    /** Optional application-owned workbench path for an entry of a standard module. */
    String route() default "";

    int order() default 100;

    /** Personal entries may require login without a role grant; application entitlement still applies. */
    ActionAccessMode accessMode() default ActionAccessMode.AUTH_REQUIRED;

    MenuOpenMode openMode() default MenuOpenMode.TAB;

    boolean enabled() default true;

    String defaultUiConfigId() default "";

    String defaultQueryTemplateId() default "";

    /** Server-owned entry parameters; business policies validate their meaning and fixed scope. */
    String entryParamsJson() default "";
}
