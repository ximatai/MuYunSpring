package net.ximatai.muyun.spring.ability.reference;

import net.ximatai.muyun.spring.ability.PlatformAbilityRuntime;
import net.ximatai.muyun.spring.common.model.contract.EntityContract;
import net.ximatai.muyun.spring.common.schema.StandardEntitySchema;
import net.ximatai.muyun.spring.common.tenant.TenantContext;

import java.util.Map;

/** Batch key for declared output on an authorized source. A shared target can have
 * different tenant and lifecycle rules on different source fields. */
public record ReferenceProjectionScope(ReferenceTarget target, ReferenceTenantScope tenantScope,
                                       String sourceTenant, boolean requireEnabled) {
    public static ReferenceProjectionScope of(ReferencePlan plan, Object source) {
        String tenant = null;
        if (plan.tenantScope() == ReferenceTenantScope.SAME_TENANT) {
            if (source instanceof EntityContract entity) tenant = entity.getTenantId();
            else if (source instanceof Map<?, ?> row && row.containsKey(StandardEntitySchema.TENANT_ID_FIELD)) {
                tenant = (String) row.get(StandardEntitySchema.TENANT_ID_FIELD);
            } else tenant = TenantContext.currentTenantId().orElse(null);
        }
        return new ReferenceProjectionScope(plan.target(), plan.tenantScope(), tenant, plan.integrity().requireEnabled());
    }

    ReferenceProjectionScope next(ReferenceLoadPath.Hop hop) {
        var edge = PlatformAbilityRuntime.referenceTargetResolver().referencePlan(target, hop.viaField())
                .filter(plan -> hop.target().equals(plan.target()));
        var scope = edge.map(ReferencePlan::tenantScope).orElse(ReferenceTenantScope.SAME_TENANT);
        return new ReferenceProjectionScope(hop.target(), scope,
                scope == ReferenceTenantScope.SAME_TENANT ? sourceTenant : null,
                edge.map(plan -> plan.integrity().requireEnabled()).orElse(false));
    }
}
