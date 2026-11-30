package net.ximatai.muyun.spring.platform.attachment;

import net.ximatai.muyun.spring.common.exception.PlatformAccessDeniedException;
import net.ximatai.muyun.spring.common.exception.PlatformConfigurationException;
import net.ximatai.muyun.spring.common.exception.PlatformErrorCodes;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.identity.CurrentUserContext;
import net.ximatai.muyun.spring.common.richtext.RichTextDocument;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.common.util.PlatformNameRules;
import net.ximatai.muyun.spring.dynamic.metadata.FileReferenceDefinition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** File lifecycle for rich text. Callers govern the business draft, record and permission. */
@Service
public class RichTextImageService {
    private static final Logger log = LoggerFactory.getLogger(RichTextImageService.class);
    private static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final Duration DRAFT_BINDING_WINDOW = Duration.ofHours(12);
    private static final FileReferenceDefinition IMAGE = new FileReferenceDefinition(
            Set.of("image/png", "image/jpeg", "image/gif", "image/webp"), (long) MAX_BYTES, RichTextDocument.MAX_IMAGES);

    private final ObjectProvider<FileTransferClient> clients;
    private final FileReferenceUploadService uploads;
    private final FileReferenceBindingService bindings;
    private final FileReferenceOwnershipDao ownership;

    public RichTextImageService(ObjectProvider<FileTransferClient> clients,
                                FileReferenceUploadService uploads, FileReferenceBindingService bindings,
                                FileReferenceOwnershipDao ownership) {
        this.clients = clients;
        this.uploads = uploads;
        this.bindings = bindings;
        this.ownership = ownership;
    }

    public String upload(Target target, InputStream stream) {
        byte[] bytes;
        try {
            bytes = stream.readNBytes(MAX_BYTES + 1);
        } catch (IOException exception) {
            throw new PlatformException(PlatformErrorCodes.VALIDATION_FAILED, 400, "Could not receive rich text image");
        }
        if (bytes.length == 0 || bytes.length > MAX_BYTES) throw invalidImage();
        ImageFileFacts image;
        try {
            image = ImageFileFacts.read(bytes);
        } catch (IllegalArgumentException exception) {
            throw invalidImage();
        }
        String mimeType = image.mimeType();
        String filename = "image." + ("image/jpeg".equals(mimeType) ? "jpg" : mimeType.substring("image/".length()));
        String fileId = client().uploadTemporary(filename, mimeType, bytes);
        var request = new FileReferenceUploadRequest(target.moduleAlias(), target.relationCode(), target.fieldName(),
                Map.of("id", target.recordId()), new FileReferenceUploadFile(filename, mimeType, bytes.length),
                FileReferenceUploadIntent.APPEND);
        uploads.recordCompletedExternal(tenantId(), request, fileId, DRAFT_BINDING_WINDOW);
        return fileId;
    }

    /** Checks every new file before promotion. Released references are no longer readable through the record. */
    public void bindChanges(String tenantId, Target draft, Target record, Object previous, Object next) {
        var retained = RichTextDocument.imageFileIds(previous);
        var submitted = RichTextDocument.imageFileIds(next);
        if (retained.equals(submitted)) return;
        if (!Objects.equals(tenantId, tenantId())) throw denied();
        var pending = pendingReleases();
        // A committed release remains exclusive. Only a removal in this transaction can be undone.
        var additions = submitted.stream().filter(id -> !retained.contains(id))
                .filter(id -> !pending.files.contains(new Release(tenantId, record, id))).toList();
        for (String id : additions) {
            uploads.requirePendingExternal(tenantId, draft.read(id));
            bindings.prepare(record.moduleAlias(), record.ownershipField(), id, IMAGE);
        }
        for (String id : additions) {
            bindings.bind(tenantId, record.moduleAlias(), record.recordId(), record.ownershipField(), id, IMAGE);
            uploads.consume(id);
        }
        for (String id : submitted) pending.files.remove(new Release(tenantId, record, id));
        retained.stream().filter(id -> !submitted.contains(id))
                .filter(id -> ownedBy(tenantId, record, id))
                .map(id -> new Release(tenantId, record, id))
                .forEach(pending.files::add);
    }

