package net.ximatai.muyun.spring.iam.federation;

/**
 * Optional read-only host contribution for bulk reclaim. Use stable local keys and return
 * UNKNOWN when the reference cannot be checked. The platform invokes this again just before delete.
 */
@FunctionalInterface
public interface ExternalIdentityReclaimProtection {
    Decision evaluate(Subject subject);

    enum Decision { ALLOW, PROTECT, UNKNOWN }

    record Subject(String tenantId, String providerId, String bindingId, String userId, String employeeId) {}
}
