package com.aps.ficcado_crm_backend.repository;

import com.aps.ficcado_crm_backend.entity.ItemImageBlob;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ItemImageBlobRepository extends JpaRepository<ItemImageBlob, Long> {

    Optional<ItemImageBlob> findByItemImageIdAndImageType(Long itemImageId, String imageType);

    void deleteByItemImageId(Long itemImageId);

    @Query("""
        SELECT b FROM ItemImageBlob b
        JOIN ItemImage img ON b.itemImageId = img.id
        WHERE img.item.id = :itemId AND b.imageType = 'THUMB'
        ORDER BY img.displayOrder ASC
        LIMIT 1
    """)
    Optional<ItemImageBlob> findCoverThumbnailByItemId(Long itemId);
}

