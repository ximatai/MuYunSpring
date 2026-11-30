package net.ximatai.muyun.spring.iam.notification;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.PageResult;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.ability.BaseDao;
import net.ximatai.muyun.spring.ability.query.QueryLikePattern;
import net.ximatai.muyun.spring.common.model.capability.EnabledCapable;
import net.ximatai.muyun.spring.iam.department.Department;
import net.ximatai.muyun.spring.iam.department.DepartmentDao;
import net.ximatai.muyun.spring.iam.organization.Organization;
import net.ximatai.muyun.spring.iam.organization.OrganizationDao;
import net.ximatai.muyun.spring.iam.position.Position;
import net.ximatai.muyun.spring.iam.position.PositionDao;
import net.ximatai.muyun.spring.iam.user.UserAccount;
import net.ximatai.muyun.spring.iam.user.UserAccountDao;
import net.ximatai.muyun.spring.platform.notification.NotificationAudienceDirectory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class IamNotificationAudienceDirectory implements NotificationAudienceDirectory {
    private final Map<Dimension, Source<?>> sources;

    public IamNotificationAudienceDirectory(OrganizationDao organizations, DepartmentDao departments,
                                            PositionDao positions, UserAccountDao users) {
        this.sources = Map.of(
                Dimension.ORGANIZATIONS, new Source<>(organizations, "title", Organization::getTitle),
                Dimension.DEPARTMENTS, new Source<>(departments, "title", Department::getTitle),
                Dimension.POSITIONS, new Source<>(positions, "title", Position::getTitle),
                Dimension.USERS, new Source<>(users, "username", UserAccount::getUsername));
    }

    @Override
    public PageResult<Candidate> search(String tenantId, Dimension dimension, String keyword, PageRequest page) {
        return sources.get(dimension).search(tenantId, keyword, page);
    }

    @Override
    public List<Candidate> resolve(String tenantId, Dimension dimension, List<String> ids) {
        return ids.isEmpty() ? List.of() : sources.get(dimension).resolve(tenantId, ids);
    }

    @Override
    public Map<String, String> accountLabels(String tenantId, List<String> ids) {
        return resolve(tenantId, Dimension.USERS, ids).stream()
                .collect(Collectors.toMap(Candidate::id, Candidate::title));
    }

    private record Source<T extends EnabledCapable>(
            BaseDao<T, String> dao, String titleField, Function<T, String> title) {
        PageResult<Candidate> search(String tenantId, String keyword, PageRequest page) {
            Criteria criteria = IamNotificationAudienceQueries.activeAudienceObjects(tenantId);
            if (!keyword.isBlank()) {
                criteria.andGroup(group -> group.likeIgnoreCase(titleField, QueryLikePattern.containsLiteral(keyword)).orEq("id", keyword));
            }
            var found = dao.pageQuery(criteria, page, Sort.asc(titleField), Sort.asc("id"));
            return PageResult.of(found.getRecords().stream().map(this::candidate).toList(), found.getTotal(), page);
        }

        List<Candidate> resolve(String tenantId, List<String> ids) {
            return dao.list(Criteria.of().eq("tenantId", tenantId).in("id", ids)
                            .andGroup(group -> group.eq("deleted", false).orIsNull("deleted")))
                    .stream().map(this::candidate).toList();
        }

        private Candidate candidate(T item) {
            return new Candidate(item.getId(), title.apply(item), !Boolean.TRUE.equals(item.getEnabled()));
        }
    }
}
