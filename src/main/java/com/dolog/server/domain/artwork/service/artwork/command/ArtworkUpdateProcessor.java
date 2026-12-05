package com.dolog.server.domain.artwork.service.artwork.command;

import com.dolog.server.domain.artist.entity.Artist;
import com.dolog.server.global.util.TextUtils;
import com.dolog.server.domain.artwork.entity.Artwork;
import com.dolog.server.domain.artwork.entity.ArtworkArtistMap;
import com.dolog.server.domain.artwork.exception.ArtworkErrorCode;
import com.dolog.server.domain.artwork.exception.ArtworkException;
import com.dolog.server.domain.artwork.repository.ArtworkRepository;
import com.dolog.server.domain.artwork.service.artist.ArtworkArtistService;
import com.dolog.server.domain.artwork.service.image.ArtworkImageService;
import com.dolog.server.domain.artwork.service.order.ArtworkOrderAdapter;
import com.dolog.server.domain.exhibition.entity.Exhibition;
import com.dolog.server.domain.exhibition.entity.ExhibitionZone;
import com.dolog.server.domain.artwork.support.ArtworkFieldRequirement;
import com.dolog.server.domain.artwork.support.ArtworkValidator;
import com.dolog.server.domain.artwork.support.file.ArtworkFileHandler;
import com.dolog.server.domain.artwork.web.dto.request.ArtworkInfoFields;
import com.dolog.server.domain.artwork.web.dto.request.ArtworkUpdateFullRequest;
import com.dolog.server.domain.artwork.web.dto.request.ArtworkUpdateRequest;
import com.dolog.server.domain.artwork.web.dto.response.ArtworkCreateResponse;
import com.dolog.server.domain.artwork.web.dto.response.ArtworkUpdateFullResponse;
import com.dolog.server.domain.notification.entity.enums.NotificationType;
import com.dolog.server.domain.notification.service.NotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional
public class ArtworkUpdateProcessor {

    private final ArtworkRepository artworkRepository;
    private final ArtworkValidator artworkValidator;
    private final ArtworkFileHandler artworkFileHandler;
    private final ArtworkArtistService artworkArtistService;
    private final ArtworkImageService artworkImageService;
    private final ArtworkOrderAdapter artworkOrderAdapter;
    private final ArtworkFieldRequirement artworkFieldRequirement;
    private final NotificationService notificationService;
    private final ArtworkPlanLimitService artworkPlanLimitService;

    public ArtworkCreateResponse update(
            UUID accountId,
            UUID artworkId,
            ArtworkUpdateRequest request
    ) {

        Artist artist = artworkValidator.getLoginArtist(accountId);
        Artwork artwork = artworkValidator.getOwnedArtwork(artworkId, artist);
        artworkValidator.lockSubmittedExhibitionForUpdate(artwork);

        applyInfo(artwork, request);

        if (Boolean.TRUE.equals(request.getClearProductionStartDate())) {
            artwork.clearProductionStartDate();
        }
        if (Boolean.TRUE.equals(request.getClearProductionEndDate())) {
            artwork.clearProductionEndDate();
        }

        if (request.getArtistRole() != null) {
            artwork.getArtworkArtistMaps().stream()
                    .filter(map -> map.getArtist().getId().equals(artist.getId()))
                    .forEach(map -> map.updateRole(request.getArtistRole()));
        }

        String newMainImg = artworkFileHandler.replaceMainImage(artwork.getMainImg(), request.getMainImageFile());
        if (newMainImg != null) {
            artwork.updateMainImg(newMainImg);
        } else if (Boolean.TRUE.equals(request.getClearMainImage())) {
            artworkFileHandler.deleteAfterCommit(artwork.getMainImg());
            artwork.clearMainImg();
        }

        String newLocationMap = artworkFileHandler.replaceLocationMap(artwork.getLocationMap(), request.getLocationMapFile());
        if (newLocationMap != null) {
            artwork.updateLocationMap(newLocationMap);
        } else if (Boolean.TRUE.equals(request.getClearLocationMap())) {
            artworkFileHandler.deleteAfterCommit(artwork.getLocationMap());
            artwork.clearLocationMap();
        }

        if (artwork.isAutoDrafted() && artworkFieldRequirement.isSatisfied(artwork)) {
            artwork.autoPublish();
        }

        artworkFieldRequirement.requireIfPublished(artwork);

        return ArtworkCreateResponse.of(artwork, artist.getProfileNameKo());
    }

