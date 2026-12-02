package net.ximatai.muyun.spring.web;

import net.ximatai.muyun.database.core.exception.ConstraintViolation;
import net.ximatai.muyun.database.core.exception.ConstraintViolationClassifier;
import net.ximatai.muyun.database.core.metadata.DBInfo;
import net.ximatai.muyun.spring.common.exception.ErrorTarget;
import net.ximatai.muyun.spring.common.exception.PlatformErrorCodes;
import net.ximatai.muyun.spring.common.i18n.TextReference;

import java.util.List;
import java.util.Optional;

/** Maps the platform's PostgreSQL constraint errors to safe API responses. */
final class DatabaseConstraintViolationResolver {
    private DatabaseConstraintViolationResolver() {
    }

    static Optional<ResolvedViolation> resolve(Throwable failure) {
        return ConstraintViolationClassifier.classify(failure, DBInfo.Type.POSTGRESQL)
                .map(DatabaseConstraintViolationResolver::toResponse);
    }

    private static ResolvedViolation toResponse(ConstraintViolation violation) {
        return switch (violation.kind()) {
            case NOT_NULL -> {
                String message = "字段为必填，请补充后重试";
                List<ErrorTarget> targets = violation.columnName().map(ErrorTarget::field).stream().toList();
                yield new ResolvedViolation(PlatformErrorCodes.VALIDATION_FAILED, 400, message,
                        targets, TextReference.code("platform.validation.database.required", message));
            }
            case UNIQUE -> {
                String message = "标识或唯一值已被使用，请修改后重新保存";
                yield new ResolvedViolation(PlatformErrorCodes.CONFLICT_UNIQUE, 409, message,
                        List.of(), TextReference.code("platform.validation.database.unique", message));
            }
        };
    }

    record ResolvedViolation(String code, int status, String message, List<ErrorTarget> targets, TextReference textSource) {
    }
}
