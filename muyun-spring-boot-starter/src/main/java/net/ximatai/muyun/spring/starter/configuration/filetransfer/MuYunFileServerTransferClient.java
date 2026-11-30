package net.ximatai.muyun.spring.starter.configuration.filetransfer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.platform.attachment.FileTransferAccess;
import net.ximatai.muyun.spring.platform.attachment.FileTransferClient;
import net.ximatai.muyun.spring.platform.attachment.FileTransferFileMetadata;
import net.ximatai.muyun.spring.platform.attachment.FileTransferOperation;
import net.ximatai.muyun.spring.platform.attachment.FileTransferUploadFacts;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Instant;
import java.time.Duration;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Official backend client for MuYunFileServer's public, token-protected API.
 * Browser URLs are never reused here; each server call receives its own
 * least-privilege credential from {@link MuYunFileServerTransferAccessService}.
 */
final class MuYunFileServerTransferClient implements FileTransferClient {
    private static final Duration TRANSFER_TIMEOUT = Duration.ofSeconds(15);
    private static final int MAX_METADATA_BYTES = 64 * 1024;
    private final MuYunFileServerTransferAccessService accessService;
    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final Duration transferTimeout;
    private final HttpClient contentHttpClient = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(5)).build();

    MuYunFileServerTransferClient(MuYunFileServerTransferAccessService accessService,
                                  RestClient restClient,
                                  ObjectMapper objectMapper) {
        this(accessService, restClient, objectMapper, TRANSFER_TIMEOUT);
    }

    MuYunFileServerTransferClient(MuYunFileServerTransferAccessService accessService, RestClient restClient,
                                  ObjectMapper objectMapper, Duration transferTimeout) {
        this.accessService = accessService;
        this.restClient = restClient;
        this.objectMapper = objectMapper;
        this.transferTimeout = transferTimeout;
    }

    @Override
    public FileTransferFileMetadata readMetadata(String fileId) {
        return metadata(accessService.issueMetadataAccess(fileId), FileTransferOperation.METADATA);
    }

    @Override
    public FileTransferUploadFacts readUploadFacts(String fileId) {
        JsonNode source = metadataNode(accessService.issueMetadataAccess(fileId), FileTransferOperation.METADATA);
        String uploader = text(source, "uploadedBy");
        String tenant = text(source, "tenantId");
        if (!source.path("uploadedBy").isTextual() || !source.path("tenantId").isTextual()
                || uploader == null || uploader.isBlank() || tenant == null || tenant.isBlank()) {
            throw new PlatformException("file server returned no authoritative upload identity");
        }
        return new FileTransferUploadFacts(toMetadata(source, fileId), uploader, tenant);
    }

    @Override
    public FileTransferFileMetadata promote(String fileId) {
        return metadata(accessService.issuePromoteAccess(fileId), FileTransferOperation.PROMOTE);
    }

    @Override
    public String uploadTemporary(String filename, String mimeType, byte[] bytes) {
        var access = accessService.issueUploadAccess();
        String boundary = "muyun-" + UUID.randomUUID();
        // The originating platform capability supplies a verified MIME type and canonical filename.
        if (!filename.matches("[A-Za-z0-9._-]{1,64}") || !mimeType.matches("image/[a-z]+")) {
            throw new IllegalArgumentException("Invalid server-side image upload headers");
        }
        byte[] header = ("--" + boundary + "\r\nContent-Disposition: form-data; name=\"files\"; filename=\""
                + filename + "\"\r\nContent-Type: " + mimeType + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
        byte[] footer = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII);
        var request = HttpRequest.newBuilder(URI.create(access.url()))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.concat(HttpRequest.BodyPublishers.ofByteArray(header),
                        HttpRequest.BodyPublishers.ofByteArray(bytes), HttpRequest.BodyPublishers.ofByteArray(footer))).build();
        JsonNode items = data(sendBounded(request, "upload", MAX_METADATA_BYTES, deadline()), "upload").path("items");
        if (!items.isArray() || items.size() != 1) throw new PlatformException("file server returned an invalid upload response");
        JsonNode item = items.get(0);
        String id = item.path("id").textValue();
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,64}") || !item.path("temporary").asBoolean(false)
                || !mimeType.equals(item.path("mimeType").textValue()) || item.path("sizeBytes").asLong(-1) != bytes.length) {
            throw new PlatformException("file server did not confirm a matching temporary image");
        }
        return id;
    }

    @Override
    public Content readContent(String fileId, int maxBytes) {
        long deadline = deadline();
        var source = readBoundedMetadata(fileId, deadline);
        var metadata = toMetadata(source, fileId);
        if (metadata.sizeBytes() < 1 || metadata.sizeBytes() > maxBytes) {
            throw new PlatformException("file server content is outside the download size limit for file: " + fileId);
        }
        var access = accessService.issueDownloadAccess(fileId);
        var request = HttpRequest.newBuilder(URI.create(access.url())).GET().build();
        return new Content(metadata, source.path("uploadedBy").textValue(), source.path("tenantId").textValue(),
                sendBounded(request, "download", (int) metadata.sizeBytes(), deadline));
    }

    private long deadline() {
        return System.nanoTime() + transferTimeout.toNanos();
    }

    private JsonNode readBoundedMetadata(String fileId, long deadline) {
        var access = accessService.issueMetadataAccess(fileId);
        var request = HttpRequest.newBuilder(URI.create(access.url())).GET().build();
        return data(sendBounded(request, "metadata", MAX_METADATA_BYTES, deadline), "metadata");
    }

    private JsonNode data(byte[] bytes, String operation) {
        try {
            return requiredData(objectMapper.readTree(bytes));
        } catch (IOException exception) {
            throw new PlatformException("file server returned invalid " + operation + " data");
        }
    }

    private byte[] sendBounded(HttpRequest request, String operation, int maxBytes, long deadline) {
        var response = contentHttpClient.sendAsync(request, info -> new BoundedBody(maxBytes));
        try {
            var result = response.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            if (result.statusCode() / 100 != 2) {
                throw new PlatformException("file server " + operation + " request failed, HTTP " + result.statusCode());
            }
            return result.body();
        } catch (InterruptedException exception) {
            response.cancel(true);
            Thread.currentThread().interrupt();
            throw new PlatformException("file server " + operation + " request was interrupted");
        } catch (TimeoutException exception) {
            response.cancel(true);
            throw new PlatformException("file server " + operation + " request timed out");
        } catch (ExecutionException exception) {
            throw new PlatformException("file server " + operation + " request failed");
        }
    }

    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final ByteBuffer bytes;
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;

        private BoundedBody(int limit) {
            bytes = ByteBuffer.allocate(limit);
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(1);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (buffer.remaining() > bytes.remaining()) {
                    subscription.cancel();
                    result.completeExceptionally(new IOException("File server response exceeded its byte limit"));
                    return;
                }
                bytes.put(buffer);
            }
            subscription.request(1);
        }

        @Override
        public void onError(Throwable error) {
            result.completeExceptionally(error);
        }

        @Override
        public void onComplete() {
            result.complete(bytes.hasRemaining() ? Arrays.copyOf(bytes.array(), bytes.position()) : bytes.array());
        }
    }

    @Override
    public InputStream openContent(String fileId) {
        FileTransferAccess access = accessService.issueDownloadAccess(fileId);
        if (access.operation() != FileTransferOperation.DOWNLOAD) {
            throw new IllegalStateException("unexpected file transfer access operation: " + access.operation());
        }
        try {
            HttpResponse<InputStream> response = contentHttpClient.send(
                    HttpRequest.newBuilder(URI.create(access.url())).GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() / 100 != 2) {
                response.body().close();
                throw new PlatformException("file server download request failed for file: " + access.fileId()
                        + ", HTTP " + response.statusCode());
            }
            return response.body();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new PlatformException("file server download request was interrupted for file: " + access.fileId());
        } catch (java.io.IOException | IllegalArgumentException exception) {
            throw new PlatformException("file server download request failed for file: " + access.fileId());
        }
    }

    @Override
    public void delete(String fileId) {
        FileTransferAccess access = accessService.issueDeleteAccess(fileId);
        if (access.operation() != FileTransferOperation.DELETE) {
            throw new IllegalStateException("unexpected file transfer access operation: " + access.operation());
        }
        try {
            String responseBody = restClient.delete().uri(access.url()).retrieve().body(String.class);
            JsonNode data = requiredData(objectMapper.readTree(responseBody));
            if (!access.fileId().equals(data.path("id").textValue()) || !"DELETED".equals(data.path("status").textValue())) {
                throw new PlatformException("file server delete response does not confirm requested file");
            }
        } catch (RestClientException | java.io.IOException | IllegalArgumentException exception) {
            throw new PlatformException("file server delete request failed for file: " + access.fileId());
        }
    }

    private FileTransferFileMetadata metadata(FileTransferAccess access, FileTransferOperation expectedOperation) {
        return toMetadata(metadataNode(access, expectedOperation), access.fileId());
    }

    private JsonNode metadataNode(FileTransferAccess access, FileTransferOperation expectedOperation) {
        if (access.operation() != expectedOperation) {
            throw new IllegalStateException("unexpected file transfer access operation: " + access.operation());
        }
        try {
            String responseBody = switch (expectedOperation) {
                case METADATA -> restClient.get().uri(access.url()).retrieve().body(String.class);
                case PROMOTE -> restClient.post().uri(access.url()).retrieve().body(String.class);
                default -> throw new IllegalArgumentException("unsupported metadata operation: " + expectedOperation);
            };
            JsonNode response = objectMapper.readTree(responseBody);
            JsonNode data = requiredData(response);
            JsonNode metadata = expectedOperation == FileTransferOperation.PROMOTE
                    ? requiredFirstItem(data)
                    : data;
            return metadata;
        } catch (RestClientException | java.io.IOException | IllegalArgumentException exception) {
            throw new PlatformException("file server " + expectedOperation.name().toLowerCase()
                    + " request failed for file: " + access.fileId());
        }
    }

    private JsonNode requiredData(JsonNode response) {
        JsonNode data = response == null ? null : response.get("data");
        if (data == null || data.isNull()) {
            throw new PlatformException("file server returned no data");
        }
        return data;
    }

    private JsonNode requiredFirstItem(JsonNode response) {
        JsonNode items = response.get("items");
        if (items == null || !items.isArray() || items.isEmpty()) {
            throw new PlatformException("file server promote response contains no file metadata");
        }
        return items.get(0);
    }

    private FileTransferFileMetadata toMetadata(JsonNode source, String expectedFileId) {
        String fileId = text(source, "id");
        if (!expectedFileId.equals(fileId)) {
            throw new PlatformException("file server response does not match requested file");
        }
        long sizeBytes = source.path("sizeBytes").asLong(-1);
        if (sizeBytes < 0) {
            throw new PlatformException("file server returned invalid file size for: " + fileId);
        }
        Integer imageWidth = imageDimension(source, "imageWidth");
        Integer imageHeight = imageDimension(source, "imageHeight");
        if ((imageWidth == null) != (imageHeight == null)) {
            throw new PlatformException("file server returned incomplete image dimensions for: " + fileId);
        }
        JsonNode temporary = source.get("temporary");
        if (temporary == null || !temporary.isBoolean()) {
            throw new PlatformException("file server returned no reliable temporary state for: " + fileId);
        }
        return new FileTransferFileMetadata(fileId, text(source, "originalFilename"), text(source, "extension"),
                text(source, "mimeType"), sizeBytes, text(source, "sha256"), text(source, "status"),
                temporary.booleanValue(), instant(source, "uploadedAt"), imageWidth, imageHeight);
    }

    private Integer imageDimension(JsonNode source, String name) {
        JsonNode value = source.get(name);
        if (value == null || value.isNull()) return null;
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() <= 0) {
            throw new PlatformException("file server returned invalid image dimension: " + name);
        }
        return value.intValue();
    }

    private String text(JsonNode source, String field) {
        JsonNode value = source.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private Instant instant(JsonNode source, String field) {
        String value = text(source, field);
        try {
            return value == null || value.isBlank() ? null : Instant.parse(value);
        } catch (java.time.format.DateTimeParseException invalid) {
            throw new PlatformException("file server returned invalid timestamp");
        }
    }
}
