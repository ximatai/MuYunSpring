package net.ximatai.muyun.spring.iam.tenant;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.type.LogicalType;
import net.ximatai.muyun.spring.common.exception.PlatformErrorCodes;
import net.ximatai.muyun.spring.common.exception.PlatformErrors;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Tenant configuration for a host-owned catalog of stable workbench theme IDs. */
public record TenantWorkbenchThemePolicy(String defaultSkinId, List<String> allowedSkinIds,
                                         Map<String, Colors> overrides) {
    private static final int MAX_SKINS = 64;
    private static final Pattern SKIN_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]{0,63}");
    private static final Pattern COLOR = Pattern.compile("#[A-Fa-f0-9]{6}");
    private static final Set<String> SURFACE_TONES = Set.of("neutral", "warm", "cool");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .withCoercionConfig(LogicalType.Textual, config -> config
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    public record Colors(String primary, String accent, String surfaceTone) {
        private boolean valid() {
            return (primary != null || accent != null || surfaceTone != null)
                    && (primary == null || COLOR.matcher(primary).matches())
                    && (accent == null || COLOR.matcher(accent).matches())
                    && (surfaceTone == null || SURFACE_TONES.contains(surfaceTone));
        }
    }

    static TenantWorkbenchThemePolicy parse(String stored) {
        if (stored == null) return null;
        if (stored.length() > 16_384) throw invalid();
        try {
            TenantWorkbenchThemePolicy policy = JSON.readValue(stored, TenantWorkbenchThemePolicy.class);
            if (policy == null) return null;
            List<String> allowed = policy.allowedSkinIds();
            if (allowed == null || allowed.isEmpty() || allowed.size() > MAX_SKINS
                    || allowed.stream().anyMatch(id -> id == null || !SKIN_ID.matcher(id).matches())
                    || new HashSet<>(allowed).size() != allowed.size()
                    || !allowed.contains(policy.defaultSkinId())) throw invalid();

            Map<String, Colors> overrides = policy.overrides() == null ? Map.of() : policy.overrides();
            if (overrides.size() > MAX_SKINS || overrides.entrySet().stream().anyMatch(entry ->
                    !allowed.contains(entry.getKey()) || entry.getValue() == null || !entry.getValue().valid())) {
                throw invalid();
            }
            return new TenantWorkbenchThemePolicy(policy.defaultSkinId(), List.copyOf(allowed), Map.copyOf(overrides));
        } catch (JsonProcessingException ignored) {
            throw invalid();
        }
    }

    static String serialize(TenantWorkbenchThemePolicy policy) {
        try {
            return JSON.writeValueAsString(policy);
        } catch (JsonProcessingException cause) {
            throw new IllegalStateException("Could not serialize the workbench theme policy", cause);
        }
    }

    private static RuntimeException invalid() {
        return PlatformErrors.badRequest(PlatformErrorCodes.VALIDATION_FAILED, "Invalid workbench theme policy");
    }
}
