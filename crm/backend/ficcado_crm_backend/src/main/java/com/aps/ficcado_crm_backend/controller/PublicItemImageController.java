package com.aps.ficcado_crm_backend.controller;

import com.aps.ficcado_crm_backend.entity.ItemImage;
import com.aps.ficcado_crm_backend.repository.ItemImageRepository;
import com.aps.ficcado_crm_backend.storage.ImageStorageService;
import com.aps.ficcado_crm_backend.storage.ImageStorageService.StoredImageData;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Optional;

/**
 * Public Item Image Streaming Controller (VW-004 & VW-026).
 *
 * Serves binary image blobs directly with HTTP caching headers:
 * - Cache-Control: public, max-age=86400, stale-while-revalidate=604800
 * - ETag: W/"<etag>"
 * - Conditional 304 Not Modified evaluation via If-None-Match
 * - Cross-item image IDOR defense (validates imageId belongs to itemId)
 * - Uniform route compatibility: both /thumb and /thumbnail are supported
 */
@Slf4j
@RestController
@RequestMapping("/api/public")
@Tag(name = "Public Item Images")
@RequiredArgsConstructor
public class PublicItemImageController {

    private final ImageStorageService imageStorageService;
    private final ItemImageRepository itemImageRepository;

    private static final String CACHE_CONTROL_VALUE = "public, max-age=86400, stale-while-revalidate=604800";

    @GetMapping(value = {
            "/items/{itemId}/thumbnail", "/items/{itemId}/thumb",
            "/products/{itemId}/thumbnail", "/products/{itemId}/thumb"
    })
    @Operation(summary = "Stream primary thumbnail image for an item")
    public ResponseEntity<byte[]> getItemThumbnail(
            @PathVariable Long itemId,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {

        Optional<StoredImageData> opt = imageStorageService.retrieveCoverThumbnail(itemId);
        if (opt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        return buildImageResponse(opt.get(), ifNoneMatch);
    }

    @GetMapping(value = {
            "/items/{itemId}/images/{imageId}/full",
            "/products/{itemId}/images/{imageId}/full"
    })
    @Operation(summary = "Stream full-resolution image binary for an item image with IDOR check")
    public ResponseEntity<byte[]> getFullImage(
            @PathVariable Long itemId,
            @PathVariable Long imageId,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {

        // Cross-item IDOR validation: imageId must belong to itemId
        Optional<ItemImage> imgOpt = itemImageRepository.findById(imageId);
        if (imgOpt.isEmpty() || !imgOpt.get().getItem().getId().equals(itemId)) {
            log.warn("Image IDOR check failed: imageId {} does not belong to itemId {}", imageId, itemId);
            return ResponseEntity.notFound().build();
        }

        Optional<StoredImageData> opt = imageStorageService.retrieveImage(imageId, "FULL");
        if (opt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        return buildImageResponse(opt.get(), ifNoneMatch);
    }

    @GetMapping(value = {
            "/items/{itemId}/images/{imageId}/thumb", "/items/{itemId}/images/{imageId}/thumbnail",
            "/products/{itemId}/images/{imageId}/thumb", "/products/{itemId}/images/{imageId}/thumbnail"
    })
    @Operation(summary = "Stream thumbnail image binary for an item image with IDOR check")
    public ResponseEntity<byte[]> getThumbImage(
            @PathVariable Long itemId,
            @PathVariable Long imageId,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch) {

        // Cross-item IDOR validation: imageId must belong to itemId
        Optional<ItemImage> imgOpt = itemImageRepository.findById(imageId);
        if (imgOpt.isEmpty() || !imgOpt.get().getItem().getId().equals(itemId)) {
            log.warn("Image IDOR check failed: imageId {} does not belong to itemId {}", imageId, itemId);
            return ResponseEntity.notFound().build();
        }

        Optional<StoredImageData> opt = imageStorageService.retrieveImage(imageId, "THUMB");
        if (opt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        return buildImageResponse(opt.get(), ifNoneMatch);
    }

    private ResponseEntity<byte[]> buildImageResponse(StoredImageData imageData, String ifNoneMatch) {
        String etagValue = "W/\"" + imageData.etag() + "\"";

        // Conditional 304 check
        if (ifNoneMatch != null) {
            String cleanHeader = ifNoneMatch.trim();
            if (cleanHeader.equals(etagValue) || cleanHeader.equals("\"" + imageData.etag() + "\"") || cleanHeader.equals(imageData.etag())) {
                return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                        .header(HttpHeaders.ETAG, etagValue)
                        .header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL_VALUE)
                        .build();
            }
        }

        MediaType mediaType = MediaType.IMAGE_JPEG;
        if (imageData.contentType() != null && !imageData.contentType().isBlank()) {
            try {
                mediaType = MediaType.parseMediaType(imageData.contentType());
            } catch (Exception e) {
                log.debug("Unparseable contentType {}, fallback to image/jpeg", imageData.contentType());
            }
        }

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL_VALUE)
                .header(HttpHeaders.ETAG, etagValue)
                .contentType(mediaType)
                .body(imageData.data());
    }
}

