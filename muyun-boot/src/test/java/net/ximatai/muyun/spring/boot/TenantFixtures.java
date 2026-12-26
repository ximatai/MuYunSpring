package net.ximatai.muyun.spring.boot;

import net.ximatai.muyun.spring.common.model.EntityLifecycle;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.iam.tenant.*;

import java.time.Instant;

/** Minimal real rows for scope checks. Use the service when presets or provisioning are under test. */
record TenantFixtures(TenantDao rows, TenantApplicationService applications, TenantService service) {
    String active(String alias) {
        try (var phase = TestPhase.start("tenant.active");
             var ignored = TenantContext.system("active tenant without preset data")) {
            Tenant tenant = tenant(alias);
            tenant.setSortOrder(0);
            tenant.setWorkbenchBrandMode(TenantWorkbenchBrandMode.LOGO_WITH_TITLE);
            EntityLifecycle.prepareInsert(tenant, Instant.now());
            rows.insert(tenant);
            applications.ensureRequiredApplications(alias);
            return alias;
        }
    }

    String provision(String alias) {
        try (var phase = TestPhase.start("tenant.provision");
             var ignored = TenantContext.system("fully provisioned tenant")) {
            Tenant tenant = tenant(alias);
            service.insert(tenant);
            return tenant.getId();
        }
    }

    private Tenant tenant(String alias) {
        Tenant tenant = new Tenant();
        tenant.setAlias(alias);
        tenant.setTitle(alias);
        tenant.setEnabled(true);
        return tenant;
    }
}