    // 두록 어드민의 통합 수정. path 의 전시에 출품된 작품만 다룬다.
    public ArtworkUpdateFullResponse updateFull(
            UUID exhibitionId,
            UUID artworkId,
            ArtworkUpdateFullRequest request
    ) {

        Artwork artwork = artworkRepository.findById(artworkId)
                .filter(found -> found.getExhibition() != null && found.getExhibition().getId().equals(exhibitionId))
                .orElseThrow(() -> new ArtworkException(ArtworkErrorCode.ARTWORK_NOT_FOUND));

        artworkValidator.lockSubmittedExhibitionForUpdate(artwork);

        boolean zoneChanged = applyZoneAndOrder(artwork, exhibitionId, request);

        applyInfo(artwork, request);

        artworkArtistService.syncArtistProfiles(
                artwork, exhibitionId, request.getArtistProfileIds(), request.getArtistRoles());

        if (request.getImages() != null) {
            artworkImageService.updateArtworkImages(artwork, request.getImages());
        }

        if (request.getStatus() != null) {
            artwork.changeStatus(request.getStatus());
        }

        if (artwork.isAutoDrafted() && artworkFieldRequirement.isSatisfied(artwork)) {
            artwork.autoPublish();
        }

        // 공개로 바꾸거나 공개 작품의 필수 항목을 지우면 공개/비공개 API 와 같은 400
        artworkFieldRequirement.requireIfPublished(artwork);

        boolean wasHidden = artwork.isHidden();

        if (Boolean.TRUE.equals(request.getHidden()) && !wasHidden) {
            artwork.hide(LocalDateTime.now());
            notifyArtists(artwork, NotificationType.ARTWORK_HIDDEN, null);
        } else if (Boolean.FALSE.equals(request.getHidden())) {
            artwork.unhide();
            if (wasHidden) {
                notifyArtists(artwork, NotificationType.ARTWORK_SHOWN, null);
            }
        }

        artworkRepository.saveAndFlush(artwork);

        // 구역이 바뀌면 전체 동선 순서가 달라지므로 플랜 한도를 다시 센다 (#421의 일괄 구역 지정과 동일)
        if (zoneChanged) {
            artworkPlanLimitService.recompute(exhibitionId, PlanLimitRecomputeCause.ARTWORK_CHANGE);
        }

        return ArtworkUpdateFullResponse.from(artwork);
    }

    // 구역은 그 전시 것만. 구역을 옮기면서 순서를 안 주면 새 구역의 마지막으로 보낸다. 구역이 바뀌었으면 true.
    private boolean applyZoneAndOrder(Artwork artwork, UUID exhibitionId, ArtworkUpdateFullRequest request) {

        Integer prev = request.getPrevOrder();
        Integer next = request.getNextOrder();
        if ((prev == null) != (next == null)) {
            throw new ArtworkException(ArtworkErrorCode.INVALID_ORDER_REQUEST);
        }

        ExhibitionZone zone = artworkValidator.validateZone(request.getZoneId(), exhibitionId);
        boolean zoneChanged = artwork.getExhibitionZone() == null
                || !artwork.getExhibitionZone().getId().equals(zone.getId());

        if (zoneChanged) {
            artwork.updateZone(zone);
            notifyArtists(artwork, NotificationType.ARTWORK_GROUP_ASSIGNED, zone.getName());
        }

        if (prev != null) {
            artworkOrderAdapter.reorder(artwork, prev, next, zone.getId());
        } else if (zoneChanged) {
            artworkOrderAdapter.assign(artwork);
        }

        return zoneChanged;
    }

    // 작품에 연결된 작가 전원에게 알린다 (계정 없는 작가는 건너뜀). zoneName은 그룹 배치 알림일 때만 쓴다.
    private void notifyArtists(Artwork artwork, NotificationType type, String zoneName) {
        Exhibition exhibition = artwork.getExhibition();
        Map<String, String> payload = new java.util.HashMap<>();
        payload.put("exhibitionName", resolveExhibitionName(exhibition));
        payload.put("artworkTitle", artwork.getTitle());
        payload.put("artworkId", artwork.getId().toString());
        if (zoneName != null) {
            payload.put("zoneName", zoneName);
        }

        for (ArtworkArtistMap map : artwork.getArtworkArtistMaps()) {
            Artist artist = map.getArtist();
            if (artist.getAccount() == null) {
                continue;
            }
            notificationService.send(artist.getAccount(), type, payload, exhibition.getId());
        }
    }

    // 전시 이름은 상세 정보의 제목을 쓰고, 없으면 slug로 대신한다
    private String resolveExhibitionName(Exhibition exhibition) {
        return exhibition.getExhibitionDetail() != null
                ? exhibition.getExhibitionDetail().getTitle()
                : exhibition.getSlug();
    }

    // 안 보낸 값(null)은 기존 값을 유지한다.
    private void applyInfo(Artwork artwork, ArtworkInfoFields request) {

        artwork.updateText(
                request.getTitle() != null ? request.getTitle().trim() : null,
                request.getCategory(),
                normalize(request.getDescription()),
                request.getShortIntro()
        );
        artwork.updateSize(request.getWidth(), request.getHeight(), request.getDepth(),
                Boolean.TRUE.equals(request.getClearWidth()),
                Boolean.TRUE.equals(request.getClearHeight()),
                Boolean.TRUE.equals(request.getClearDepth()));
        artwork.updateProductionPeriod(
                request.getProductionStartYear(),
                request.getProductionStartMonth(),
                request.getProductionStartDay(),
                request.getProductionEndYear(),
                request.getProductionEndMonth(),
                request.getProductionEndDay()
        );
        artwork.updatePurchaseInfo(
                request.getPurchaseUrl(),
                request.getPurchaseChatUrl(),
                request.getShowPurchaseButton(),
                request.getYoutubeUrl()
        );
        if (request.getMaterials() != null) {
            artwork.replaceMaterials(request.getMaterials());
        }
    }

    private String normalize(String description) {
        return TextUtils.normalizeNewlines(description);
    }
}