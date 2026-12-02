package net.ximatai.muyun.spring.iam.federation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.ability.EnableAbility;
import net.ximatai.muyun.spring.ability.GlobalScopedAbility;
import net.ximatai.muyun.spring.ability.SoftDeleteAbility;
import net.ximatai.muyun.spring.ability.SortAbility;
import net.ximatai.muyun.spring.ability.StandardBusinessService;
import net.ximatai.muyun.spring.ability.query.QueryAbility;
import net.ximatai.muyun.spring.ability.query.QueryDescriptor;
import net.ximatai.muyun.spring.ability.query.QueryDescriptors;
import net.ximatai.muyun.spring.ability.reference.ReferenceAbility;
import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.exception.PlatformErrors;
import net.ximatai.muyun.spring.common.i18n.TextReference;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.common.util.PlatformNameRules;
import net.ximatai.muyun.spring.platform.job.JobFailure;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Platform catalogue of external identity providers; only platform super administrators maintain it. */
@Service
@ConditionalOnExternalIdentityFederation
public class IdentityProviderService extends StandardBusinessService<IdentityProvider> implements
        GlobalScopedAbility<IdentityProvider>,
        SoftDeleteAbility<IdentityProvider>,
        EnableAbility<IdentityProvider>,
        SortAbility<IdentityProvider>,
        ReferenceAbility<IdentityProvider>,
        QueryAbility<IdentityProvider> {
    public static final String MODULE_ALIAS = "iam.identity_provider";
    /** The provider code is embedded in session login methods ("external:" + code), which hold 64 characters. */
    static final int MAX_ID_LENGTH = 48;
    private static final Pattern CLIENT_SECRET_VARIABLE = Pattern.compile("MUYUN_[A-Z0-9_]+_CLIENT_SECRET");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() {
    };

    private final Map<String, ExternalLoginProtocol> protocols;
    private final Map<String, ExternalDirectoryProtocol> directories;
    private final ExternalIdentityDao identityDao;
    private final Function<String, String> environment;
    private final ExternalIdentityAdmissionLocks admissionLocks;

    @Autowired
    public IdentityProviderService(IdentityProviderDao dao, List<ExternalLoginProtocol> protocols, List<ExternalDirectoryProtocol> directories,
                                   ExternalIdentityDao identityDao, ExternalIdentityAdmissionLocks admissionLocks) {
        this(dao, protocols, directories, identityDao, System::getenv, admissionLocks);
    }

    IdentityProviderService(IdentityProviderDao dao, List<ExternalLoginProtocol> protocols, List<ExternalDirectoryProtocol> directories,
                            ExternalIdentityDao identityDao, Function<String, String> environment,
                            ExternalIdentityAdmissionLocks admissionLocks) {
        super(MODULE_ALIAS, IdentityProvider.class, dao);
        this.protocols = protocols.stream().collect(Collectors.toUnmodifiableMap(
                ExternalLoginProtocol::providerType, Function.identity()));
        this.directories = directories.stream().collect(Collectors.toUnmodifiableMap(ExternalDirectoryProtocol::providerType, Function.identity()));
        this.identityDao = Objects.requireNonNull(identityDao, "identityDao");
        this.environment = Objects.requireNonNull(environment, "environment");
        this.admissionLocks = Objects.requireNonNull(admissionLocks, "admissionLocks");
    }

    @Override
    public QueryDescriptor queryDescriptor() {
        return QueryDescriptors.fromModel(MODULE_ALIAS, IdentityProvider.class,
                List.of("id", "title", "providerType", "externalEnterpriseId", "enabled", "sortOrder",
                        "createdAt", "updatedAt"),
                Sort.asc("sortOrder"));
    }

    @Override
    public void beforePrepareInsert(IdentityProvider provider) {
        requireSystemAdministrator();
        String id = PlatformNameRules.requireIdentifier(provider.getId(), "identityProviderId");
        if (id.length() > MAX_ID_LENGTH) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "iam.rejection.identity-provider.provider-code-is-too-long",
                    "identity provider code must not exceed {value1} characters"),
                    Map.of("value1", String.valueOf(MAX_ID_LENGTH)));
        }
        provider.setId(id);
    }

    @Override
    public void beforeInsert(IdentityProvider provider) {
        requireSystemAdministrator();
        validate(provider);
        requireApplicationCredentials(provider);
        applyApplicationNamespace(provider, null);
        requireCompatibleNamespace(provider);
    }

    @Override
    public void beforeUpdate(IdentityProvider provider, IdentityProvider existing) {
        requireSystemAdministrator();
        admissionLocks.providerMutation(provider.getId());
        validate(provider);
        if (existing != null && identityScopeChanged(existing, provider) && hasBindings(existing.getId())) {
            // Bindings are only meaningful under the authority that issued them: the same external user id from
            // another protocol, application or issuer is a different person, so a new provider is required.
            throw PlatformErrors.badRequestText(TextReference.code(
                    "iam.rejection.identity-provider.identity-scope-is-locked-by-bindings",
                    "identity scope cannot change while bindings exist"), Map.of());
        }
        if (existing == null
                || !Objects.equals(existing.getProviderType(), provider.getProviderType())
                || !Objects.equals(existing.getExternalEnterpriseId(), provider.getExternalEnterpriseId())
                || !Objects.equals(existing.getClientId(), provider.getClientId())
                || !Objects.equals(existing.getClientSecretEnvironmentVariable(), provider.getClientSecretEnvironmentVariable())) {
            requireApplicationCredentials(provider);
        }
        if (existing == null || namespaceAssignmentChanged(existing, provider)) {
            applyApplicationNamespace(provider, existing);
            if (existing == null || namespaceAssignmentChanged(existing, provider)) {
                requireCompatibleNamespace(provider);
            }
        }
    }

    @Override
    public void beforeDelete(String id) {
        requireSystemAdministrator();
        admissionLocks.providerMutation(id);
    }

    public EditorOptions editorOptions(String providerId) {
        requireSystemAdministrator();
        var types = new java.util.TreeSet<>(protocols.keySet());
        types.addAll(directories.keySet());
        return new EditorOptions(
                types.stream().map(type -> new ProtocolOption(type, needsApplicationCredentials(type))).toList(),
                providerId != null && !providerId.isBlank() && hasBindings(providerId));
    }

    public record EditorOptions(List<ProtocolOption> protocols, boolean identityLocked) { }

    public record ProtocolOption(String type, boolean requiresApplicationCredentials) { }

    private boolean needsApplicationCredentials(String type) {
        ExternalLoginProtocol protocol = protocols.get(type);
        return protocol != null && protocol.requiresEnterpriseApplicationCredentials();
    }

    private String applicationNamespace(String type, String clientId) {
        ExternalLoginProtocol protocol = type == null ? null : protocols.get(type);
        return protocol == null ? null : protocol.applicationIdentityNamespace(clientId);
    }

    private void applyApplicationNamespace(IdentityProvider provider, IdentityProvider existing) {
        String derived = applicationNamespace(provider.getProviderType(), provider.getClientId());
        String requested = provider.getIdentityNamespace();
        String previous = existing == null ? null : existing.effectiveIdentityNamespace();
        if (derived == null) {
            if (existing != null && requested != null && requested.equals(previous)
                    && !Objects.equals(existing.getProviderType(), provider.getProviderType())
                    && applicationNamespace(existing.getProviderType(), existing.getClientId()) != null) {
                provider.setIdentityNamespace(null);
            }
            return;
        }
        if (existing != null && applicationChanged(existing, provider) && derived.equals(previous)) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "iam.rejection.identity-provider.previous-application-namespace",
                    "the new application cannot reuse the previous identity namespace"), Map.of());
        }
        if (requested != null && !requested.equals(derived)
                && !requested.equals(previous)) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "iam.rejection.identity-provider.application-namespace-is-derived",
                    "the identity namespace is derived from the application Client ID"), Map.of());
        }
        provider.setIdentityNamespace(derived);
    }

    private void requireCompatibleNamespace(IdentityProvider provider) {
        String enterprise = provider.getExternalEnterpriseId();
        String type = provider.getProviderType();
        String clientId = provider.getClientId();
        boolean applicationScoped = applicationNamespace(type, clientId) != null;
        var sources = admissionLocks.namespaceSources(provider.getId(), enterprise, provider.effectiveIdentityNamespace());
        for (var source : sources) {
            if ((applicationScoped || applicationNamespace(source.type(), source.clientId()) != null)
                    && (!type.equals(source.type()) || !Objects.equals(clientId, source.clientId()))) {
                throw PlatformErrors.badRequestText(TextReference.code(
                        "iam.rejection.identity-provider.application-namespace-conflict",
                        "this enterprise and identity namespace already belong to a different application"), Map.of());
            }
        }
    }

    private void requireApplicationCredentials(IdentityProvider provider) {
        if (!needsApplicationCredentials(provider.getProviderType())) return;
        if (isBlank(provider.getExternalEnterpriseId()) || isBlank(provider.getClientId())
                || isBlank(provider.getClientSecretEnvironmentVariable())) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "iam.rejection.identity-provider.enterprise-application-credentials-required",
                    "external enterprise ID, application Client ID and secret environment variable are required"), Map.of());
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** Resolves an enabled provider whose protocol is installed, regardless of the caller's tenant. */
    public Optional<IdentityProvider> findUsable(String providerId) {
        if (providerId == null || providerId.isBlank()) {
            return Optional.empty();
        }
        try (TenantContext.Scope ignored = TenantContext.system("resolve external identity provider")) {
            IdentityProvider provider = findOne(Criteria.of().eq("id", providerId.trim()));
            return Optional.ofNullable(provider)
                    .filter(candidate -> Boolean.TRUE.equals(candidate.getEnabled()))
                    .filter(candidate -> protocols.containsKey(candidate.getProviderType()) || directories.containsKey(candidate.getProviderType()));
        }
    }

    /** The protocol installed for a usable provider. */
    ExternalLoginProtocol protocolOf(IdentityProvider provider) {
        return protocols.get(provider.getProviderType());
    }

    void requireLoginProtocolAddresses(URI apiBaseUrl) {
        if (apiBaseUrl != null) return;
        var requiringProtocols = protocols.values().stream()
                .filter(ExternalLoginProtocol::requiresPlatformApiBaseUrl)
                .map(ExternalLoginProtocol::providerType)
                .sorted()
                .toList();
        if (!requiringProtocols.isEmpty()) {
            throw new IllegalStateException("muyun.iam.federation.api-base-url is required for login protocols: "
                    + String.join(", ", requiringProtocols));
        }
    }

    /** Read-only view handed to the provider's protocol, with the client secret resolved at call time. */
    IdentityProviderDescriptor descriptorOf(IdentityProvider provider) {
        String variable = provider.getClientSecretEnvironmentVariable();
        requireClientSecretVariable(variable);
        String secret = variable == null ? null : environment.apply(variable);
        return new IdentityProviderDescriptor(provider.getId(), provider.getProviderType(),
                provider.getExternalEnterpriseId(), provider.effectiveIdentityNamespace(), provider.getClientId(),
                secret == null || secret.isBlank() ? null : secret, configurationOf(provider.getConfiguration()));
    }

    /** Rechecks the authority after provider I/O, inside the page transaction, without vendor calls. */
    void requireDirectoryAuthority(String tenantId, IdentityProviderDescriptor expected) {
        if (!admissionLocks.configuration(tenantId, expected.id()))
            throw new JobFailure("DIRECTORY_CONFIGURATION_CHANGED", false);
        requireCurrentAuthority(expected);
    }

    void requireDirectoryProviderAuthority(IdentityProviderDescriptor expected) {
        if (!admissionLocks.provider(expected.id()))
            throw new JobFailure("DIRECTORY_CONFIGURATION_CHANGED", false);
        requireCurrentAuthority(expected);
    }

    private void requireCurrentAuthority(IdentityProviderDescriptor expected) {
        var current = findUsable(expected.id()).map(this::descriptorOf).orElse(null);
        if (!expected.sameAuthority(current))
            throw new JobFailure("DIRECTORY_CONFIGURATION_CHANGED", false);
    }

    private boolean identityScopeChanged(IdentityProvider existing, IdentityProvider provider) {
        if (namespaceAssignmentChanged(existing, provider)) {
            return true;
        }
        ExternalLoginProtocol protocol = protocols.get(provider.getProviderType());
        ExternalDirectoryProtocol directory = directories.get(provider.getProviderType());
        var keys = new HashSet<String>();
        if (protocol != null) keys.addAll(protocol.identityScopeConfigurationKeys());
        if (directory != null) keys.addAll(directory.identityScopeConfigurationKeys());
        Map<String, String> before = configurationOf(existing.getConfiguration());
        Map<String, String> after = configurationOf(provider.getConfiguration());
        return keys.stream()
                .anyMatch(key -> !Objects.equals(before.get(key), after.get(key)));
    }

    private static boolean namespaceAssignmentChanged(IdentityProvider existing, IdentityProvider provider) {
        return !Objects.equals(existing.effectiveIdentityNamespace(), provider.effectiveIdentityNamespace())
                || !Objects.equals(existing.getExternalEnterpriseId(), provider.getExternalEnterpriseId())
                || applicationChanged(existing, provider);
    }

    private static boolean applicationChanged(IdentityProvider existing, IdentityProvider provider) {
        return !Objects.equals(existing.getProviderType(), provider.getProviderType())
                || !Objects.equals(existing.getClientId(), provider.getClientId());
    }

    private void validate(IdentityProvider provider) {
        ExternalLoginProtocol protocol = protocols.get(provider.getProviderType());
        if (protocol == null && !directories.containsKey(provider.getProviderType())) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "iam.rejection.identity-provider.provider-type-is-not-installed",
                    "identity provider type is not installed: {value1}"),
                    Map.of("value1", String.valueOf(provider.getProviderType())));
        }
        requireClientSecretVariable(provider.getClientSecretEnvironmentVariable());
        try {
            if (protocol != null) protocol.validateConfiguration(configurationOf(provider.getConfiguration()));
            var directory = directories.get(provider.getProviderType());
            if (directory != null) directory.validateConfiguration(configurationOf(provider.getConfiguration()));
        } catch (IllegalArgumentException exception) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "iam.rejection.identity-provider.configuration-is-invalid",
                    "identity provider configuration is invalid: {value1}"),
                    Map.of("value1", String.valueOf(exception.getMessage())));
        }
    }

    private static void requireClientSecretVariable(String variable) {
        if (variable != null && (variable.length() > 128 || !CLIENT_SECRET_VARIABLE.matcher(variable).matches())) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "iam.rejection.identity-provider.client-secret-environment-variable-is-invalid",
                    "client secret environment variable must match MUYUN_[A-Z0-9_]+_CLIENT_SECRET (max 128 characters)"), Map.of());
        }
    }

    private boolean hasBindings(String providerId) {
        return !identityDao.query(Criteria.of().eq("providerId", providerId), new PageRequest(0, 1)).isEmpty();
    }

    private static Map<String, String> configurationOf(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, String> values = JSON.readValue(json, STRING_MAP);
            return values == null ? Map.of() : values;
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("configuration must be a JSON object of string values");
        }
    }

    private static void requireSystemAdministrator() {
        if (!CurrentUserContext.isSystem()) {
            throw new PlatformAccessDeniedException(
                    "identity providers are only manageable by platform super administrators");
        }
    }
}
