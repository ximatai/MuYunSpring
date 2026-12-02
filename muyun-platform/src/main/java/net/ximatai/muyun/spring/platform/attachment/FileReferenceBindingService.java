package net.ximatai.muyun.spring.platform.attachment;

import net.ximatai.muyun.database.core.exception.ConstraintViolation;
import net.ximatai.muyun.database.core.exception.ConstraintViolationClassifier;
import net.ximatai.muyun.database.core.metadata.DBInfo;
import net.ximatai.muyun.spring.dynamic.metadata.FileReferenceDefinition;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.exception.PlatformErrors;
import net.ximatai.muyun.spring.common.exception.PlatformErrorCodes;
import net.ximatai.muyun.spring.common.exception.ErrorScope;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import net.ximatai.muyun.spring.ability.TransactionScopeSupport;
import net.ximatai.muyun.spring.common.model.EntityLifecycle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;

/** Shared admission and ownership boundary for business file fields and record attachments. */
@Service
public class FileReferenceBindingService {
    private static final Logger log = LoggerFactory.getLogger(FileReferenceBindingService.class);
    private final ObjectProvider<FileTransferClient> clients;
    private final FileReferenceOwnershipDao ownership;

    public FileReferenceBindingService(ObjectProvider<FileTransferClient> clients,
                                       FileReferenceOwnershipDao ownership) {
        this.clients = Objects.requireNonNull(clients);
        this.ownership = Objects.requireNonNull(ownership);
    }

    /** Resolves authoritative facts without claiming ownership or promoting the file. */
    public FileTransferFileMetadata prepare(String moduleAlias, String fieldName, String fileId,
                                            FileReferenceDefinition definition) {
        String id = required(fileId, "fileId");
        if (ownership.existsById(id)) throw alreadyBound(moduleAlias, fieldName, id, null);
        FileTransferClient client = clients.getIfAvailable();
        if (client == null) throw new PlatformException("file transfer client is not configured");
        return new FileReferenceConfirmationService(client).confirmTemporaryFile(definition, id);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public FileTransferFileMetadata bind(String tenantId, String moduleAlias, String recordId,
                                         String fieldName, String fileId, FileReferenceDefinition definition) {
        FileTransferClient client = clients.getIfAvailable();
        if (client == null) throw new PlatformException("file transfer client is not configured");
        if (!TransactionScopeSupport.isTransactionActive() || !TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("file reference binding requires an active transaction with synchronization");
        }
        FileReferenceOwnership claim = new FileReferenceOwnership();
        claim.setId(required(fileId, "fileId"));
        claim.setTenantId(tenantId);
        claim.setModuleAlias(required(moduleAlias, "moduleAlias"));
        claim.setRecordId(required(recordId, "recordId"));
        claim.setFieldName(required(fieldName, "fieldName"));
        EntityLifecycle.prepareInsert(claim, Instant.now());
        try {
            ownership.insert(claim);
        } catch (RuntimeException failure) {
            if (ConstraintViolationClassifier.classify(failure, DBInfo.Type.POSTGRESQL)
                    .filter(violation -> violation.kind() == ConstraintViolation.Kind.UNIQUE).isPresent()) {
                throw alreadyBound(moduleAlias, fieldName, claim.getId(), failure);
            }
            throw failure;
        }
        FileReferenceConfirmationService confirmation = new FileReferenceConfirmationService(client);
        FileTransferFileMetadata confirmed = confirmation.confirmTemporaryFile(definition, fileId);
        FileTransferFileMetadata metadata;
        try {
            metadata = confirmation.promoteConfirmedFile(confirmed);
        } catch (RuntimeException failure) {
            log.error("File reference promotion outcome is unknown: moduleAlias={}, recordId={}, fieldName={}, fileId={}",
                    moduleAlias, recordId, fieldName, fileId, failure);
            throw failure;
        }
        auditUncommittedPromotion(tenantId, moduleAlias, recordId, fieldName, fileId);
        return metadata;
    }

    private void auditUncommittedPromotion(String tenantId, String moduleAlias, String recordId, String fieldName,
                                           String fileId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            private final HashSet<Object> laterSavepoints = new HashSet<>();
            private boolean savepointRolledBack;

            @Override
            public void savepoint(Object savepoint) {
                laterSavepoints.add(savepoint);
            }

            @Override
            public void savepointRollback(Object savepoint) {
                // Any savepoint predating promotion also encloses its database ownership claim.
                savepointRolledBack |= !laterSavepoints.contains(savepoint);
            }

            @Override
            public void afterCompletion(int status) {
                if (!savepointRolledBack && status == STATUS_COMMITTED) return;
                log.error("File reference was promoted but record save did not complete: tenantId={}, moduleAlias={}, "
                                + "recordId={}, fieldName={}, fileId={}, savepointRolledBack={}, transactionStatus={}",
                        tenantId, moduleAlias, recordId, fieldName, fileId, savepointRolledBack, status);
            }
        });
    }

    private PlatformException alreadyBound(String moduleAlias, String fieldName, String fileId, Throwable cause) {
        return PlatformErrors.conflict(PlatformErrorCodes.FILE_REFERENCE_ALREADY_BOUND,
                "file is already bound to a business reference: " + fileId, cause,
                ErrorScope.module(moduleAlias), Map.of("fieldName", fieldName, "fileId", fileId));
    }

    private String required(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
        return value.trim();
    }
}
