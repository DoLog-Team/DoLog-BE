package com.dolog.server.domain.exhibition.service;

import com.dolog.server.domain.artist.entity.Artist;
import com.dolog.server.domain.artwork.entity.Artwork;
import com.dolog.server.domain.artwork.entity.ArtworkArtistMap;
import com.dolog.server.domain.artwork.entity.enums.ArtworkStatus;
import com.dolog.server.domain.artwork.repository.ArtworkRepository;
import com.dolog.server.domain.bts.service.ExhibitionBtsDeletionService;
import com.dolog.server.domain.exhibition.entity.Exhibition;
import com.dolog.server.domain.account.entity.Account;
import com.dolog.server.domain.account.entity.enums.AccountStatus;
import com.dolog.server.domain.account.entity.enums.Role;
import com.dolog.server.domain.account.repository.AccountRepository;
import com.dolog.server.global.util.TextUtils;
import com.dolog.server.domain.exhibition.entity.enums.ExhibitionType;
import com.dolog.server.domain.exhibition.entity.ExhibitionCustomTheme;
import com.dolog.server.domain.exhibition.entity.ExhibitionDetail;
import com.dolog.server.domain.exhibition.exception.ExhibitionErrorCode;
import com.dolog.server.domain.exhibition.exception.ExhibitionException;
import com.dolog.server.domain.exhibition.repository.ExhibitionCustomThemeRepository;
import com.dolog.server.domain.exhibition.repository.ExhibitionDetailRepository;
import com.dolog.server.domain.exhibition.entity.ExhibitionMap;
import com.dolog.server.domain.exhibition.entity.Host;
import com.dolog.server.domain.exhibition.entity.enums.ExhibitionArtistStatus;
import com.dolog.server.domain.exhibition.repository.ExhibitionArtistMapRepository;
import com.dolog.server.domain.exhibition.repository.ExhibitionMapRepository;
import com.dolog.server.domain.exhibition.repository.ExhibitionRepository;
import com.dolog.server.domain.exhibition.repository.host.HostRepository;
import com.dolog.server.domain.exhibition.support.ExhibitionPublicityNotifier;
import com.dolog.server.domain.exhibition.support.ExhibitionPublishRequirement;
import com.dolog.server.domain.notification.entity.enums.NotificationType;
import com.dolog.server.domain.notification.service.NotificationService;
import com.dolog.server.domain.exhibition.web.dto.request.basic.ExhibitionCreateRequest;
import com.dolog.server.domain.exhibition.web.dto.request.basic.ExhibitionDetailUpsertRequest;
import com.dolog.server.domain.exhibition.web.dto.request.basic.ExhibitionUpdateRequest;
import com.dolog.server.domain.exhibition.web.dto.request.basic.ExhibitionMetaUpdateRequest;
import com.dolog.server.domain.exhibition.web.dto.response.basic.*;
import com.dolog.server.domain.exhibition.web.dto.response.custom.ExhibitionCustomThemeResponse;
import com.dolog.server.domain.plan.entity.Subscription;
import com.dolog.server.domain.plan.entity.enums.SubscriptionStatus;
import com.dolog.server.domain.plan.repository.SubscriptionRepository;
import com.dolog.server.domain.plan.service.ExhibitionSubscriptionTerminationService;
import com.dolog.server.global.util.FileService;
import com.dolog.server.global.util.SiteUrlProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.security.SecureRandom;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional
public class ExhibitionServiceImpl implements ExhibitionService {

    private final ExhibitionRepository exhibitionRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final ExhibitionDetailRepository exhibitionDetailRepository;
    private final ExhibitionMapRepository exhibitionMapRepository;
    private final ExhibitionArtistMapRepository exhibitionArtistMapRepository;
    private final ExhibitionCustomThemeRepository exhibitionCustomThemeRepository;
    private final FileService fileService;
    private final AccountRepository accountRepository;
    private final ArtworkRepository artworkRepository;
    private final ExhibitionPublishRequirement exhibitionPublishRequirement;
    private final HostRepository hostRepository;
    private final NotificationService notificationService;
    private final ExhibitionPublicityNotifier exhibitionPublicityNotifier;
    private final SiteUrlProvider siteUrlProvider;
    private final ExhibitionSubscriptionTerminationService subscriptionTerminationService;
    private final ExhibitionBtsDeletionService exhibitionBtsDeletionService;
    private static final SecureRandom CODE_RANDOM = new SecureRandom();
    private static final String CODE_CHARACTERS = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";

