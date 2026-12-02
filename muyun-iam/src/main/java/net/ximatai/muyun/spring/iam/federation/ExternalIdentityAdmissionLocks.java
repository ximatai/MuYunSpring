package net.ximatai.muyun.spring.iam.federation;

import net.ximatai.muyun.database.core.IDatabaseOperations;
import net.ximatai.muyun.spring.ability.TransactionScopeSupport;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/** Short admission locks shared with ordinary row updates/deletes; never held during provider I/O. */
@Component
@ConditionalOnExternalIdentityFederation
final class ExternalIdentityAdmissionLocks {
    private final IDatabaseOperations<?> database;

    ExternalIdentityAdmissionLocks(IDatabaseOperations<?> database) {
        this.database = Objects.requireNonNull(database, "database");
    }

    void transaction(String id) {
        requireTransaction();
        database.query("select id from iam_external_login_transaction where id=? for update", id);
    }

    void providerMutation(String providerId) {
        requireTransaction();
        database.query("select id from iam_identity_provider where id = ? for update", providerId);
    }

    List<NamespaceSource> namespaceSources(String providerId, String enterpriseId, String namespace) {
        requireTransaction();
        // The target scope may be empty and cannot be protected by locking an existing provider row.
        database.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", "iam:provider-namespace:" + namespace);
        return database.query("""
                select provider_type, client_id from iam_identity_provider
                where id <> ? and coalesce(nullif(identity_namespace, ''), id) = ?
                    and (cast(? as varchar) is null or external_enterprise_id is null or external_enterprise_id = ?)
                union
                select p.provider_type, p.client_id from iam_external_identity b
                left join iam_identity_provider p on p.id = b.provider_id
                where b.provider_id <> ? and b.identity_namespace = ?
                    and (cast(? as varchar) is null or b.external_enterprise_id = ?)
                """, providerId, namespace, enterpriseId, enterpriseId,
                providerId, namespace, enterpriseId, enterpriseId).stream()
                .map(row -> new NamespaceSource((String) row.get("provider_type"), (String) row.get("client_id")))
                .toList();
    }

    record NamespaceSource(String type, String clientId) { }

    boolean configuration(String tenantId, String providerId) {
        // Concurrent admissions may share configuration, while edits and disablement must wait.
        if (!provider(providerId)) return false;
        return !database.query("select id from iam_tenant_identity_policy where tenant_id = ? and provider_id = ? for share",
                tenantId, providerId).isEmpty();
    }

    boolean provider(String providerId) {
        requireTransaction();
        return !database.query("select id from iam_identity_provider where id = ? for share", providerId).isEmpty();
    }

    boolean identity(String tenantId, String namespace, VerifiedExternalIdentity identity) {
        requireTransaction();
        // Exclusive because a successful login also stamps this binding's last authentication.
        return !database.query("select id from iam_external_identity where tenant_id = ? and identity_namespace = ? "
                        + "and external_enterprise_id = ? and external_user_id = ? for update",
                tenantId, namespace, identity.externalEnterpriseId(), identity.externalUserId()).isEmpty();
    }

    boolean employeeAvailable(String tenantId, String userId) {
        requireTransaction();
        var links = database.query("select employee_id from iam_employee_account where tenant_id = ? and user_id = ? for share",
                tenantId, userId);
        if (links.isEmpty()) return true;
        return !database.query("select id from iam_employee where tenant_id = ? and id = ? and enabled = true for share",
                tenantId, links.getFirst().get("employee_id")).isEmpty();
    }

    Initiator initiator(String tenantId, String userId, String sessionId) {
        requireTransaction();
        // Account before session matches disablement, which revokes sessions after updating the account.
        boolean account = !database.query("select id from iam_user where tenant_id = ? and id = ? for update", tenantId, userId).isEmpty();
        boolean session = account && !database.query("select id from iam_user_session where tenant_id = ? and user_id = ? and id = ? for update",
                tenantId, userId, sessionId).isEmpty();
        return new Initiator(account, session);
    }

    record Initiator(boolean account, boolean session) {}

    private static void requireTransaction() {
        if (!TransactionScopeSupport.isTransactionActive()) {
            throw new IllegalStateException("external identity admission locks require an active transaction");
        }
    }
}
