package net.ximatai.muyun.spring.iam.notification;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.PageResult;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.iam.user.UserAccount;
import net.ximatai.muyun.spring.iam.user.UserAccountDao;
import net.ximatai.muyun.spring.platform.notification.mail.InternalMailAccounts;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static net.ximatai.muyun.spring.platform.notification.mail.InternalMailViews.Account;

@Service
public class IamInternalMailAccounts implements InternalMailAccounts {
    private final UserAccountDao accounts;

    public IamInternalMailAccounts(UserAccountDao accounts) {
        this.accounts = accounts;
    }

    @Override
    public Map<String, Account> labels(String tenantId, List<String> ids) {
        if (ids.isEmpty()) return Map.of();
        return accounts.list(Criteria.of().eq("tenantId", tenantId).in("id", ids)).stream()
                .map(IamInternalMailAccounts::account)
                .collect(Collectors.toMap(Account::id, Function.identity()));
    }

    @Override
    public PageResult<Account> candidates(String tenantId, String keyword, List<String> ids, PageRequest page) {
        Criteria criteria = Criteria.of().eq("tenantId", tenantId).eq("enabled", true)
                .andGroup(group -> group.eq("deleted", false).orIsNull("deleted"));
        if (keyword != null && !keyword.isBlank()) {
            criteria.andGroup(group -> group.like("username", keyword.trim()).orEq("id", keyword.trim()));
        }
        if (ids != null && !ids.isEmpty()) criteria.in("id", ids);
        var result = accounts.pageQuery(criteria, page, Sort.asc("username"), Sort.asc("id"));
        return PageResult.of(result.getRecords().stream().map(IamInternalMailAccounts::account).toList(),
                result.getTotal(), page);
    }

    private static Account account(UserAccount record) {
        return new Account(record.getId(), record.getUsername());
    }
}
