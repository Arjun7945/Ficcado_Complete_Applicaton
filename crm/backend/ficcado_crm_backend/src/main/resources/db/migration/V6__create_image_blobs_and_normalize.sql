-- V6__create_image_blobs_and_normalize.sql
-- Wave 3 (VW-004 / VW-026): Binary storage for item images, eliminating base64 payloads from REST JSON

CREATE TABLE IF NOT EXISTS item_image_blobs (
    id BIGSERIAL PRIMARY KEY,
    item_image_id BIGINT NOT NULL,
    image_type VARCHAR(20) NOT NULL, -- 'FULL' or 'THUMB'
    content_type VARCHAR(100) NOT NULL DEFAULT 'image/jpeg',
    data_bytes BYTEA NOT NULL,
    etag VARCHAR(64) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_image_blob_image FOREIGN KEY (item_image_id) REFERENCES item_images(id) ON DELETE CASCADE,
    CONSTRAINT uq_item_image_blob_type UNIQUE (item_image_id, image_type)
);

CREATE INDEX IF NOT EXISTS idx_image_blobs_lookup ON item_image_blobs(item_image_id, image_type);

-- Migrate any existing base64 image_url rows to item_image_blobs as 'FULL'
INSERT INTO item_image_blobs (item_image_id, image_type, content_type, data_bytes, etag)
SELECT 
    id,
    'FULL',
    COALESCE(NULLIF(regexp_replace(image_url, '^data:([^;]+);.*', '\1'), image_url), 'image/jpeg'),
    decode(regexp_replace(image_url, '^data:[^;]+;base64,', ''), 'base64'),
    md5(decode(regexp_replace(image_url, '^data:[^;]+;base64,', ''), 'base64'))
FROM item_images
WHERE image_url LIKE 'data:%'
ON CONFLICT (item_image_id, image_type) DO NOTHING;

-- Migrate any existing base64 thumbnail_url rows to item_image_blobs as 'THUMB'
INSERT INTO item_image_blobs (item_image_id, image_type, content_type, data_bytes, etag)
SELECT 
    id,
    'THUMB',
    COALESCE(NULLIF(regexp_replace(thumbnail_url, '^data:([^;]+);.*', '\1'), thumbnail_url), 'image/jpeg'),
    decode(regexp_replace(thumbnail_url, '^data:[^;]+;base64,', ''), 'base64'),
    md5(decode(regexp_replace(thumbnail_url, '^data:[^;]+;base64,', ''), 'base64'))
FROM item_images
WHERE thumbnail_url LIKE 'data:%'
ON CONFLICT (item_image_id, image_type) DO NOTHING;

-- Update item_images URLs to point to REST binary streaming endpoints instead of storing base64
UPDATE item_images
SET 
    image_url = '/api/public/items/' || item_id || '/images/' || id || '/full',
    thumbnail_url = '/api/public/items/' || item_id || '/images/' || id || '/thumb'
WHERE image_url LIKE 'data:%' OR thumbnail_url LIKE 'data:%';

