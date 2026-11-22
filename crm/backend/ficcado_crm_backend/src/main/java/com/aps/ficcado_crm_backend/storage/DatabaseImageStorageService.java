package com.aps.ficcado_crm_backend.storage;

import com.aps.ficcado_crm_backend.entity.ItemImageBlob;
import com.aps.ficcado_crm_backend.repository.ItemImageBlobRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.DigestUtils;

import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class DatabaseImageStorageService implements ImageStorageService {

    private final ItemImageBlobRepository blobRepository;

    @Override
    @Transactional
    public void storeImageBlobs(Long itemImageId, byte[] fullBytes, String fullMime, byte[] thumbBytes, String thumbMime) {
        if (itemImageId == null || fullBytes == null || thumbBytes == null) {
            throw new IllegalArgumentException("itemImageId, fullBytes, and thumbBytes must not be null");
        }

        String fullEtag = DigestUtils.md5DigestAsHex(fullBytes);
        String thumbEtag = DigestUtils.md5DigestAsHex(thumbBytes);

        ItemImageBlob fullBlob = blobRepository.findByItemImageIdAndImageType(itemImageId, "FULL")
                .orElse(ItemImageBlob.builder().itemImageId(itemImageId).imageType("FULL").build());
        fullBlob.setDataBytes(fullBytes);
        fullBlob.setContentType(fullMime != null ? fullMime : "image/jpeg");
        fullBlob.setEtag(fullEtag);
        blobRepository.save(fullBlob);

        ItemImageBlob thumbBlob = blobRepository.findByItemImageIdAndImageType(itemImageId, "THUMB")
                .orElse(ItemImageBlob.builder().itemImageId(itemImageId).imageType("THUMB").build());
        thumbBlob.setDataBytes(thumbBytes);
        thumbBlob.setContentType(thumbMime != null ? thumbMime : "image/jpeg");
        thumbBlob.setEtag(thumbEtag);
        blobRepository.save(thumbBlob);

        log.debug("Stored image blobs for itemImageId {}: full ({} bytes), thumb ({} bytes)",
                itemImageId, fullBytes.length, thumbBytes.length);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<StoredImageData> retrieveImage(Long itemImageId, String imageType) {
        if (itemImageId == null || imageType == null) return Optional.empty();
        return blobRepository.findByItemImageIdAndImageType(itemImageId, imageType.toUpperCase())
                .map(blob -> new StoredImageData(blob.getDataBytes(), blob.getContentType(), blob.getEtag()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<StoredImageData> retrieveCoverThumbnail(Long itemId) {
        if (itemId == null) return Optional.empty();
        return blobRepository.findCoverThumbnailByItemId(itemId)
                .map(blob -> new StoredImageData(blob.getDataBytes(), blob.getContentType(), blob.getEtag()));
    }

    @Override
    @Transactional
    public void deleteImageBlobs(Long itemImageId) {
        if (itemImageId != null) {
            blobRepository.deleteByItemImageId(itemImageId);
            log.debug("Deleted image blobs for itemImageId {}", itemImageId);
        }
    }
}