    @Override
    @Transactional(readOnly = true)
    public ExhibitionMainResponse getMainExhibitions(String sort) {

        LocalDate today = LocalDate.now();
        List<Exhibition> exhibitions;

        if ("RANDOM".equalsIgnoreCase(sort)) {

            List<Exhibition> list =
                    exhibitionRepository.findLatestExhibitions(today);

            Collections.shuffle(list);

            exhibitions = list.stream()
                    .limit(3)
                    .toList();

        }
        else if ("LATEST".equalsIgnoreCase(sort)) {

            exhibitions =
                    exhibitionRepository.findLatestExhibitions(today)
                            .stream()
                            .limit(3)
                            .toList();
        }
        else {

            List<Exhibition> list =
                    exhibitionRepository.findDefaultExhibitions(today);

            List<Exhibition> ongoingAndUpcoming = list.stream()
                    .sorted((e1, e2) -> {
                        LocalDate s1 = e1.getExhibitionDetail().getStartDate();
                        LocalDate s2 = e2.getExhibitionDetail().getStartDate();

                        boolean ongoing1 = !s1.isAfter(today);
                        boolean ongoing2 = !s2.isAfter(today);

                        if (ongoing1 != ongoing2) {
                            return ongoing1 ? -1 : 1;
                        }

                        if (ongoing1) {
                            return s2.compareTo(s1);
                        }

                        return s1.compareTo(s2);
                    })
                    .limit(3)
                    .collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new));

            // 진행중+예정이 3개 미만이면, 최근에 끝난 전시로 채워서 메인에 항상 3개가 보이게 한다.
            if (ongoingAndUpcoming.size() < 3) {
                int needed = 3 - ongoingAndUpcoming.size();
                ongoingAndUpcoming.addAll(
                        exhibitionRepository.findEndedExhibitions(today, org.springframework.data.domain.PageRequest.of(0, needed)));
            }

