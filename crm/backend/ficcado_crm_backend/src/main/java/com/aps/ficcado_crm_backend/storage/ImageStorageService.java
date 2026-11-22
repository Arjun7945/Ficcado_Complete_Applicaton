package com.aps.ficcado_crm_backend.storage;

import java.util.Optional;

/**
 * Pluggable Image Storage Interface.
 *
 * Provides storage abstraction enabling PostgreSQL bytea storage (default per Decision Q4)
 * to be swapped with Cloudflare R2 or other object stores in the future without
 * altering controllers, REST API contracts, or storefront frontend clients.
 */
public interface ImageStorageService {

    void storeImageBlobs(Long itemImageId, byte[] fullBytes, String fullMime, byte[] thumbBytes, String thumbMime);

    Optional<StoredImageData> retrieveImage(Long itemImageId, String imageType);

    Optional<StoredImageData> retrieveCoverThumbnail(Long itemId);

    void deleteImageBlobs(Long itemImageId);

    record StoredImageData(byte[] data, String contentType, String etag) {}
}

