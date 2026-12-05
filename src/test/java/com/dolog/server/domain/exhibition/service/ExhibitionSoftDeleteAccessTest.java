package com.dolog.server.domain.exhibition.service;

import com.dolog.server.domain.account.entity.Account;
import com.dolog.server.domain.account.entity.enums.AccountStatus;
import com.dolog.server.domain.account.entity.enums.Role;
import com.dolog.server.domain.account.repository.RefreshTokenRepository;
import com.dolog.server.domain.artist.entity.Artist;
import com.dolog.server.domain.artist.repository.ArtistRepository;
import com.dolog.server.domain.bts.entity.Bts;
import com.dolog.server.domain.bts.repository.BtsRepository;
import com.dolog.server.domain.bts.service.BtsServiceImpl;
import com.dolog.server.domain.exhibition.entity.*;
import com.dolog.server.domain.exhibition.entity.enums.ExhibitionArtistStatus;
import com.dolog.server.domain.exhibition.exception.ExhibitionErrorCode;
import com.dolog.server.domain.exhibition.exception.ExhibitionException;
import com.dolog.server.domain.exhibition.repository.*;
import com.dolog.server.domain.exhibition.repository.host.HostSnsRepository;
import com.dolog.server.domain.exhibition.web.dto.request.guideMap.ExhibitionGuideMapCreateRequest;
import com.dolog.server.domain.exhibition.web.dto.request.partner.PartnerMemberCreateRequest;
import com.dolog.server.global.exception.jwt.JwtInvalidException;
import com.dolog.server.global.jwt.JwtUserDetailsService;
import com.dolog.server.global.util.FileService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ExhibitionSoftDeleteAccessTest {

    @Mock private ExhibitionRepository exhibitionRepository;
    @Mock private ExhibitionArtistMapRepository exhibitionArtistMapRepository;
    @Mock private ArtistRepository artistRepository;
    @Mock private ExhibitionGuideMapRepository guideMapRepository;
    @Mock private PartnerRepository partnerRepository;
    @Mock private PartnerMemberRepository memberRepository;
    @Mock private HostSnsRepository hostSnsRepository;
    @Mock private BtsRepository btsRepository;
    @Mock private FileService fileService;

    @InjectMocks private ExhibitionArtistServiceImpl artistService;
    @InjectMocks private ExhibitionGuideMapServiceImpl guideMapService;
    @InjectMocks private ExhibitionPartnerServiceImpl partnerService;
    @InjectMocks private ExhibitionHostServiceImpl hostService;
    @InjectMocks private BtsServiceImpl btsService;

    @Test
    @DisplayName("내 전시 목록은 삭제 전시만 제외하고 참여 상태와 최신순 정렬을 유지한다")
    void myExhibitionsExcludeDeletedWhileKeepingStatusAndOrder() {
        UUID accountId = UUID.randomUUID();
        UUID artistId = UUID.randomUUID();
        Artist artist = Artist.builder().id(artistId).build();
        Exhibition pending = exhibition(false);
        Exhibition joined = exhibition(false);
        Exhibition deleted = exhibition(true);
        ExhibitionArtistMap oldMap = participation(artist, pending, ExhibitionArtistStatus.PENDING);
        ExhibitionArtistMap newMap = participation(artist, joined, ExhibitionArtistStatus.JOINED);
        ExhibitionArtistMap deletedMap = participation(artist, deleted, ExhibitionArtistStatus.JOINED);
        org.springframework.test.util.ReflectionTestUtils.setField(oldMap, "createdAt", LocalDateTime.of(2026, 1, 1, 0, 0));
        org.springframework.test.util.ReflectionTestUtils.setField(newMap, "createdAt", LocalDateTime.of(2026, 2, 1, 0, 0));

        when(artistRepository.findByAccountId(accountId)).thenReturn(Optional.of(artist));
        when(exhibitionArtistMapRepository.findAllByArtistIdAndStatusIn(
                artistId, List.of(ExhibitionArtistStatus.PENDING, ExhibitionArtistStatus.JOINED)))
                .thenReturn(List.of(oldMap, deletedMap, newMap));

        var result = artistService.getMyExhibitions(accountId, null);

        assertEquals(2, result.exhibitions().size());
        assertEquals(joined.getId(), result.exhibitions().get(0).getExhibitionId());
        assertEquals(pending.getId(), result.exhibitions().get(1).getExhibitionId());
    }

    @Test
    @DisplayName("삭제된 전시의 안내도 수정은 기존 파일을 지우거나 새로 업로드하지 않는다")
    void deletedGuideMapCannotReplaceFile() {
        ExhibitionGuideMap map = guideMap(exhibition(true));
        when(guideMapRepository.findById(map.getId())).thenReturn(Optional.of(map));
        ExhibitionGuideMapCreateRequest request = new ExhibitionGuideMapCreateRequest();
        request.setImage(new MockMultipartFile("image", "new.png", "image/png", new byte[]{1}));

        assertExhibitionNotFound(() -> guideMapService.updateGuideMap(map.getId(), request));

        assertEquals("old-image", map.getImageUrl());
        verifyNoInteractions(fileService);
    }

    @Test
    @DisplayName("삭제된 전시의 안내도 삭제는 파일과 DB 행을 보존한다")
    void deletedGuideMapCannotBeHardDeleted() {
        ExhibitionGuideMap map = guideMap(exhibition(true));
        when(guideMapRepository.findById(map.getId())).thenReturn(Optional.of(map));

        assertExhibitionNotFound(() -> guideMapService.deleteGuideMap(map.getId()));

        verifyNoInteractions(fileService);
        verify(guideMapRepository, never()).delete(any());
    }

    @Test
    @DisplayName("삭제된 전시의 협력 구성원 생성은 파일 업로드 전에 차단한다")
    void deletedPartnerCannotCreateMember() {
        Partner partner = Partner.builder().id(UUID.randomUUID()).exhibition(exhibition(true)).build();
        when(partnerRepository.findById(partner.getId())).thenReturn(Optional.of(partner));

        assertExhibitionNotFound(() -> partnerService.createMember(partner.getId(), new PartnerMemberCreateRequest()));

        verifyNoInteractions(fileService, memberRepository);
    }

    @Test
    @DisplayName("삭제된 전시의 주최 SNS는 개별 ID로도 삭제할 수 없다")
    void deletedHostSnsCannotBeDeletedById() {
        Host host = Host.builder().exhibition(exhibition(true)).build();
        HostSns sns = HostSns.builder().id(UUID.randomUUID()).host(host).build();
        when(hostSnsRepository.findById(sns.getId())).thenReturn(Optional.of(sns));

        assertExhibitionNotFound(() -> hostService.deleteHostSns(sns.getId()));

        verify(hostSnsRepository, never()).delete(any());
    }

    @Test
    @DisplayName("BTS는 전시 ID와 BTS ID가 일치해도 삭제된 전시이면 조회할 수 없다")
    void deletedExhibitionBtsDetailIsBlocked() {
        Exhibition exhibition = exhibition(true);
        Bts bts = Bts.builder().id(UUID.randomUUID()).exhibition(exhibition).build();
        when(btsRepository.findById(bts.getId())).thenReturn(Optional.of(bts));

        assertExhibitionNotFound(() -> btsService.getBtsDetail(exhibition.getId(), bts.getId()));
    }

    @Test
    @DisplayName("BTS 목록은 삭제 전시 접근을 차단하되 없는 전시의 빈 목록 응답은 유지한다")
    void btsListPreservesMissingExhibitionBehavior() {
        Exhibition deleted = exhibition(true);
        when(exhibitionRepository.findById(deleted.getId())).thenReturn(Optional.of(deleted));

        assertExhibitionNotFound(() -> btsService.getExhibitionBtsList(deleted.getId()));
        assertTrue(btsService.getExhibitionBtsList(UUID.randomUUID()).isEmpty());
    }

    @Test
    @DisplayName("전시 관리자 세션 검증은 삭제 제외 조회를 사용해 기존 토큰 접근도 막는다")
    void existingExhibitionAdminSessionRequiresNonDeletedExhibition() {
        Account account = Account.builder().id(UUID.randomUUID())
                .role(Role.EXHIBITION_ADMIN).accountStatus(AccountStatus.ACTIVE).build();
        JwtUserDetailsService users = new JwtUserDetailsService(mock(RefreshTokenRepository.class), exhibitionRepository);

        assertThrows(JwtInvalidException.class, () -> users.requireAvailable(account));

        verify(exhibitionRepository).findByAccountIdAndDeletedAtIsNull(account.getId());
    }

    private Exhibition exhibition(boolean deleted) {
        Exhibition exhibition = Exhibition.builder().id(UUID.randomUUID()).slug("sample").build();
        if (deleted) exhibition.softDelete(LocalDateTime.of(2026, 12, 5, 12, 0));
        return exhibition;
    }

    private ExhibitionArtistMap participation(Artist artist, Exhibition exhibition, ExhibitionArtistStatus status) {
        return ExhibitionArtistMap.builder().id(UUID.randomUUID()).artist(artist).exhibition(exhibition).status(status).build();
    }

    private ExhibitionGuideMap guideMap(Exhibition exhibition) {
        return ExhibitionGuideMap.builder().id(UUID.randomUUID()).exhibition(exhibition).imageUrl("old-image").build();
    }

    private void assertExhibitionNotFound(org.junit.jupiter.api.function.Executable action) {
        ExhibitionException exception = assertThrows(ExhibitionException.class, action);
        assertEquals(ExhibitionErrorCode.EXHIBITION_NOT_FOUND, exception.getErrorCode());
    }
}