            exhibitions = ongoingAndUpcoming;
        }

        List<ExhibitionListItemResponse> items = exhibitions.stream()
                .map(e -> {
                    ExhibitionDetail d = e.getExhibitionDetail();

                    Long dDay = null;
                    if (d.getStartDate() != null) {
                        dDay = ChronoUnit.DAYS.between(today, d.getStartDate());
                    }

                    return ExhibitionListItemResponse.of(e, d, today)
                            .toBuilder()
                            .dDay(dDay)
                            .build();
                })
                .toList();

        return ExhibitionMainResponse.builder()
                .mainExhibitions(items)
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ExhibitionListItemResponse> getExhibitions(
            Boolean isPublic,
            String univName,
            ExhibitionType exhibitionType,
            String search
    ) {
        LocalDate today = LocalDate.now();

        List<Exhibition> exhibitions =
                exhibitionRepository.findExhibitions(isPublic, univName, exhibitionType, search);

        return exhibitions.stream()
                .map(e -> ExhibitionListItemResponse.of(
                        e,
                        e.getExhibitionDetail(),
                        today
                ))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public ExhibitionIntegratedResponse getExhibitionDetails(UUID exhibitionId) {
        Exhibition exhibition = exhibitionRepository.findByIdAndDeletedAtIsNull(exhibitionId)
                .orElseThrow(() -> new ExhibitionException(ExhibitionErrorCode.EXHIBITION_NOT_FOUND));

        if (!exhibition.isPublic()) {
            throw new ExhibitionException(ExhibitionErrorCode.EXHIBITION_NOT_PUBLIC);
        }

        ExhibitionDetail detail = exhibitionDetailRepository.findByExhibitionId(exhibitionId)
                .orElseThrow(() -> new ExhibitionException(ExhibitionErrorCode.EXHIBITION_DETAIL_NOT_FOUND));

        ExhibitionMap map = exhibitionMapRepository.findByExhibitionId(exhibitionId)
                .orElse(null);

        return ExhibitionIntegratedResponse.of(detail, map);
    }

    @Override
    @Transactional(readOnly = true)
    public ExhibitionFooterResponse getFooterInfo(UUID exhibitionId) {
        ExhibitionDetail detail = exhibitionDetailRepository.findByExhibitionId(exhibitionId)
                .orElseThrow(() -> {
                    if (!exhibitionRepository.existsByIdAndDeletedAtIsNull(exhibitionId)) {
                        return new ExhibitionException(ExhibitionErrorCode.EXHIBITION_NOT_FOUND);
                    }
                    return new ExhibitionException(ExhibitionErrorCode.EXHIBITION_DETAIL_NOT_FOUND);
                });
        detail.getExhibition().requireNotDeleted();

        ExhibitionMap map = exhibitionMapRepository.findByExhibitionId(exhibitionId)
                .orElseThrow(() -> new ExhibitionException(ExhibitionErrorCode.EXHIBITION_MAP_NOT_FOUND));

        return ExhibitionFooterResponse.from(detail, map);
    }

    @Override
    @Transactional(readOnly = true)
    public ExhibitionCustomThemeResponse getCustomTheme(UUID exhibitionId) {
        ExhibitionCustomTheme theme = exhibitionCustomThemeRepository.findByExhibitionId(exhibitionId)
                .orElseThrow(() -> {
                    // 테마 미존재 시 전시회 존재 여부로 에러 구분
                    if (!exhibitionRepository.existsByIdAndDeletedAtIsNull(exhibitionId)) {
                        return new ExhibitionException(ExhibitionErrorCode.EXHIBITION_NOT_FOUND);
                    }
                    return new ExhibitionException(ExhibitionErrorCode.CUSTOM_THEME_NOT_FOUND);
                });
        theme.getExhibition().requireNotDeleted();

        ExhibitionDetail detail = exhibitionDetailRepository.findByExhibitionId(exhibitionId)
                .orElse(null);

        String splashImg = detail != null ? detail.getSplashImg() : null;
        String logoImg = detail != null ? detail.getLogoImg() : null;

        return ExhibitionCustomThemeResponse.of(theme, exhibitionId, splashImg, logoImg);
    }

    @Override
    @Transactional(readOnly = true)
    public ExhibitionMetaResponse getExhibitionMeta(UUID exhibitionId) {
        Exhibition exhibition = exhibitionRepository.findByIdAndDeletedAtIsNull(exhibitionId)
                .orElseThrow(() -> new ExhibitionException(ExhibitionErrorCode.EXHIBITION_NOT_FOUND));

        ExhibitionDetail detail = exhibitionDetailRepository.findByExhibitionId(exhibition.getId())
                .orElseThrow(() -> new ExhibitionException(ExhibitionErrorCode.EXHIBITION_DETAIL_NOT_FOUND));

        return ExhibitionMetaResponse.of(exhibition, detail, siteUrlProvider.exhibitionUrl(exhibition.getSlug()));
    }

    @Override
    @Transactional
    public ExhibitionMetaResponse updateExhibitionMeta(
            UUID exhibitionId,
            ExhibitionMetaUpdateRequest request
    ) throws IOException {

        Exhibition exhibition = exhibitionRepository.findByIdAndDeletedAtIsNull(exhibitionId)
                .orElseThrow(() -> new ExhibitionException(ExhibitionErrorCode.EXHIBITION_NOT_FOUND));

        ExhibitionDetail detail = exhibitionDetailRepository.findByExhibitionId(exhibitionId)
                .orElseThrow(() -> new ExhibitionException(ExhibitionErrorCode.EXHIBITION_DETAIL_NOT_FOUND));

        String ogImageUrl = replaceImage(
                request.getOgImage(),
                detail.getOgImage(),
                "og-images"
        );

        String faviconImgUrl = replaceImage(
                request.getFaviconImg(),
                detail.getFaviconImg(),
                "favicons"
        );

        detail.updateOgMeta(
                request.getOgTitle(),
                TextUtils.normalizeNewlines(request.getOgDescription()),
                ogImageUrl,
                faviconImgUrl
        );

        return ExhibitionMetaResponse.of(exhibition, detail, siteUrlProvider.exhibitionUrl(exhibition.getSlug()));
    }

    @Override
    @Transactional(readOnly = true)
    public ExhibitionResolveResponse resolveSlug(String slug) {
        Exhibition exhibition = exhibitionRepository.findBySlugAndDeletedAtIsNull(slug)
                .orElseThrow(() -> new ExhibitionException(ExhibitionErrorCode.EXHIBITION_SLUG_NOT_FOUND));
        return ExhibitionResolveResponse.of(exhibition.getId());
    }

    @Override
    public ExhibitionCreateResponse createExhibition(ExhibitionCreateRequest request) {
        if (exhibitionRepository.existsBySlug(request.getSlug())) {
            throw new ExhibitionException(ExhibitionErrorCode.EXHIBITION_SLUG_DUPLICATE);
        }

        String entryCode = generateCode();
        String artistJoinCode;
        do {
            artistJoinCode = generateCode();
        } while (entryCode.equals(artistJoinCode));
        Account account = accountRepository.save(Account.builder()
                .role(Role.EXHIBITION_ADMIN).accountStatus(AccountStatus.ACTIVE).build());
        Exhibition exhibition = Exhibition.builder()
                .account(account)
                .entryCode(entryCode)
                .artistJoinCode(artistJoinCode)
                .univName(request.getUnivName())
                .collegeName(request.getCollegeName())
                .deptName(request.getDeptName())
                .exhibitionType(request.getExhibitionType())
                .slug(request.getSlug())
                .isPublic(request.getIsPublic() != null ? request.getIsPublic() : true)
                .build();

        Exhibition saved = exhibitionRepository.save(exhibition);

        return ExhibitionCreateResponse.builder()
                .id(saved.getId().toString())
                .slug(saved.getSlug())
                .message("전시회가 성공적으로 등록되었습니다.")
                .entryCode(saved.getEntryCode())
                .artistJoinCode(saved.getArtistJoinCode())
                .build();
    }

    private String generateCode() {
        String code;
        do {
            StringBuilder value = new StringBuilder(8);
            for (int i = 0; i < 8; i++) {
                value.append(CODE_CHARACTERS.charAt(CODE_RANDOM.nextInt(CODE_CHARACTERS.length())));
            }
            code = value.toString();
        } while (exhibitionRepository.existsByEntryCodeOrArtistJoinCode(code, code));
        return code;
    }

    @Override
    public EntryCodeResponse reissueEntryCode(UUID exhibitionId, LocalDateTime expiresAt) {
        if (expiresAt != null && !expiresAt.isAfter(LocalDateTime.now())) {
            throw new ExhibitionException(ExhibitionErrorCode.ENTRY_CODE_EXPIRY_INVALID);
        }
        Exhibition exhibition = exhibitionRepository.findNotDeletedByIdForUpdate(exhibitionId)
                .orElseThrow(() -> new ExhibitionException(ExhibitionErrorCode.EXHIBITION_NOT_FOUND));
        exhibition.reissueEntryCode(generateCode(), expiresAt);
        return new EntryCodeResponse(exhibition.getEntryCode(), exhibition.getEntryCodeExpiresAt());
    }

    @Override
    @Transactional(readOnly = true)
    public ExhibitionCodesResponse getCodes(UUID exhibitionId) {
        Exhibition exhibition = exhibitionRepository.findByIdAndDeletedAtIsNull(exhibitionId)
                .orElseThrow(() -> new ExhibitionException(ExhibitionErrorCode.EXHIBITION_NOT_FOUND));
        return ExhibitionCodesResponse.from(exhibition);
    }

    @Override
    public ExhibitionMessageResponse updateExhibition(UUID exhibitionId, ExhibitionUpdateRequest request) {
        Exhibition exhibition = exhibitionRepository.findNotDeletedByIdForUpdate(exhibitionId)
                .orElseThrow(() -> new ExhibitionException(ExhibitionErrorCode.EXHIBITION_NOT_FOUND));

        if (request.getSlug() != null) {
            if (request.getSlug().isBlank()) {
                throw new ExhibitionException(ExhibitionErrorCode.EXHIBITION_SLUG_INVALID);
            }
            if (!request.getSlug().equals(exhibition.getSlug())
                    && exhibitionRepository.existsBySlug(request.getSlug())) {
                throw new ExhibitionException(ExhibitionErrorCode.EXHIBITION_SLUG_DUPLICATE);
            }
        }

        boolean wasPublic = exhibition.isPublic();
        exhibition.updateBasicInfo(request.getUnivName(), request.getCollegeName(), request.getDeptName(), request.getExhibitionType(), request.getSlug(), request.getIsPublic());

        if (wasPublic != exhibition.isPublic()) {
            exhibitionPublicityNotifier.notify(exhibition, exhibition.isPublic());
        }

        return ExhibitionMessageResponse.builder()
                .message("기본 정보가 성공적으로 수정되었습니다.")
                .build();
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ExhibitionMessageResponse deleteExhibition(UUID exhibitionId) {
        Exhibition exhibition = exhibitionRepository.findNotDeletedByIdForUpdate(exhibitionId)
                .orElseThrow(() -> new ExhibitionException(ExhibitionErrorCode.EXHIBITION_NOT_FOUND));

        LocalDateTime deletedAt = LocalDateTime.now();
        subscriptionTerminationService.terminateForExhibitionDeletion(exhibition, deletedAt);

        // 작품은 보존하고 기존처럼 전시 연결을 해제한 뒤 비공개(DRAFT)로 내린다.
        artworkRepository.findByExhibitionId(exhibitionId).forEach(artwork -> {
            notifyArtworkExhibitionDeleted(exhibition, artwork);
            artwork.removeFromDeletedExhibition();
        });

        exhibitionBtsDeletionService.softDeleteByExhibitionId(exhibitionId, deletedAt);
        exhibition.applySubscriptionEnd(deletedAt);
        exhibition.softDelete(deletedAt);

        return ExhibitionMessageResponse.builder()
                .message("전시회가 성공적으로 삭제되었습니다.")
                .build();
    }

    // 작품에 연결된 작가 전원에게 알린다 (계정 없는 작가는 건너뜀)
    private void notifyArtworkExhibitionDeleted(Exhibition exhibition, Artwork artwork) {
        Map<String, String> payload = Map.of(
                "exhibitionName", resolveExhibitionName(exhibition),
                "artworkTitle", artwork.getTitle(),
                "artworkId", artwork.getId().toString()
        );
        for (ArtworkArtistMap map : artwork.getArtworkArtistMaps()) {
            Artist artist = map.getArtist();
            if (artist.getAccount() != null) {
                notificationService.send(artist.getAccount(), NotificationType.ARTWORK_EXHIBITION_DELETED, payload, exhibition.getId());
            }
        }
    }

    private String resolveExhibitionName(Exhibition exhibition) {
        return exhibitionDetailRepository.findByExhibitionId(exhibition.getId())
                .map(ExhibitionDetail::getTitle)
                .orElse(exhibition.getSlug());
    }


    @Override
    @Transactional
    public ExhibitionDetailUpsertResponse upsertExhibitionDetail(
            UUID exhibitionId,
            ExhibitionDetailUpsertRequest request
    ) throws IOException {

        // 1. 전시 조회
        Exhibition exhibition = exhibitionRepository.findByIdAndDeletedAtIsNull(exhibitionId)
                .orElseThrow(() -> new ExhibitionException(ExhibitionErrorCode.EXHIBITION_NOT_FOUND));

        // 2. 기존 상세 조회
        Optional<ExhibitionDetail> exhibitionDetailOpt =
                exhibitionDetailRepository.findByExhibitionId(exhibitionId);

        boolean isNew = exhibitionDetailOpt.isEmpty();

        ExhibitionDetail exhibitionDetail = exhibitionDetailOpt.orElseGet(() ->
                ExhibitionDetail.builder()
                        .exhibition(exhibition)
                        .build()
        );

        // 3. 이미지 처리
        String imageUrl = exhibitionDetail.getExhibitionImg(); // 기본: 기존 이미지 유지

        if (request.getExhibitionImg() != null && !request.getExhibitionImg().isEmpty()) {

            // 새 이미지 업로드
            String newImageUrl = fileService.uploadFile(request.getExhibitionImg(), "exhibitions");

            if (newImageUrl == null) {
                throw new ExhibitionException(ExhibitionErrorCode.EXHIBITION_IMAGE_REQUIRED);
            }

            // 기존 이미지 삭제 (기존 데이터 있을 때만)
            if (!isNew && exhibitionDetail.getExhibitionImg() != null) {
                fileService.deleteFile(exhibitionDetail.getExhibitionImg());
            }

            imageUrl = newImageUrl;
        }

        // 로고 이미지 처리
        String logoImgUrl;
        try {
            logoImgUrl = replaceImage(request.getLogoImg(), isNew ? null : exhibitionDetail.getLogoImg(), "logos");
        } catch (IllegalArgumentException e) {
            throw new ExhibitionException(ExhibitionErrorCode.EXHIBITION_IMAGE_REQUIRED);
        }

        // 5. 업데이트
        exhibitionDetail.updateBasicInfo(
                request.getTitle() != null ? request.getTitle() : exhibitionDetail.getTitle(),

                request.getDescription() != null
                        ? TextUtils.normalizeNewlines(request.getDescription())
                        : exhibitionDetail.getDescription(),

                imageUrl,

                request.getStartDate() != null
                        ? request.getStartDate()
                        : exhibitionDetail.getStartDate(),

                request.getEndDate() != null
                        ? request.getEndDate()
                        : exhibitionDetail.getEndDate(),

                request.getDateInfo() != null
                        ? TextUtils.normalizeNewlines(request.getDateInfo())
                        : exhibitionDetail.getDateInfo(),

                request.getEmail() != null
                        ? request.getEmail()
                        : exhibitionDetail.getEmail(),

                request.getCopyright() != null
                        ? request.getCopyright()
                        : exhibitionDetail.getCopyright(),

                logoImgUrl,

                request.getOpenTime() != null
                        ? request.getOpenTime()
                        : exhibitionDetail.getOpenTime(),

                request.getCloseTime() != null
                        ? request.getCloseTime()
                        : exhibitionDetail.getCloseTime(),

                request.getOperationNotice() != null
                        ? request.getOperationNotice()
                        : exhibitionDetail.getOperationNotice()
        );

        // ogImage 처리
        try {
            exhibitionDetail.updateOgImage(
                    replaceImage(request.getOgImage(), exhibitionDetail.getOgImage(), "og-images")
            );
        } catch (IllegalArgumentException e) {
            throw new ExhibitionException(ExhibitionErrorCode.EXHIBITION_IMAGE_REQUIRED);
        }

        // faviconImg 처리
        try {
            exhibitionDetail.updateFaviconImg(
                    replaceImage(request.getFaviconImg(), exhibitionDetail.getFaviconImg(), "favicons")
            );
        } catch (IllegalArgumentException e) {
            throw new ExhibitionException(ExhibitionErrorCode.EXHIBITION_IMAGE_REQUIRED);
        }

        // 6. 저장
        exhibitionDetailRepository.save(exhibitionDetail);

        // 7. 응답
        String message = isNew
                ? "상세 정보가 성공적으로 등록되었습니다."
                : "상세 정보가 성공적으로 수정되었습니다.";

        return ExhibitionDetailUpsertResponse.builder()
                .exhibitionId(exhibition.getId())
                .message(message)
                .build();
    }

    private String replaceImage(MultipartFile newFile, String oldUrl, String folder) throws IOException {
        if (newFile == null || newFile.isEmpty()) return oldUrl;
        if (oldUrl != null) fileService.deleteFile(oldUrl);
        return fileService.uploadFile(newFile, folder);
    }

    @Override
    public ArtistJoinCodeResponse reissueArtistJoinCode(
            UUID exhibitionId,
            LocalDateTime expiresAt
    ) {
        if (expiresAt != null && !expiresAt.isAfter(LocalDateTime.now())) {
            throw new ExhibitionException(
                    ExhibitionErrorCode.ARTIST_JOIN_CODE_EXPIRY_INVALID
            );
        }

        Exhibition exhibition =
                exhibitionRepository.findNotDeletedByIdForUpdate(exhibitionId)
                        .orElseThrow(() -> new ExhibitionException(
                                ExhibitionErrorCode.EXHIBITION_NOT_FOUND
                        ));

        exhibition.reissueArtistJoinCode(
                generateCode(),
                expiresAt
        );

        return new ArtistJoinCodeResponse(
                exhibition.getArtistJoinCode(),
                exhibition.getArtistJoinCodeExpiresAt()
        );
    }

    @Override
    public ExhibitionPublishResponse publishExhibition(UUID exhibitionId, UUID accountId) {
        Exhibition exhibition = exhibitionRepository.findNotDeletedByIdForUpdate(exhibitionId)
                .orElseThrow(() -> new ExhibitionException(ExhibitionErrorCode.EXHIBITION_NOT_FOUND));

        if (!exhibition.getAccount().getId().equals(accountId)) {
            throw new ExhibitionException(ExhibitionErrorCode.EXHIBITION_NOT_OWNER);
        }

        ExhibitionDetail detailForPublish = exhibitionDetailRepository.findByExhibitionId(exhibitionId).orElse(null);
        ExhibitionMap mapForPublish = exhibitionMapRepository.findByExhibitionId(exhibitionId).orElse(null);
        Host hostForPublish = hostRepository.findByExhibitionId(exhibitionId).orElse(null);

        if (!exhibitionPublishRequirement.isSatisfied(exhibition, detailForPublish, mapForPublish, hostForPublish)) {
            throw new ExhibitionException(ExhibitionErrorCode.EXHIBITION_PUBLISH_FIELDS_MISSING);
        }

        // 활성 구독이 있으면 그 구독의 종료 시각을 전시 만료일로 사용한다 (없으면 만료 없음)
        LocalDateTime expiresAt = subscriptionRepository
                .findFirstByExhibitionIdAndStatusInOrderByCreatedAtDesc(exhibitionId, List.of(SubscriptionStatus.ACTIVE))
                .map(Subscription::getEndedAt)
                .orElse(null);

        exhibition.publish(expiresAt);

        return ExhibitionPublishResponse.from(exhibition);
    }

    @Override
    public ExhibitionPublishResponse extendExpiresAt(UUID exhibitionId, LocalDateTime expiresAt) {
        Exhibition exhibition = exhibitionRepository.findNotDeletedByIdForUpdate(exhibitionId)
                .orElseThrow(() -> new ExhibitionException(ExhibitionErrorCode.EXHIBITION_NOT_FOUND));

        exhibition.extendExpiresAt(expiresAt);

        return ExhibitionPublishResponse.from(exhibition);
    }

    @Override
    @Transactional(readOnly = true)
    public ExhibitionAdminHomeResponse getAdminHome(UUID exhibitionId, UUID accountId) {
        Exhibition exhibition = exhibitionRepository.findByIdAndDeletedAtIsNull(exhibitionId)
                .orElseThrow(() -> new ExhibitionException(ExhibitionErrorCode.EXHIBITION_NOT_FOUND));

        if (!exhibition.getAccount().getId().equals(accountId)) {
            throw new ExhibitionException(ExhibitionErrorCode.EXHIBITION_NOT_OWNER);
        }

        ExhibitionDetail detail = exhibitionDetailRepository.findByExhibitionId(exhibitionId)
                .orElse(null);

        String planName = subscriptionRepository
                .findFirstByExhibitionIdAndStatusInOrderByCreatedAtDesc(exhibitionId, List.of(SubscriptionStatus.ACTIVE))
                .map(subscription -> subscription.getPlan().getName())
                .orElse(null);

        long joinedCount = exhibitionArtistMapRepository.countByExhibitionIdAndStatus(exhibitionId, ExhibitionArtistStatus.JOINED);
        long pendingCount = exhibitionArtistMapRepository.countByExhibitionIdAndStatus(exhibitionId, ExhibitionArtistStatus.PENDING);

        long publishedArtworkCount = artworkRepository.countByExhibitionIdAndStatusAndHiddenAtIsNull(exhibitionId, ArtworkStatus.PUBLISHED);
        long hiddenArtworkCount = artworkRepository.countByExhibitionIdAndHiddenAtIsNotNull(exhibitionId);

        ExhibitionMap map = exhibitionMapRepository.findByExhibitionId(exhibitionId).orElse(null);
        Host host = hostRepository.findByExhibitionId(exhibitionId).orElse(null);
        List<String> missingPublishFields = exhibitionPublishRequirement.missingFields(exhibition, detail, map, host);

        return ExhibitionAdminHomeResponse.of(exhibition, detail, planName, joinedCount, pendingCount,
                publishedArtworkCount, hiddenArtworkCount, missingPublishFields, map, host, siteUrlProvider.exhibitionUrl(exhibition.getSlug()));
    }
}
