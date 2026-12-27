package net.ximatai.muyun.spring.iam.organization;

import net.ximatai.muyun.database.spring.boot.sql.annotation.MuYunRepository;
import net.ximatai.muyun.spring.ability.BaseDao;

@MuYunRepository
public interface OrganizationModuleRestrictionDao extends BaseDao<OrganizationModuleRestriction, String> {
}
