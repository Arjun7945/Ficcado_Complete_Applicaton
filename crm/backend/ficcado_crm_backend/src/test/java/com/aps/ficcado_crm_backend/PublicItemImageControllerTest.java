package com.aps.ficcado_crm_backend;

import com.aps.ficcado_crm_backend.controller.PublicItemImageController;
import com.aps.ficcado_crm_backend.entity.Item;
import com.aps.ficcado_crm_backend.entity.ItemImage;
import com.aps.ficcado_crm_backend.repository.ItemImageRepository;
import com.aps.ficcado_crm_backend.storage.ImageStorageService;
import com.aps.ficcado_crm_backend.storage.ImageStorageService.StoredImageData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Optional;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PublicItemImageControllerTest {

    private MockMvc mockMvc;
    private ImageStorageService imageStorageService;
    private ItemImageRepository itemImageRepository;
    private PublicItemImageController controller;

    private final byte[] sampleBytes = new byte[]{1, 2, 3, 4, 5};
    private final String sampleEtag = "abc123etag";

    @BeforeEach
    void setUp() {
        imageStorageService = mock(ImageStorageService.class);
        itemImageRepository = mock(ItemImageRepository.class);
        controller = new PublicItemImageController(imageStorageService, itemImageRepository);
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    @DisplayName("GET /api/public/items/{itemId}/thumbnail returns 200 with binary image, ETag and Cache-Control")
    void getItemThumbnail_returnsSuccessWithHeaders() throws Exception {
        StoredImageData data = new StoredImageData(sampleBytes, "image/webp", sampleEtag);
        when(imageStorageService.retrieveCoverThumbnail(1L)).thenReturn(Optional.of(data));

        mockMvc.perform(get("/api/public/items/1/thumbnail"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "public, max-age=86400, stale-while-revalidate=604800"))
                .andExpect(header().string(HttpHeaders.ETAG, "W/\"" + sampleEtag + "\""))
                .andExpect(content().contentType("image/webp"))
                .andExpect(content().bytes(sampleBytes));
    }

    @Test
    @DisplayName("GET /api/public/items/{itemId}/thumb alias returns 200 with binary image")
    void getItemThumb_aliasReturnsSuccessWithHeaders() throws Exception {
        StoredImageData data = new StoredImageData(sampleBytes, "image/webp", sampleEtag);
        when(imageStorageService.retrieveCoverThumbnail(1L)).thenReturn(Optional.of(data));

        mockMvc.perform(get("/api/public/items/1/thumb"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "public, max-age=86400, stale-while-revalidate=604800"))
                .andExpect(header().string(HttpHeaders.ETAG, "W/\"" + sampleEtag + "\""))
                .andExpect(content().bytes(sampleBytes));
    }

    @Test
    @DisplayName("GET /api/public/items/{itemId}/thumbnail returns 304 when If-None-Match matches ETag")
    void getItemThumbnail_returns304WhenEtagMatches() throws Exception {
        StoredImageData data = new StoredImageData(sampleBytes, "image/webp", sampleEtag);
        when(imageStorageService.retrieveCoverThumbnail(1L)).thenReturn(Optional.of(data));

        mockMvc.perform(get("/api/public/items/1/thumbnail")
                        .header(HttpHeaders.IF_NONE_MATCH, "W/\"" + sampleEtag + "\""))
                .andExpect(status().isNotModified())
                .andExpect(header().string(HttpHeaders.ETAG, "W/\"" + sampleEtag + "\""))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "public, max-age=86400, stale-while-revalidate=604800"))
                .andExpect(content().string(""));
    }

    @Test
    @DisplayName("GET /api/public/items/{itemId}/thumbnail returns 404 when no image found")
    void getItemThumbnail_returns404WhenNotFound() throws Exception {
        when(imageStorageService.retrieveCoverThumbnail(999L)).thenReturn(Optional.empty());

        mockMvc.perform(get("/api/public/items/999/thumbnail"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("GET /api/public/items/{itemId}/images/{imageId}/full returns full binary image when ID matches")
    void getFullImage_returnsSuccess() throws Exception {
        Item item = Item.builder().id(1L).build();
        ItemImage img = ItemImage.builder().id(5L).item(item).build();
        when(itemImageRepository.findById(5L)).thenReturn(Optional.of(img));

        StoredImageData data = new StoredImageData(sampleBytes, "image/jpeg", sampleEtag);
        when(imageStorageService.retrieveImage(5L, "FULL")).thenReturn(Optional.of(data));

        mockMvc.perform(get("/api/public/items/1/images/5/full"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "public, max-age=86400, stale-while-revalidate=604800"))
                .andExpect(header().string(HttpHeaders.ETAG, "W/\"" + sampleEtag + "\""))
                .andExpect(content().contentType(MediaType.IMAGE_JPEG))
                .andExpect(content().bytes(sampleBytes));
    }

    @Test
    @DisplayName("Cross-item image IDOR defense: items/A/images/<id of item B> returns 404")
    void getFullImage_returns404OnCrossItemIdorMismatch() throws Exception {
        Item itemB = Item.builder().id(2L).build();
        ItemImage imgB = ItemImage.builder().id(5L).item(itemB).build();
        when(itemImageRepository.findById(5L)).thenReturn(Optional.of(imgB));

        mockMvc.perform(get("/api/public/items/1/images/5/full"))
                .andExpect(status().isNotFound());
    }
}