    private PendingReleases pendingReleases() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("Rich text image binding requires an active synchronized business transaction");
        }
        for (var synchronization : TransactionSynchronizationManager.getSynchronizations()) {
            if (synchronization instanceof PendingReleases pending && pending.owner() == this) return pending;
        }
        var pending = new PendingReleases();
        TransactionSynchronizationManager.registerSynchronization(pending);
        return pending;
    }

    private record Release(String tenantId, Target target, String fileId) {}

    private final class PendingReleases implements TransactionSynchronization {
        private final Set<Release> files = new LinkedHashSet<>();
        private final LinkedHashMap<Object, Set<Release>> savepoints = new LinkedHashMap<>();

        private RichTextImageService owner() { return RichTextImageService.this; }

        @Override
        public void savepoint(Object savepoint) {
            savepoints.put(savepoint, Set.copyOf(files));
        }

        @Override
        public void savepointRollback(Object savepoint) {
            // An enclosing savepoint opened before registration predates every queued release.
            files.clear();
            files.addAll(savepoints.getOrDefault(savepoint, Set.of()));
            while (!savepoints.isEmpty() && !savepoints.lastEntry().getKey().equals(savepoint)) {
                savepoints.pollLastEntry();
            }
        }

        @Override
        public void afterCommit() {
            if (files.isEmpty()) return;
            var client = clients.getIfAvailable();
            for (var file : files) {
                try (var scope = TenantContext.use(file.tenantId())) {
                    if (client == null) throw unavailable();
                    client.delete(file.fileId());
                } catch (RuntimeException exception) {
                    log.error("Could not delete released rich text image: tenantId={}, moduleAlias={}, recordId={}, fileId={}",
                            file.tenantId(), file.target().moduleAlias(), file.target().recordId(), file.fileId(), exception);
                }
            }
        }
    }

    public Content readPending(Target draft, String fileId) {
        String tenantId = tenantId();
        String uploader = uploads.requirePendingUploader(tenantId, draft.read(fileId));
        var content = client().readContent(fileId, MAX_BYTES);
        if (!content.metadata().temporary() || !uploader.equals(content.uploaderUserId())
                || content.tenantId() == null || content.tenantId().isBlank()
                || tenantId != null && !tenantId.equals(content.tenantId())) throw denied();
        return checkedContent(fileId, content);
    }

    public Content readBound(String tenantId, Target record, Object storedDocument, String fileId) {
        return authorizeBound(tenantId, record, storedDocument, fileId).get();
    }

    /** Captures authorized ownership and document membership before remote I/O. */
    public Supplier<Content> authorizeBound(String tenantId, Target record, Object storedDocument, String fileId) {
        if (!Objects.equals(tenantId, tenantId()) || !RichTextDocument.imageFileIds(storedDocument).contains(fileId)
                || !ownedBy(tenantId, record, fileId)) throw denied();
        var userId = CurrentUserContext.currentUser().orElseThrow(RichTextImageService::denied).userId();
        return () -> {
            if (!Objects.equals(tenantId, tenantId())
                    || CurrentUserContext.currentUser().filter(user -> userId.equals(user.userId())).isEmpty()) throw denied();
            return checkedContent(fileId, client().readContent(fileId, MAX_BYTES));
        };
    }

    private boolean ownedBy(String tenantId, Target record, String fileId) {
        var owner = ownership.findById(fileId);
        return owner != null && Objects.equals(owner.getTenantId(), tenantId)
                && record.moduleAlias().equals(owner.getModuleAlias())
                && record.recordId().equals(owner.getRecordId()) && record.ownershipField().equals(owner.getFieldName());
    }

    private Content checkedContent(String fileId, FileTransferClient.Content content) {
        var metadata = content.metadata();
        if (!fileId.equals(metadata.fileId())) throw denied();
        validateImage(metadata.mimeType(), metadata.sizeBytes());
        if (content.bytes().length != metadata.sizeBytes()) {
            throw new PlatformException(PlatformErrorCodes.VALIDATION_FAILED, 502, "Could not read rich text image");
        }
        return new Content(metadata.mimeType(), content.bytes());
    }

    private FileTransferClient client() {
        var client = clients.getIfAvailable();
        if (client == null) throw unavailable();
        return client;
    }

    private static String tenantId() {
        return TenantContext.currentTenantId().orElse(null);
    }

    private static void validateImage(String mimeType, long size) {
        if (mimeType == null || !IMAGE.allowedMediaTypes().contains(mimeType) || size < 1 || size > MAX_BYTES) {
            throw invalidImage();
        }
    }

    private static PlatformException invalidImage() {
        return new PlatformException(PlatformErrorCodes.VALIDATION_FAILED, 400, "Unsupported rich text image type or size");
    }

    private static PlatformConfigurationException unavailable() {
        return new PlatformConfigurationException("Rich text image storage is not configured");
    }

    private static PlatformAccessDeniedException denied() {
        return new PlatformAccessDeniedException("Image is not associated with the authorized rich text");
    }

    public record Target(String moduleAlias, String relationCode, String recordId, String fieldName) {
        public Target {
            moduleAlias = PlatformNameRules.requireModuleAlias(moduleAlias);
            if (recordId == null || !recordId.matches("[A-Za-z0-9_-]{1,64}") || fieldName == null
                    || !fieldName.matches("[A-Za-z0-9_]{1,128}")) {
                throw new IllegalArgumentException("Rich text images require a valid draft or record id and field name");
            }
        }

        private String ownershipField() {
            if (relationCode == null) return fieldName;
            String scoped = relationCode + "." + fieldName;
            return scoped.length() <= 128 ? scoped : "rich-text." +
                    java.util.UUID.nameUUIDFromBytes(scoped.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }

        FileReferenceReadRequest read(String fileId) {
            if (fileId == null || !fileId.matches("[A-Za-z0-9_-]{1,64}")) throw denied();
            return new FileReferenceReadRequest(moduleAlias, relationCode, fieldName, Map.of("id", recordId),
                    fileId, FileTransferOperation.PREVIEW);
        }
    }

    public record Content(String mimeType, byte[] bytes) {}
}
