package com.aps.ficcado_crm_backend.entity;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;

/**
 * Binary blob storage for item images in PostgreSQL bytea.
 *
 * Implements Owner Decision Q4: Images remain stored in PostgreSQL for now,
 * separated from the metadata in item_images to avoid payload bloat.
 * Pluggable ImageStorageService interface allows future seamless swap to Cloudflare R2.
 */
@Entity
@Table(
    name = "item_image_blobs",
    uniqueConstraints = {
        @UniqueConstraint(name = "uq_item_image_blob_type", columnNames = {"item_image_id", "image_type"})
    },
    indexes = {
        @Index(name = "idx_image_blobs_lookup", columnList = "item_image_id, image_type")
    }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ItemImageBlob {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "item_image_id", nullable = false)
    private Long itemImageId;

    /** "FULL" or "THUMB" */
    @Column(name = "image_type", nullable = false, length = 20)
    private String imageType;

    @Column(name = "content_type", nullable = false, length = 100)
    @Builder.Default
    private String contentType = "image/jpeg";

    @Column(name = "data_bytes", nullable = false)
    private byte[] dataBytes;

    @Column(name = "etag", nullable = false, length = 64)
    private String etag;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}

