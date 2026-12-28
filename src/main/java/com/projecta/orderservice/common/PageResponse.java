package com.projecta.orderservice.common;

import java.util.List;

import org.springframework.data.domain.Page;

/**
 * Our own JSON shape for a page of results.
 *
 * Why not return Spring's Page directly? Its JSON has many extra fields and
 * can change between Spring versions. The iOS app needs a stable shape, so we
 * choose exactly which fields to send.
 */
public record PageResponse<T>(
        List<T> content,
        int page,
        int size,
        long totalElements,
        int totalPages) {

    public static <T> PageResponse<T> from(Page<T> page) {
        return new PageResponse<>(
                page.getContent(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages());
    }
}
