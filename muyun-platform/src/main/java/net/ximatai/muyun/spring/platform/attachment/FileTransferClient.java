package net.ximatai.muyun.spring.platform.attachment;

import java.io.InputStream;

/**
 * Trusted backend client for the configured file-transfer provider.
 *
 * <p>It centralises provider response parsing and transport failures.  It does
 * not create a platform-side file asset or hide cross-service transaction
 * boundaries: callers must still decide when their own business record is
 * persisted and how a later compensation is handled.</p>
 */
public interface FileTransferClient {
    FileTransferFileMetadata readMetadata(String fileId);

    /** Authoritative temporary-upload identity; providers unable to attest it must fail closed. */
    default FileTransferUploadFacts readUploadFacts(String fileId) {
        throw new UnsupportedOperationException("file transfer upload provenance is not configured");
    }

    FileTransferFileMetadata promote(String fileId);

    /** Stores one file already validated by the platform, without exposing a provider credential. */
    default String uploadTemporary(String filename, String mimeType, byte[] bytes) {
        throw new UnsupportedOperationException("server-side file upload is not configured");
    }

    /** Reads authoritative metadata and bounded content within one total remote deadline. */
    default Content readContent(String fileId, int maxBytes) {
        throw new UnsupportedOperationException("bounded file transfer content access is not configured");
    }

    record Content(FileTransferFileMetadata metadata, String uploaderUserId, String tenantId, byte[] bytes) {}

    /**
     * Opens a trusted, short-lived backend download stream for an already
     * governed file. Callers must close the returned stream.
     *
     * <p>This deliberately exposes content rather than a provider URL or an
     * access token, so business integrations never inherit browser transport
     * credentials.</p>
     */
    default InputStream openContent(String fileId) {
        throw new UnsupportedOperationException("file transfer content access is not configured");
    }

    default void delete(String fileId) {
        throw new UnsupportedOperationException("file transfer delete is not configured");
    }
}
