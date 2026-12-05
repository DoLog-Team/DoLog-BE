package com.dolog.server.domain.exhibition.service;

import com.dolog.server.domain.account.entity.Account;
import com.dolog.server.domain.account.repository.AccountRepository;
import com.dolog.server.domain.artist.entity.Artist;
import com.dolog.server.domain.artwork.entity.Artwork;
import com.dolog.server.domain.artwork.entity.ArtworkArtistMap;
import com.dolog.server.domain.artwork.entity.enums.ArtworkStatus;
import com.dolog.server.domain.artwork.repository.ArtworkRepository;
import com.dolog.server.domain.exhibition.entity.Exhibition;
import com.dolog.server.domain.exhibition.entity.ExhibitionDetail;
import com.dolog.server.domain.exhibition.web.dto.response.basic.ExhibitionListItemResponse;
import com.dolog.server.domain.exhibition.web.dto.response.basic.ExhibitionMainResponse;
import com.dolog.server.domain.notification.entity.enums.NotificationType;
import com.dolog.server.domain.notification.service.NotificationService;
import com.dolog.server.domain.exhibition.entity.enums.ExhibitionArtistStatus;
import com.dolog.server.domain.exhibition.exception.ExhibitionErrorCode;
import com.dolog.server.domain.exhibition.exception.ExhibitionException;
import com.dolog.server.domain.exhibition.repository.ExhibitionArtistMapRepository;
import com.dolog.server.domain.exhibition.repository.ExhibitionCustomThemeRepository;
import com.dolog.server.domain.exhibition.repository.ExhibitionDetailRepository;
import com.dolog.server.domain.exhibition.repository.ExhibitionMapRepository;
import com.dolog.server.domain.exhibition.repository.ExhibitionRepository;
import com.dolog.server.domain.exhibition.repository.host.HostRepository;
import com.dolog.server.domain.exhibition.support.ExhibitionPublishRequirement;
import com.dolog.server.domain.exhibition.web.dto.request.basic.ExhibitionUpdateRequest;
import com.dolog.server.domain.exhibition.web.dto.response.basic.ArtistJoinCodeResponse;
import com.dolog.server.domain.exhibition.web.dto.response.basic.ExhibitionAdminHomeResponse;
import com.dolog.server.domain.plan.repository.SubscriptionRepository;
import com.dolog.server.global.util.FileService;
import com.dolog.server.global.util.SiteUrlProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExhibitionServiceImplTest {

    @Mock
    private ExhibitionRepository exhibitionRepository;

    @Mock
    private ExhibitionDetailRepository exhibitionDetailRepository;

    @Mock
    private ExhibitionMapRepository exhibitionMapRepository;

    @Mock
    private ExhibitionCustomThemeRepository exhibitionCustomThemeRepository;

    @Mock
    private FileService fileService;

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private SubscriptionRepository subscriptionRepository;

    @Mock
    private ExhibitionArtistMapRepository exhibitionArtistMapRepository;

    @Mock
    private ArtworkRepository artworkRepository;

    @Mock
    private ExhibitionPublishRequirement exhibitionPublishRequirement;

    @Mock
    private HostRepository hostRepository;

    @Mock
    private SiteUrlProvider siteUrlProvider;

    @Mock
    private NotificationService notificationService;

    @Mock
    private com.dolog.server.domain.exhibition.support.ExhibitionPublicityNotifier exhibitionPublicityNotifier;

    @Mock
    private com.dolog.server.domain.plan.service.ExhibitionSubscriptionTerminationService subscriptionTerminationService;

    @Mock
    private com.dolog.server.domain.bts.service.ExhibitionBtsDeletionService exhibitionBtsDeletionService;

    @InjectMocks
    private ExhibitionServiceImpl service;

    @Test
    @DisplayName("전시 목록 조회 응답에 각 전시의 공개 여부(isPublic)가 포함된다")
    void exhibitionListIncludesIsPublic() {
        Exhibition publicExhibition = Exhibition.builder()
                .id(UUID.randomUUID()).slug("public-exhibition").isPublic(true).build();
        Exhibition privateExhibition = Exhibition.builder()
                .id(UUID.randomUUID()).slug("private-exhibition").isPublic(false).build();

        when(exhibitionRepository.findExhibitions(null, null, null, null))
                .thenReturn(List.of(publicExhibition, privateExhibition));

        List<ExhibitionListItemResponse> result = service.getExhibitions(null, null, null, null);

        assertTrue(result.get(0).isPublic());
        assertFalse(result.get(1).isPublic());
    }

    @Test
    @DisplayName("작가 참여 코드를 허용된 문자로 구성된 8자리 코드로 재발급한다")
    void reissuesArtistJoinCode() {
        UUID exhibitionId = UUID.randomUUID();
        LocalDateTime expiresAt = LocalDateTime.now().plusDays(1);
        Exhibition exhibition = Exhibition.builder()
                .id(exhibitionId)
                .artistJoinCode("2345ABCD")
                .build();

        when(exhibitionRepository.findNotDeletedByIdForUpdate(exhibitionId))
                .thenReturn(Optional.of(exhibition));
        when(exhibitionRepository.existsByEntryCodeOrArtistJoinCode(
                anyString(),
                anyString()
        )).thenReturn(false);

        ArtistJoinCodeResponse response =
                service.reissueArtistJoinCode(exhibitionId, expiresAt);

        assertTrue(response.artistJoinCode()
                .matches("[2-9A-HJ-KM-NP-Z]{8}"));
        assertEquals(expiresAt, response.artistJoinCodeExpiresAt());
        assertEquals(response.artistJoinCode(), exhibition.getArtistJoinCode());
        assertEquals(expiresAt, exhibition.getArtistJoinCodeExpiresAt());
        verify(exhibitionRepository).existsByEntryCodeOrArtistJoinCode(
                response.artistJoinCode(),
                response.artistJoinCode()
        );
    }

    @Test
    @DisplayName("과거 만료 시각으로는 작가 참여 코드를 재발급할 수 없다")
    void rejectsPastArtistJoinCodeExpiry() {
        ExhibitionException exception = assertThrows(
                ExhibitionException.class,
                () -> service.reissueArtistJoinCode(
                        UUID.randomUUID(),
                        LocalDateTime.now().minusMinutes(1)
                )
        );

        assertEquals(
                ExhibitionErrorCode.ARTIST_JOIN_CODE_EXPIRY_INVALID,
                exception.getErrorCode()
        );
        verifyNoInteractions(exhibitionRepository);
    }

    @Test
    @DisplayName("전시 어드민 홈은 공개+안 숨긴 작품 수와 숨긴 작품 수를 실제로 집계한다")
    void getAdminHomeCountsArtworks() {
        UUID exhibitionId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        Account owner = Account.builder().id(accountId).build();
        Exhibition exhibition = Exhibition.builder().id(exhibitionId).account(owner).build();

        when(exhibitionRepository.findByIdAndDeletedAtIsNull(exhibitionId)).thenReturn(Optional.of(exhibition));
        when(exhibitionDetailRepository.findByExhibitionId(exhibitionId)).thenReturn(Optional.empty());
        when(subscriptionRepository.findFirstByExhibitionIdAndStatusInOrderByCreatedAtDesc(eq(exhibitionId), any()))
                .thenReturn(Optional.empty());
        when(exhibitionArtistMapRepository.countByExhibitionIdAndStatus(exhibitionId, ExhibitionArtistStatus.JOINED))
                .thenReturn(3L);
        when(exhibitionArtistMapRepository.countByExhibitionIdAndStatus(exhibitionId, ExhibitionArtistStatus.PENDING))
                .thenReturn(1L);
        when(artworkRepository.countByExhibitionIdAndStatusAndHiddenAtIsNull(exhibitionId, ArtworkStatus.PUBLISHED))
                .thenReturn(7L);
        when(artworkRepository.countByExhibitionIdAndHiddenAtIsNotNull(exhibitionId))
                .thenReturn(2L);
        when(exhibitionMapRepository.findByExhibitionId(exhibitionId)).thenReturn(Optional.empty());
        when(hostRepository.findByExhibitionId(exhibitionId)).thenReturn(Optional.empty());
        when(exhibitionPublishRequirement.missingFields(exhibition, null, null, null))
                .thenReturn(java.util.List.of("address", "hostName"));

        ExhibitionAdminHomeResponse response = service.getAdminHome(exhibitionId, accountId);

        assertEquals(7, response.getPublishedArtworkCount());
        assertEquals(2, response.getHiddenArtworkCount());
        assertEquals(java.util.List.of("address", "hostName"), response.getMissingPublishFields());
    }

    @Test
    @DisplayName("전시 어드민 홈의 전시 주소는 환경별 사이트 주소에 slug 를 붙인다")
    void getAdminHomeBuildsExhibitionUrlFromSiteUrl() {
        UUID exhibitionId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        Account owner = Account.builder().id(accountId).build();
        Exhibition exhibition = Exhibition.builder().id(exhibitionId).account(owner).slug("dev-test-03").build();

        when(exhibitionRepository.findByIdAndDeletedAtIsNull(exhibitionId)).thenReturn(Optional.of(exhibition));
        when(exhibitionDetailRepository.findByExhibitionId(exhibitionId)).thenReturn(Optional.empty());
        when(subscriptionRepository.findFirstByExhibitionIdAndStatusInOrderByCreatedAtDesc(eq(exhibitionId), any()))
                .thenReturn(Optional.empty());
        when(exhibitionMapRepository.findByExhibitionId(exhibitionId)).thenReturn(Optional.empty());
        when(hostRepository.findByExhibitionId(exhibitionId)).thenReturn(Optional.empty());
        when(siteUrlProvider.exhibitionUrl("dev-test-03")).thenReturn("https://dolog-test.netlify.app/dev-test-03");

        ExhibitionAdminHomeResponse response = service.getAdminHome(exhibitionId, accountId);

        assertEquals("https://dolog-test.netlify.app/dev-test-03", response.getExhibitionUrl());
    }

    @Test
    @DisplayName("전시 메타의 주소는 전시 홈 경로(/{slug})로 만든다")
    void getExhibitionMetaBuildsUrlFromSiteUrl() {
        UUID exhibitionId = UUID.randomUUID();
        Exhibition exhibition = Exhibition.builder().id(exhibitionId).slug("dev-test-03").build();
        ExhibitionDetail detail = ExhibitionDetail.builder().exhibition(exhibition).title("전시").build();

        when(exhibitionRepository.findByIdAndDeletedAtIsNull(exhibitionId)).thenReturn(Optional.of(exhibition));
        when(exhibitionDetailRepository.findByExhibitionId(exhibitionId)).thenReturn(Optional.of(detail));
        when(siteUrlProvider.exhibitionUrl("dev-test-03")).thenReturn("https://dolog.kr/dev-test-03");

        assertEquals("https://dolog.kr/dev-test-03", service.getExhibitionMeta(exhibitionId).getUrl());
    }

    @Test
    @DisplayName("게시 필수값이 비어있으면 게시를 거절하고 구독은 조회하지 않는다")
    void rejectsPublishWhenFieldsMissing() {
        UUID exhibitionId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        Account owner = Account.builder().id(accountId).build();
        Exhibition exhibition = Exhibition.builder().id(exhibitionId).account(owner).build();

        when(exhibitionRepository.findNotDeletedByIdForUpdate(exhibitionId)).thenReturn(Optional.of(exhibition));
        when(exhibitionDetailRepository.findByExhibitionId(exhibitionId)).thenReturn(Optional.empty());
        when(exhibitionMapRepository.findByExhibitionId(exhibitionId)).thenReturn(Optional.empty());
        when(hostRepository.findByExhibitionId(exhibitionId)).thenReturn(Optional.empty());
        when(exhibitionPublishRequirement.isSatisfied(exhibition, null, null, null)).thenReturn(false);

        ExhibitionException exception = assertThrows(
                ExhibitionException.class,
                () -> service.publishExhibition(exhibitionId, accountId)
        );

        assertEquals(ExhibitionErrorCode.EXHIBITION_PUBLISH_FIELDS_MISSING, exception.getErrorCode());
        verifyNoInteractions(subscriptionRepository);
    }

    @Test
    @DisplayName("게시 필수값을 다 채우면 활성 구독이 없어도 만료일 없이 게시된다")
    void publishesWithoutActiveSubscription() {
        UUID exhibitionId = UUID.randomUUID();
        UUID accountId = UUID.randomUUID();
        Account owner = Account.builder().id(accountId).build();
        Exhibition exhibition = Exhibition.builder().id(exhibitionId).account(owner).build();

        when(exhibitionRepository.findNotDeletedByIdForUpdate(exhibitionId)).thenReturn(Optional.of(exhibition));
        when(exhibitionDetailRepository.findByExhibitionId(exhibitionId)).thenReturn(Optional.empty());
        when(exhibitionMapRepository.findByExhibitionId(exhibitionId)).thenReturn(Optional.empty());
        when(hostRepository.findByExhibitionId(exhibitionId)).thenReturn(Optional.empty());
        when(exhibitionPublishRequirement.isSatisfied(exhibition, null, null, null)).thenReturn(true);
        when(subscriptionRepository.findFirstByExhibitionIdAndStatusInOrderByCreatedAtDesc(eq(exhibitionId), any()))
                .thenReturn(Optional.empty());

        service.publishExhibition(exhibitionId, accountId);

        assertTrue(exhibition.isPublic());
        assertEquals(null, exhibition.getExpiresAt());
    }

    @Test
    @DisplayName("게시 기간 연장은 과거 시각도 허용한다 (전시 종료 후 기록 정리, 즉시 만료 처리 등)")
    void extendsExpiresAtWithPastTime() {
        UUID exhibitionId = UUID.randomUUID();
        Exhibition exhibition = Exhibition.builder().id(exhibitionId).publishedAt(LocalDateTime.now().minusDays(1)).build();
        LocalDateTime pastExpiresAt = LocalDateTime.now().minusHours(1);

        when(exhibitionRepository.findNotDeletedByIdForUpdate(exhibitionId)).thenReturn(Optional.of(exhibition));

        service.extendExpiresAt(exhibitionId, pastExpiresAt);

        assertEquals(pastExpiresAt, exhibition.getExpiresAt());
    }

    @Test
    @DisplayName("게시되지 않은 전시는 게시 기간을 연장할 수 없다")
    void rejectsExtendExpiresAtWhenNotPublished() {
        UUID exhibitionId = UUID.randomUUID();
        Exhibition exhibition = Exhibition.builder().id(exhibitionId).build();

        when(exhibitionRepository.findNotDeletedByIdForUpdate(exhibitionId)).thenReturn(Optional.of(exhibition));

        ExhibitionException exception = assertThrows(
                ExhibitionException.class,
                () -> service.extendExpiresAt(exhibitionId, LocalDateTime.now().plusDays(1))
        );

        assertEquals(ExhibitionErrorCode.EXHIBITION_NOT_PUBLISHED, exception.getErrorCode());
    }

    @Test
    @DisplayName("전시 소프트 삭제는 구독·BTS 처리를 호출하고 작품 비공개와 기존 작가 알림을 유지한다")
    void deletingExhibitionDraftsArtworksAndNotifiesArtists() {
        UUID exhibitionId = UUID.randomUUID();
        Exhibition exhibition = Exhibition.builder().id(exhibitionId).slug("diag-exhibition").build();

        Account artistAccount = Account.builder().id(UUID.randomUUID()).build();
        Artist artist = Artist.builder().account(artistAccount).build();
        Artwork artwork = Artwork.builder().id(UUID.randomUUID()).title("작품").exhibition(exhibition).build();
        artwork.changeStatus(ArtworkStatus.PUBLISHED);
        artwork.updateExhibitionOnly(true);
        artwork.getArtworkArtistMaps().add(ArtworkArtistMap.builder().artwork(artwork).artist(artist).build());

        when(exhibitionRepository.findNotDeletedByIdForUpdate(exhibitionId)).thenReturn(Optional.of(exhibition));
        when(artworkRepository.findByExhibitionId(exhibitionId)).thenReturn(java.util.List.of(artwork));
        when(exhibitionDetailRepository.findByExhibitionId(exhibitionId)).thenReturn(Optional.empty());

        service.deleteExhibition(exhibitionId);

        assertNull(artwork.getExhibition());
        assertFalse(artwork.isExhibitionOnly());
        assertEquals(ArtworkStatus.DRAFT, artwork.getStatus());
        verify(notificationService).send(eq(artistAccount), eq(NotificationType.ARTWORK_EXHIBITION_DELETED), any(), eq(exhibitionId));
        assertTrue(exhibition.isDeleted());
        assertFalse(exhibition.isPublic());
        assertEquals(exhibition.getDeletedAt(), exhibition.getExpiresAt());
        verify(subscriptionTerminationService).terminateForExhibitionDeletion(exhibition, exhibition.getDeletedAt());
        verify(exhibitionBtsDeletionService).softDeleteByExhibitionId(exhibitionId, exhibition.getDeletedAt());
        org.mockito.Mockito.verify(exhibitionRepository, org.mockito.Mockito.never()).delete(any());
    }

    @Test
    @DisplayName("전시를 비공개로 전환하면 영향받는 작가에게 알린다")
    void updatingToPrivateNotifiesAffectedArtists() {
        UUID exhibitionId = UUID.randomUUID();
        Exhibition exhibition = Exhibition.builder().id(exhibitionId).isPublic(true).slug("diag").build();

        when(exhibitionRepository.findNotDeletedByIdForUpdate(exhibitionId)).thenReturn(Optional.of(exhibition));

        ExhibitionUpdateRequest request = new ExhibitionUpdateRequest();
        ReflectionTestUtils.setField(request, "isPublic", false);

        service.updateExhibition(exhibitionId, request);

        assertFalse(exhibition.isPublic());
        verify(exhibitionPublicityNotifier).notify(exhibition, false);
    }

    @Test
    @DisplayName("공개 여부가 바뀌지 않으면 알리지 않는다")
    void updatingWithoutPublicityChangeDoesNotNotify() {
        UUID exhibitionId = UUID.randomUUID();
        Exhibition exhibition = Exhibition.builder().id(exhibitionId).isPublic(true).slug("diag2").build();

        when(exhibitionRepository.findNotDeletedByIdForUpdate(exhibitionId)).thenReturn(Optional.of(exhibition));

        ExhibitionUpdateRequest request = new ExhibitionUpdateRequest();
        ReflectionTestUtils.setField(request, "isPublic", true);

        service.updateExhibition(exhibitionId, request);

        verifyNoInteractions(exhibitionPublicityNotifier);
    }

    @Test
    @DisplayName("진행중+예정이 3개 미만이면 최근에 끝난 전시로 채워서 항상 3개를 보여준다")
    void mainExhibitionsFillsUpWithRecentlyEndedWhenNotEnoughOngoing() {
        LocalDate today = LocalDate.now();

        Exhibition ongoing = exhibitionWithDates(today.minusDays(5), today.plusDays(5), "진행중");
        Exhibition endedRecent = exhibitionWithDates(today.minusDays(30), today.minusDays(1), "최근종료");
        Exhibition endedOld = exhibitionWithDates(today.minusDays(60), today.minusDays(20), "오래전종료");

        when(exhibitionRepository.findDefaultExhibitions(today)).thenReturn(java.util.List.of(ongoing));
        when(exhibitionRepository.findEndedExhibitions(eq(today), any()))
                .thenReturn(java.util.List.of(endedRecent, endedOld));

        ExhibitionMainResponse response = service.getMainExhibitions(null);

        assertEquals(3, response.getMainExhibitions().size());
        assertEquals("진행중", response.getMainExhibitions().get(0).getTitle());
        assertEquals("최근종료", response.getMainExhibitions().get(1).getTitle());
        assertEquals("오래전종료", response.getMainExhibitions().get(2).getTitle());
    }

    @Test
    @DisplayName("진행중+예정만으로 3개가 채워지면 종료된 전시는 조회하지 않는다")
    void mainExhibitionsDoesNotQueryEndedWhenAlreadyEnough() {
        LocalDate today = LocalDate.now();

        Exhibition a = exhibitionWithDates(today.minusDays(1), today.plusDays(5), "A");
        Exhibition b = exhibitionWithDates(today.minusDays(2), today.plusDays(5), "B");
        Exhibition c = exhibitionWithDates(today.plusDays(1), today.plusDays(10), "C(예정)");

        when(exhibitionRepository.findDefaultExhibitions(today)).thenReturn(java.util.List.of(a, b, c));

        ExhibitionMainResponse response = service.getMainExhibitions(null);

        assertEquals(3, response.getMainExhibitions().size());
        verify(exhibitionRepository, org.mockito.Mockito.never()).findEndedExhibitions(any(), any());
    }

    private Exhibition exhibitionWithDates(LocalDate startDate, LocalDate endDate, String title) {
        ExhibitionDetail detail = ExhibitionDetail.builder().title(title).startDate(startDate).endDate(endDate).build();
        return Exhibition.builder().id(UUID.randomUUID()).slug(title).exhibitionDetail(detail).build();
    }
}
