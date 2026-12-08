package com.aps.ficcado_crm_backend.mapper;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Turns stored media paths into URLs a browser can load (Phase 1 Issue 2, option A).
 * Item images are stored as gateway-relative paths (/api/public/items/...). A browser resolves those
 * against the page's own origin (storefront or CRM), where they 404, so responses carry them as
 * absolute URLs on the gateway. Paths that aren't API paths (storefront static assets, absolute R2
 * URLs, legacy data: URLs) are returned unchanged.
 */
@Component
public class MediaUrls {

    private static final String API_PREFIX = "/api/";

    private final String publicBaseUrl;

    public MediaUrls(@Value("${app.media.public-base-url}") String publicBaseUrl) {
        if (publicBaseUrl == null || !publicBaseUrl.matches("https?://[^/\s]+(/[^\s]*)?")) {
            throw new IllegalStateException(
                    "app.media.public-base-url (MEDIA_PUBLIC_BASE_URL) must be an absolute http(s) URL, e.g. https://api.example.com");
        }
        this.publicBaseUrl = publicBaseUrl.replaceAll("/+$", "");
    }

    public String absolute(String url) {
        return url != null && url.startsWith(API_PREFIX) ? publicBaseUrl + url : url;
    }
}
