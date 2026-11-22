package com.aps.ficcado_crm_backend.service;

import com.aps.ficcado_crm_backend.entity.Admin;
import com.aps.ficcado_crm_backend.entity.Item;
import com.aps.ficcado_crm_backend.entity.ItemImage;
import com.aps.ficcado_crm_backend.repository.ItemImageRepository;
import com.aps.ficcado_crm_backend.repository.ItemRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Service for managing item images stored in Cloudflare R2.
 *
 * Upload behaviour:
 *   - Max 10 images per item
 *   - Each upload generates a full-resolution and a thumbnail in R2
 *   - display_order is assigned as (current max + 1); position 1 is the cover image
 *
 * Reorder: admin supplies the full ordered list of image IDs; display_order is
 * re-assigned 1…N in that sequence.
 *
 * Delete: removes the R2 objects (full + thumbnail) and the item_images row.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ItemImageService {

    private static final int MAX_IMAGES_PER_ITEM = 10;

    private final ItemImageRepository itemImageRepository;
    private final ItemRepository itemRepository;
    private final MediaStorageService mediaStorageService;
    private final ActivityLogService activityLogService;
    private final com.aps.ficcado_crm_backend.storage.ImageStorageService imageStorageService;
    private final PublicProductService publicProductService;

    // ── Upload ────────────────────────────────────────────────────────────────

    @Transactional
    public ItemImage uploadImage(Long itemId, MultipartFile file, String caption,
                                 Admin uploadedBy) throws IOException {
        Item item = itemRepository.findById(itemId)
                .orElseThrow(() -> new IllegalArgumentException("Item not found: " + itemId));

        int currentCount = itemImageRepository.countByItemId(itemId);
        if (currentCount >= MAX_IMAGES_PER_ITEM) {
            throw new IllegalStateException(
                "Item already has " + currentCount + " images. Maximum is " + MAX_IMAGES_PER_ITEM + ".");
        }

        int nextOrder = itemImageRepository.findMaxDisplayOrderByItemId(itemId) + 1;

        String fullUrl;
        String thumbUrl;

        if (mediaStorageService.isR2Configured()) {
            String context = "items/" + itemId;
            MediaStorageService.UploadResult result = mediaStorageService.uploadImage(file, context);
            fullUrl = result.imageUrl();
            thumbUrl = result.thumbnailUrl();

            ItemImage image = ItemImage.builder()
                    .item(item)
                    .imageUrl(fullUrl)
                    .thumbnailUrl(thumbUrl)
                    .caption(caption)
                    .displayOrder(nextOrder)
                    .uploadedBy(uploadedBy)
                    .build();

            ItemImage saved = itemImageRepository.save(image);
            publicProductService.evictProductCache(itemId);
            activityLogService.log(uploadedBy, "CREATE", "ITEMS", "item_images",
                    itemId.toString(), "Image uploaded for item: " + item.getItemName());
            return saved;
        } else {
            // Decision Q4: Database binary storage
            MediaStorageService.ProcessedImage processed = mediaStorageService.processImage(file);

            ItemImage image = ItemImage.builder()
                    .item(item)
                    .imageUrl("pending")
                    .thumbnailUrl("pending")
                    .caption(caption)
                    .displayOrder(nextOrder)
                    .uploadedBy(uploadedBy)
                    .build();

            ItemImage saved = itemImageRepository.save(image);

            fullUrl = "/api/public/items/" + itemId + "/images/" + saved.getId() + "/full";
            thumbUrl = "/api/public/items/" + itemId + "/images/" + saved.getId() + "/thumb";
            saved.setImageUrl(fullUrl);
            saved.setThumbnailUrl(thumbUrl);

            imageStorageService.storeImageBlobs(saved.getId(), processed.fullBytes(), processed.fullMime(),
                    processed.thumbBytes(), processed.thumbMime());

            saved = itemImageRepository.save(saved);
            publicProductService.evictProductCache(itemId);
            activityLogService.log(uploadedBy, "CREATE", "ITEMS", "item_images",
                    itemId.toString(), "Image uploaded for item: " + item.getItemName());
            return saved;
        }
    }

    // ── Reorder ───────────────────────────────────────────────────────────────

    /**
     * Re-assign display_order to match the caller-supplied ordered list of image IDs.
     * The first ID in the list becomes display_order=1 (cover image).
     *
     * @param itemId          the item whose images are being reordered
     * @param orderedImageIds image IDs in the desired display order
     */
    @Transactional
    public List<ItemImage> reorderImages(Long itemId, List<Long> orderedImageIds, Admin admin) {
        List<ItemImage> images = itemImageRepository.findByItemIdOrderByDisplayOrderAsc(itemId);
        Set<Long> validIds = images.stream().map(ItemImage::getId).collect(Collectors.toSet());

        // Validate that all supplied IDs belong to this item
        orderedImageIds.stream()
                .filter(id -> !validIds.contains(id))
                .findFirst()
                .ifPresent(invalidId -> {
                    throw new IllegalArgumentException(
                            "Image ID " + invalidId + " does not belong to item " + itemId);
                });

        // Re-assign display_order based on position in the supplied list
        Map<Long, ItemImage> imageById = images.stream()
                .collect(Collectors.toMap(ItemImage::getId, Function.identity()));
        IntStream.range(0, orderedImageIds.size())
                .forEach(i -> {
                    ItemImage img = imageById.get(orderedImageIds.get(i));
                    if (img != null) {
                        img.setDisplayOrder(i + 1);
                    }
                });

        List<ItemImage> savedList = itemImageRepository.saveAll(images);
        publicProductService.evictProductCache(itemId);
        return savedList;
    }

    // ── Delete ────────────────────────────────────────────────────────────────

    @Transactional
    public void deleteImage(Long imageId, Admin admin) {
        ItemImage image = itemImageRepository.findById(imageId)
                .orElseThrow(() -> new IllegalArgumentException("Image not found: " + imageId));

        Long itemId = image.getItem().getId();

        // Delete blobs from DB if any
        imageStorageService.deleteImageBlobs(imageId);

        // Delete from R2 if configured
        mediaStorageService.deleteImage(image.getImageUrl(), image.getThumbnailUrl());
        itemImageRepository.delete(image);

        // Re-number remaining images to close gaps
        resequenceAfterDelete(itemId);
        publicProductService.evictProductCache(itemId);

        activityLogService.log(admin, "DELETE", "ITEMS", "item_images",
                itemId.toString(), "Image deleted for item ID: " + itemId);
    }

    // ── Queries ───────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<ItemImage> getImagesForItem(Long itemId) {
        return itemImageRepository.findByItemIdOrderByDisplayOrderAsc(itemId);
    }

    /**
     * Get the cover (position-1) image URL for an item, or null if no images.
     * Used to render thumbnails across the CRM wherever items are referenced.
     */
    @Transactional(readOnly = true)
    public String getCoverThumbnailUrl(Long itemId) {
        return itemImageRepository.findByItemIdOrderedByDisplayOrder(itemId)
                .stream()
                .findFirst()
                .map(ItemImage::getThumbnailUrl)
                .orElse(null);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /** Re-number display_order sequentially after a deletion to close gaps. */
    private void resequenceAfterDelete(Long itemId) {
        List<ItemImage> remaining = itemImageRepository.findByItemIdOrderByDisplayOrderAsc(itemId);
        IntStream.range(0, remaining.size())
                .forEach(i -> remaining.get(i).setDisplayOrder(i + 1));
        itemImageRepository.saveAll(remaining);
    }
}
