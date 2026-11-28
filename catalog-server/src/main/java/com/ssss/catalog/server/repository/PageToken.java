package com.ssss.catalog.server.repository;

import com.ssss.catalog.server.exception.ValidationException;
import com.ssss.catalog.server.model.Product;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

/**
 * Cursor for keyset pagination: (name, id) of the last product on the page,
 * encoded as base64 so clients treat it as an opaque string.
 */
public record PageToken(String name, UUID id) {
    private static final char SEPARATOR = '\n';

    public static String of(Product last) {
        String raw = last.name() + SEPARATOR + last.id();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    public static PageToken parse(String token) {
        try {
            String raw = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8);
            int i = raw.lastIndexOf(SEPARATOR);
            if (i < 0) {
                throw new IllegalArgumentException();
            }
            return new PageToken(raw.substring(0, i), UUID.fromString(raw.substring(i + 1)));
        } catch (IllegalArgumentException e) {
            throw new ValidationException("invalid page token");
        }
    }
}
