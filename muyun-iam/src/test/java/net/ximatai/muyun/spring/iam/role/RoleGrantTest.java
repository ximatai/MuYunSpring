package net.ximatai.muyun.spring.iam.role;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RoleGrantTest {
    @Test
    void deadlineIsExclusiveForBothAssignmentTypes() {
        Instant deadline = Instant.parse("2027-04-12T10:15:00Z");
        for (RoleGrant grant : List.of(new AccountRoleGrant(), new EmploymentRoleGrant())) {
            assertThat(grant.effectiveAt(deadline)).isTrue();
            grant.setExpiresAt(deadline);
            assertThat(grant.effectiveAt(deadline.minusNanos(1))).isTrue();
            assertThat(grant.effectiveAt(deadline)).isFalse();
            assertThat(grant.effectiveAt(deadline.plusNanos(1))).isFalse();
            grant.setDeleted(true);
            assertThat(grant.effectiveAt(deadline.minusNanos(1))).isFalse();
            grant.setDeleted(false);
            grant.setEnabled(false);
            assertThat(grant.effectiveAt(deadline.minusNanos(1))).isFalse();
        }
    }

    @Test
    void validatesTermsAndRoundsDeadlinesDownToMilliseconds() {
        var terms = RoleGrantTerms.requested("2027-04-12T18:15:00.001999+08:00", false, "  值班  ");
        assertThat(terms.expiresAt()).isEqualTo(Instant.parse("2027-04-12T10:15:00.001Z"));
        assertThat(terms.reason()).isEqualTo("值班");
        assertThat(RoleGrantTerms.requested(null, true, "  ")).isEqualTo(RoleGrantTerms.PERMANENT);
        assertThatThrownBy(() -> RoleGrantTerms.requested(null, false, null)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> RoleGrantTerms.requested("2027-04-12T18:15", null, null)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> RoleGrantTerms.requested(null, null, "a".repeat(241))).isInstanceOf(RuntimeException.class);
    }

    @Test
    void nestedExplanationUsesOneInstantAndReleasesItOnFailure() {
        Instant[] captured = new Instant[1];
        assertThatThrownBy(() -> RoleGrantTime.explain(() -> {
            captured[0] = RoleGrantTime.now();
            assertThat(RoleGrantTime.explain(RoleGrantTime::now)).isSameAs(captured[0]);
            throw new IllegalStateException("test failure");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(RoleGrantTime.now()).isNotSameAs(captured[0]);
    }
}
