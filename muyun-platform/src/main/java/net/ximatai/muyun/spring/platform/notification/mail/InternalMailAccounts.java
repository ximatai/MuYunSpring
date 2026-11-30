package net.ximatai.muyun.spring.platform.notification.mail;

import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.PageResult;

import java.util.List;
import java.util.Map;

import static net.ximatai.muyun.spring.platform.notification.mail.InternalMailViews.Account;

/** Tenant-bound account display and selection for internal mail. */
public interface InternalMailAccounts {
    Map<String, Account> labels(String tenantId, List<String> ids);

    PageResult<Account> candidates(String tenantId, String keyword, List<String> ids, PageRequest page);
}
