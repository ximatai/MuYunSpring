package net.ximatai.muyun.spring.ability.reference;

import java.util.Optional;
import net.ximatai.muyun.spring.common.formula.FormulaValueType;

/** Resolves a reference target without exposing whether it is static or dynamic. */
@FunctionalInterface
public interface ReferenceTargetResolver {
    ReferenceTargetResolver NONE = target -> Optional.empty();

    Optional<ReferenceAbility<?>> resolve(ReferenceTarget target);

    /**
     * Authorize a picker request independently of the source action. Metadata lookup, integrity
     * checks and enriching a record already authorized by its owner do not enter this boundary.
     * Standalone metadata resolvers cannot act as the permission provider for a live request.
     */
    default void requireCandidateAccess(ReferenceTarget target) {
        if (net.ximatai.muyun.spring.common.platform.ActionExecutionContextHolder.current().isPresent()
                || net.ximatai.muyun.spring.common.identity.CurrentUserContext.currentUser().isPresent()) {
            throw new net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException(
                    "Reference candidate authorization is unavailable");
        }
    }

    /**
     * Resolves the declared outgoing reference of one target entity.
     *
     * <p>Selection projections use this metadata to compile a relative dot path into the
     * same {@link ReferenceLoadPath} executed by ordinary reference loads.  Implementations
     * that only expose direct reference reads may retain the empty default.</p>
     */
    default Optional<ReferencePlan> referencePlan(ReferenceTarget sourceTarget, String sourceField) {
        return Optional.empty();
    }

    /**
     * Returns the type of a terminal field that is safe to expose to a server formula.  Empty
     * means unknown or protected; callers must reject rather than projecting arbitrary fields.
     */
    default Optional<FormulaValueType> formulaFieldType(ReferenceTarget target, String fieldName) {
        return Optional.empty();
    }
}
