package com.dolog.server.domain.artwork.web.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.UUID;

public record ArtworkAccountLinkRequest(
        @NotNull UUID accountId,
        @NotEmpty List<@Valid @NotNull Item> artworks
) {
    // artistId: 작품에서 계정 작가로 바꿀 기존(계정 없는) 작가
    public record Item(@NotNull UUID artworkId, @NotNull UUID artistId) {}
}
