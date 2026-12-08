package com.aps.ficcado_crm_backend.mapper;

import com.aps.ficcado_crm_backend.dto.ItemDto.ItemImageDto;
import com.aps.ficcado_crm_backend.dto.ItemDto.ItemResponse;
import com.aps.ficcado_crm_backend.entity.Item;
import com.aps.ficcado_crm_backend.entity.ItemColor;
import com.aps.ficcado_crm_backend.entity.ItemImage;
import com.aps.ficcado_crm_backend.entity.ItemSize;
import com.aps.ficcado_crm_backend.entity.ItemTag;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;

@Component
public class ItemMapper {

    private final MediaUrls mediaUrls;

    public ItemMapper(MediaUrls mediaUrls) {
        this.mediaUrls = mediaUrls;
    }

    public ItemImageDto toImageDto(ItemImage img) {
        if (img == null) return null;
        return new ItemImageDto(
                img.getId(),
                mediaUrls.absolute(img.getImageUrl()),
                mediaUrls.absolute(img.getThumbnailUrl()),
                img.getCaption(),
                img.getDisplayOrder()
        );
    }

    public List<ItemImageDto> toImageDtoList(List<ItemImage> images) {
        if (images == null) return Collections.emptyList();
        return images.stream().map(this::toImageDto).toList();
    }

    public ItemResponse toResponse(Item item) {
        if (item == null) return null;

        String coverUrl = (item.getImages() != null && !item.getImages().isEmpty())
                ? item.getImages().stream()
                .min((a, b) -> Integer.compare(
                        a.getDisplayOrder() != null ? a.getDisplayOrder() : 99,
                        b.getDisplayOrder() != null ? b.getDisplayOrder() : 99))
                .map(ItemImage::getThumbnailUrl)
                .map(mediaUrls::absolute)
                .orElse(null)
                : null;

        List<ItemImageDto> imageDtos = toImageDtoList(item.getImages());

        List<String> sizes = item.getSizes() != null
                ? item.getSizes().stream().map(ItemSize::getSize).sorted().toList()
                : Collections.emptyList();

        List<String> colors;
        try {
            colors = item.getColors() != null
                    ? item.getColors().stream().map(ItemColor::getColorHex).toList()
                    : Collections.emptyList();
        } catch (org.hibernate.LazyInitializationException e) {
            colors = Collections.emptyList();
        }

        List<String> tags;
        try {
            tags = item.getTags() != null
                    ? item.getTags().stream().map(ItemTag::getTag).toList()
                    : Collections.emptyList();
        } catch (org.hibernate.LazyInitializationException e) {
            tags = Collections.emptyList();
        }

        return new ItemResponse(
                item.getId(),
                item.getItemName(),
                item.getItemType(),
                item.getPriceOfItem(),
                item.getCostPrice(),
                item.getCurrentStatus() != null ? item.getCurrentStatus().name() : null,
                sizes,
                coverUrl,
                item.getAverageRating() != null ? item.getAverageRating() : BigDecimal.ZERO,
                item.getReviewCount() != null ? item.getReviewCount() : 0,
                imageDtos,
                item.getDescription(),
                colors,
                tags,
                item.getVersion()
        );
    }
}
