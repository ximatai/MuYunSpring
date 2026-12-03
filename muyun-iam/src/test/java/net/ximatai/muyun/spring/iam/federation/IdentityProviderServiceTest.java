package net.ximatai.muyun.spring.iam.federation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.identity.CurrentUser;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.runtime.PlatformRuntimeMode;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;

class IdentityProviderServiceTest {
    private final ExternalIdentityDao identityDao = mock(ExternalIdentityDao.class);
    private final IdentityProviderService service = new IdentityProviderService(mock(IdentityProviderDao.class),
            List.of(new StrictProtocol()), List.of(), identityDao, name -> "MUYUN_TEST_CLIENT_SECRET".equals(name) ? "s3cr3t" : null, mock(ExternalIdentityAdmissionLocks.class));

    @Test
    void preservesPlatformApiBaseUrlRequirementForExistingProtocols() {
        assertThatThrownBy(() -> service.requireLoginProtocolAddresses(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("muyun.iam.federation.api-base-url is required for login protocols: strict");
        var mockProtocol = new MockExternalLoginProtocol(() -> PlatformRuntimeMode.DEVELOPMENT);
        var serviceWithMock = new IdentityProviderService(mock(IdentityProviderDao.class),
                List.of(new StrictProtocol(), mockProtocol), List.of(), identityDao,
                mock(ExternalIdentityAdmissionLocks.class));

        assertThatThrownBy(() -> serviceWithMock.requireLoginProtocolAddresses(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("muyun.iam.federation.api-base-url is required for login protocols: mock, strict");
        serviceWithMock.requireLoginProtocolAddresses(URI.create("http://localhost:8080/api/"));
    }

    @Test
    void directoryOnlyProtocolsAlsoLockTheirAuthorityConfigurationOnceBound() {
        ExternalDirectoryProtocol directory =
                new ExternalDirectoryProtocol() {
                    public String providerType() {
                        return "directory-only";
                    }

                    public Set<String> identityScopeConfigurationKeys() {
                        return Set.of("issuer");
                    }

                    public Department department(IdentityProviderDescriptor p, String id) {
                        throw new UnsupportedOperationException();
                    }

                    public Page<Department> departments(
                            IdentityProviderDescriptor p, String id, String cursor, int limit) {
                        throw new UnsupportedOperationException();
                    }

                    public Page<Person> departmentPeople(
                            IdentityProviderDescriptor p, String id, String cursor, int limit) {
                        throw new UnsupportedOperationException();
                    }

                    public Person person(IdentityProviderDescriptor p, String id) {
                        throw new UnsupportedOperationException();
                    }
                };
        var service = new IdentityProviderService(mock(IdentityProviderDao.class),List.of(),List.of(directory), identityDao, mock(ExternalIdentityAdmissionLocks.class));
        when(identityDao.query(any(Criteria.class),any(PageRequest.class))).thenReturn(List.of(new ExternalIdentity()));
        var old = provider("directory"); old.setProviderType("directory-only"); old.setConfiguration("{\"issuer\":\"old\"}");
        var changed = provider("directory");
        changed.setProviderType("directory-only");
        changed.setConfiguration("{\"issuer\":\"new\"}");
        try (var ignored = systemUser()) {
            assertThatThrownBy(() -> service.beforeUpdate(changed,old)).isInstanceOf(PlatformException.class);
        }
    }

    @AfterEach
    void tearDown() {
        CurrentUserContext.clear();
    }

    @Test
    void onlyPlatformSuperAdministratorsMaintainProviders() {
        try (var ignored = CurrentUserContext.use(CurrentUser.tenantUser("u1", "alice", "tenant-a"))) {
            assertThatThrownBy(() -> service.beforePrepareInsert(provider("corp_idp")))
                    .isInstanceOf(PlatformAccessDeniedException.class);
            assertThatThrownBy(() -> service.editorOptions("corp_idp"))
                    .isInstanceOf(PlatformAccessDeniedException.class);
        }
    }

    @Test
    void rejectsCodesTooLongForTheSessionLoginMethod() {
        try (var ignored = systemUser()) {
            assertThatThrownBy(() -> service.beforePrepareInsert(provider("p" + "x".repeat(48))))
                    .isInstanceOf(PlatformException.class);
            IdentityProvider fits = provider("p" + "x".repeat(47));
            service.beforePrepareInsert(fits);
            assertThat(fits.getId()).hasSize(48);
        }
    }

    @Test
    void validatesProtocolTypeSecretVariableAndProtocolConfiguration() {
        try (var ignored = systemUser()) {
            IdentityProvider unknownType = provider("corp_idp");
            unknownType.setProviderType("missing");
            assertThatThrownBy(() -> service.beforeInsert(unknownType)).isInstanceOf(PlatformException.class);

            IdentityProvider badVariable = provider("corp_idp");
            badVariable.setClientSecretEnvironmentVariable("not a variable");
            assertThatThrownBy(() -> service.beforeInsert(badVariable)).isInstanceOf(PlatformException.class);

            IdentityProvider notJson = provider("corp_idp");
            notJson.setConfiguration("not json");
            assertThatThrownBy(() -> service.beforeInsert(notJson)).isInstanceOf(PlatformException.class);

            IdentityProvider missingEndpoint = provider("corp_idp");
            missingEndpoint.setConfiguration("{\"scope\":\"login\"}");
            assertThatThrownBy(() -> service.beforeInsert(missingEndpoint))
                    .isInstanceOf(PlatformException.class)
                    .hasMessageContaining("endpoint");
        }
    }

    @Test
    void restrictsSecretReferencesOnInsertUpdateAndBeforeEnvironmentAccess() {
        @SuppressWarnings("unchecked")
        java.util.function.Function<String, String> environment = mock(java.util.function.Function.class);
        var guarded = new IdentityProviderService(mock(IdentityProviderDao.class), List.of(new StrictProtocol()),
                List.of(), identityDao, environment, mock(ExternalIdentityAdmissionLocks.class));
        try (var ignored = systemUser()) {
            for (String variable : List.of("DATABASE_PASSWORD", "SECRET_VAR", "MUYUN_SIGNING_KEY",
                    "MUYUN_welink_CLIENT_SECRET", "MUYUN__CLIENT_SECRET", "MUYUN_WELINK_CLIENT_SECRET_EXTRA",
                    "MUYUN_" + "A".repeat(109) + "_CLIENT_SECRET", "not a variable")) {
                var invalid = provider("corp_idp");
                invalid.setClientSecretEnvironmentVariable(variable);
                assertThatThrownBy(() -> guarded.beforeInsert(invalid))
                        .isInstanceOf(PlatformException.class).hasMessageContaining("MUYUN_[A-Z0-9_]+_CLIENT_SECRET");
                assertThatThrownBy(() -> guarded.beforeUpdate(invalid, provider("corp_idp")))
                        .isInstanceOf(PlatformException.class);
                assertThatThrownBy(() -> guarded.descriptorOf(invalid)).isInstanceOf(PlatformException.class);
            }
            org.mockito.Mockito.verifyNoInteractions(environment);
            for (String variable : List.of("MUYUN_WELINK_CLIENT_SECRET", "MUYUN_APP_01_CLIENT_SECRET",
                    "MUYUN_" + "A".repeat(108) + "_CLIENT_SECRET")) {
                var valid = provider("corp_idp");
                valid.setClientSecretEnvironmentVariable(variable);
                guarded.beforeInsert(valid);
                guarded.beforeUpdate(valid, provider("corp_idp"));
            }
            guarded.beforeInsert(provider("without_secret"));
        }
    }

    @Test
    void locksIdentityScopeOnceBindingsExist() {
        IdentityProvider existing = provider("corp_idp");
        existing.setExternalEnterpriseId("corp-a");
        IdentityProvider changed = provider("corp_idp");
        changed.setExternalEnterpriseId("corp-b");
        try (var ignored = systemUser()) {
            when(identityDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of());
            assertThat(service.editorOptions(null).protocols())
                    .containsExactly(new IdentityProviderService.ProtocolOption("strict", false));
            assertThat(service.editorOptions("corp_idp").identityLocked()).isFalse();
            service.beforeUpdate(changed, existing);

            when(identityDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(new ExternalIdentity()));
            assertThat(service.editorOptions("corp_idp").identityLocked()).isTrue();
            assertThatThrownBy(() -> service.beforeUpdate(changed, existing)).isInstanceOf(PlatformException.class);
            IdentityProvider renamed = provider("corp_idp");
            renamed.setExternalEnterpriseId("corp-a");
            renamed.setTitle("Renamed");
            service.beforeUpdate(renamed, existing);
        }
    }

    @Test
    void locksTheIssuingAuthorityButNotOrdinarySettingsOnceBindingsExist() {
        IdentityProvider existing = provider("corp_idp");
        existing.setClientId("app-a");
        existing.setConfiguration("{\"endpoint\":\"https://idp.test\",\"issuer\":\"https://issuer-a\"}");
        try (var ignored = systemUser()) {
            when(identityDao.query(any(Criteria.class), any(PageRequest.class))).thenReturn(List.of(new ExternalIdentity()));
            IdentityProvider otherApplication = provider("corp_idp");
            otherApplication.setClientId("app-b");
            otherApplication.setConfiguration(existing.getConfiguration());
            assertThatThrownBy(() -> service.beforeUpdate(otherApplication, existing)).isInstanceOf(PlatformException.class);

            IdentityProvider otherIssuer = provider("corp_idp");
            otherIssuer.setClientId("app-a");
            otherIssuer.setConfiguration("{\"endpoint\":\"https://idp.test\",\"issuer\":\"https://issuer-b\"}");
            assertThatThrownBy(() -> service.beforeUpdate(otherIssuer, existing)).isInstanceOf(PlatformException.class);

            IdentityProvider movedEndpoint = provider("corp_idp");
            movedEndpoint.setClientId("app-a");
            movedEndpoint.setConfiguration("{\"endpoint\":\"https://idp-new.test\",\"issuer\":\"https://issuer-a\"}");
            service.beforeUpdate(movedEndpoint, existing);
        }
    }

    @Test
    void handsProtocolsAReadOnlyDescriptorWithTheResolvedSecretKeptOutOfText() {
        IdentityProvider provider = provider("corp_idp");
        provider.setClientSecretEnvironmentVariable("MUYUN_TEST_CLIENT_SECRET");

        IdentityProviderDescriptor descriptor = service.descriptorOf(provider);

        assertThat(descriptor.clientSecret()).isEqualTo("s3cr3t");
        assertThat(descriptor.configuration()).containsEntry("endpoint", "https://idp.test");
        assertThat(descriptor.identityNamespace()).isEqualTo("corp_idp");
        assertThat(descriptor.toString()).doesNotContain("s3cr3t");
    }

    private static CurrentUserContext.Scope systemUser() {
        return CurrentUserContext.use(CurrentUser.systemUser("admin", "admin"));
    }

    private static IdentityProvider provider(String id) {
        IdentityProvider provider = new IdentityProvider();
        provider.setId(id);
        provider.setTitle("Corp");
        provider.setProviderType(StrictProtocol.TYPE);
        provider.setConfiguration("{\"endpoint\":\"https://idp.test\"}");
        return provider;
    }

    private static final class StrictProtocol implements ExternalLoginProtocol {
        static final String TYPE = "strict";

        @Override
        public String providerType() {
            return TYPE;
        }

        @Override
        public Set<String> identityScopeConfigurationKeys() {
            return Set.of("issuer");
        }

        @Override
        public void validateConfiguration(Map<String, String> configuration) {
            if (!configuration.containsKey("endpoint")) {
                throw new IllegalArgumentException("endpoint is required");
            }
        }

        @Override
        public URI authorizationUri(IdentityProviderDescriptor provider, ExternalAuthorizationContext context) {
            return URI.create("https://idp.test/authorize");
        }

        @Override
        public VerifiedExternalIdentity verify(IdentityProviderDescriptor provider, Map<String, String> callbackParameters,
                                               ExternalAuthorizationContext context) {
            throw ExternalIdentityVerificationException.rejected("not used");
        }
    }
}
