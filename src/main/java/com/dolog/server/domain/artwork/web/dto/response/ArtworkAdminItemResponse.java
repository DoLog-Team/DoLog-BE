package com.dolog.server.domain.artwork.web.dto.response;

import com.dolog.server.domain.artwork.entity.Artwork;
import com.dolog.server.domain.artwork.entity.ArtworkArtistMap;
import com.dolog.server.domain.artwork.entity.enums.ArtworkStatus;
import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

// 두록 어드민 전용 작품 전체 조회 항목. 공개 여부와 무관하게 다 보여준다.
@Getter
@Builder
public class ArtworkAdminItemResponse {

    private UUID artworkId;
    private String title;
    private UUID exhibitionId;
    private String exhibitionName;
    private String category;
    private ArtworkStatus status;
    private boolean hidden;
    private boolean planLimitExceeded;
    private List<String> artistNames;
    // 작품-계정 연결 화면에서 바꿀 작가(계정 없는 작가)를 고를 때 쓴다.
    private List<ArtistItem> artists;
    private String mainImg;
    private LocalDateTime createdAt;

    public record ArtistItem(UUID artistId, String nameKo, boolean hasAccount) {}

    public static ArtworkAdminItemResponse from(Artwork artwork, String exhibitionName) {
        return ArtworkAdminItemResponse.builder()
                .artworkId(artwork.getId())
                .title(artwork.getTitle())
                .exhibitionId(artwork.getExhibition() != null ? artwork.getExhibition().getId() : null)
                .exhibitionName(exhibitionName)
                .category(artwork.getCategory())
                .status(artwork.getStatus())
                .hidden(artwork.isHidden())
                .planLimitExceeded(artwork.exceedsPlanLimit())
                .artistNames(artwork.getArtworkArtistMaps().stream()
                        .map(ArtworkArtistMap::getProfileNameKo)
                        .toList())
                .artists(artwork.getArtworkArtistMaps().stream()
                        .map(map -> new ArtistItem(
                                map.getArtist().getId(),
                                map.getProfileNameKo(),
                                map.getArtist().getAccount() != null))
                        .toList())
                .mainImg(artwork.getMainImg())
                .createdAt(artwork.getCreatedAt())
                .build();
    }
}
