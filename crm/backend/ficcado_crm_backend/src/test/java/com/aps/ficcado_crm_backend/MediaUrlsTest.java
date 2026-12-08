package com.aps.ficcado_crm_backend;

import com.aps.ficcado_crm_backend.dto.ItemDto.ItemImageDto;
import com.aps.ficcado_crm_backend.entity.ItemImage;
import com.aps.ficcado_crm_backend.mapper.ItemMapper;
import com.aps.ficcado_crm_backend.mapper.MediaUrls;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MediaUrlsTest {

    private final MediaUrls mediaUrls = new MediaUrls("https://www.ficcado.com/");

    @Test
    @DisplayName("Phase1-Issue2 option A: gateway-relative image paths become absolute on the gateway")
    void apiPathsBecomeAbsolute() {
        assertThat(mediaUrls.absolute("/api/public/items/7/images/3/thumb"))
                .isEqualTo("https://www.ficcado.com/api/public/items/7/images/3/thumb");
    }

    @Test
    @DisplayName("Phase1-Issue2 option A: storefront assets, R2 URLs and null pass through unchanged")
    void otherUrlsUnchanged() {
        assertThat(mediaUrls.absolute("/images/items/chosen/image-1.jpg")).isEqualTo("/images/items/chosen/image-1.jpg");
        assertThat(mediaUrls.absolute("https://media.ficcado.store/items/7/full.webp")).isEqualTo("https://media.ficcado.store/items/7/full.webp");
        assertThat(mediaUrls.absolute(null)).isNull();
    }

    @Test
    @DisplayName("Phase1-Issue2 option A: a missing or relative base URL stops startup with a clear message")
    void invalidBaseFailsLoudly() {
        assertThatThrownBy(() -> new MediaUrls("")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MEDIA_PUBLIC_BASE_URL");
        assertThatThrownBy(() -> new MediaUrls("www.ficcado.com")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("Phase1-Issue2 option A: the CRM's item image DTO carries absolute URLs")
    void imageDtoIsAbsolute() {
        ItemImage image = ItemImage.builder().id(3L)
                .imageUrl("/api/public/items/7/images/3/full")
                .thumbnailUrl("/api/public/items/7/images/3/thumb")
                .build();
        ItemImageDto dto = new ItemMapper(mediaUrls).toImageDto(image);
        assertThat(dto.imageUrl()).isEqualTo("https://www.ficcado.com/api/public/items/7/images/3/full");
        assertThat(dto.thumbnailUrl()).isEqualTo("https://www.ficcado.com/api/public/items/7/images/3/thumb");
    }
}
