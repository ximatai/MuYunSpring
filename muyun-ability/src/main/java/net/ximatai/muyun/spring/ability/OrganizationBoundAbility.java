package net.ximatai.muyun.spring.ability;

import net.ximatai.muyun.spring.common.model.capability.DataScopeCapable;
import net.ximatai.muyun.spring.common.model.contract.EntityContract;

/** Standard authOrganizationId is a mandatory ownership boundary, including for actions without dataAuth. */
public interface OrganizationBoundAbility<T extends EntityContract & DataScopeCapable> extends DataScopeAbility<T> {
}
