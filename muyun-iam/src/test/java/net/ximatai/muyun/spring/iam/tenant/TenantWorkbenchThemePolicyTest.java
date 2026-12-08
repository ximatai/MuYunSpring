package net.ximatai.muyun.spring.iam.tenant;

import net.ximatai.muyun.spring.common.exception.PlatformErrorCodes;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TenantWorkbenchThemePolicyTest {
    @Test
    void roundTripsProductSkinIdsAndIndependentColorOverrides() {
        String json = """
                {"defaultSkinId":"product.dark","allowedSkinIds":["product.light","product.dark","product.neutral"],
                 "overrides":{"product.dark":{"primary":"#c680ff","surfaceTone":"cool"},
                 "product.light":{"accent":"#6E350A"},"product.neutral":{"surfaceTone":"neutral"}}}
                """;

        var policy = TenantWorkbenchThemePolicy.parse(json);
        assertThat(policy.defaultSkinId()).isEqualTo("product.dark");
        assertThat(policy.allowedSkinIds()).containsExactly("product.light", "product.dark", "product.neutral");
        assertThat(policy.overrides().get("product.dark").primary()).isEqualTo("#c680ff");
        assertThat(policy.overrides().get("product.dark").surfaceTone()).isEqualTo("cool");
        assertThat(policy.overrides().get("product.light").accent()).isEqualTo("#6E350A");
        assertThat(policy.overrides().get("product.light").surfaceTone()).isNull();
        assertThat(policy.overrides().get("product.neutral").surfaceTone()).isEqualTo("neutral");
        assertThat(TenantWorkbenchThemePolicy.parse(TenantWorkbenchThemePolicy.serialize(policy))).isEqualTo(policy);
        assertThat(TenantWorkbenchThemePolicy.parse(TenantWorkbenchThemePolicy.serialize(null))).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        """
        {"defaultSkinId":"a","allowedSkinIds":[]}
        """,
        """
        {"defaultSkinId":"b","allowedSkinIds":["a"]}
        """,
        """
        {"defaultSkinId":"a","allowedSkinIds":["a","a"]}
        """,
        """
        {"defaultSkinId":"a","allowedSkinIds":["a",123]}
        """,
        """
        {"defaultSkinId":"bad id","allowedSkinIds":["bad id"]}
        """,
        """
        {"defaultSkinId":"a","allowedSkinIds":["a"],"overrides":{"b":{"primary":"#666666"}}}
        """,
        """
        {"defaultSkinId":"a","allowedSkinIds":["a"],"overrides":{"a":{"accent":"url(https://example.invalid)"}}}
        """,
        """
        {"defaultSkinId":"a","allowedSkinIds":["a"],"overrides":{"a":{"primary":"#666666","appearance":"dark"}}}
        """,
        """
        {"defaultSkinId":"a","allowedSkinIds":["a"],"overrides":{"a":{"surfaceTone":"#666666"}}}
        """,
        """
        {"defaultSkinId":"a","allowedSkinIds":["a"]} null
        """
    })
    void refusesInvalidPolicies(String json) {
        assertThatThrownBy(() -> TenantWorkbenchThemePolicy.parse(json))
                .isInstanceOfSatisfying(PlatformException.class,
                        error -> assertThat(error.code()).isEqualTo(PlatformErrorCodes.VALIDATION_FAILED));
    }
}
