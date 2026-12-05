package com.dolog.server.domain.exhibition.service;

import com.dolog.server.domain.account.entity.Account;
import com.dolog.server.domain.account.entity.enums.AccountStatus;
import com.dolog.server.domain.account.entity.enums.Role;
import com.dolog.server.domain.account.repository.AccountRepository;
import com.dolog.server.domain.artist.entity.Artist;
import com.dolog.server.domain.artist.entity.ArtistProfile;
import com.dolog.server.domain.artist.repository.ArtistRepository;
import com.dolog.server.domain.artwork.entity.Artwork;
import com.dolog.server.domain.artwork.entity.ArtworkArtistMap;
import com.dolog.server.domain.artwork.repository.ArtworkRepository;
import com.dolog.server.domain.artwork.support.ArtworkSubmissionCanceller;
import com.dolog.server.domain.artwork.support.file.ArtworkFileHandler;
import com.dolog.server.domain.exhibition.entity.Exhibition;
import com.dolog.server.domain.exhibition.entity.ExhibitionArtistMap;
import com.dolog.server.domain.exhibition.entity.ExhibitionDetail;
import com.dolog.server.domain.exhibition.entity.ExhibitionZone;
import com.dolog.server.domain.exhibition.entity.enums.ExhibitionArtistStatus;
import com.dolog.server.domain.exhibition.exception.ExhibitionErrorCode;
import com.dolog.server.domain.exhibition.exception.ExhibitionException;
import com.dolog.server.domain.exhibition.repository.ExhibitionArtistMapRepository;
import com.dolog.server.domain.exhibition.repository.ExhibitionRepository;
import com.dolog.server.domain.exhibition.web.dto.response.artist.ExhibitionArtistItemResponse;
import com.dolog.server.global.util.FileService;
import com.dolog.server.domain.notification.entity.enums.NotificationType;
import com.dolog.server.domain.exhibition.repository.projection.ArtistArtworkCountProjection;
import com.dolog.server.domain.exhibition.web.dto.response.artist.ExhibitionArtistManageItemResponse;
import org.springframework.data.domain.PageImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.data.domain.PageRequest;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExhibitionArtistServiceImplTest {

    @Mock
    private ArtistRepository artistRepository;

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private ExhibitionRepository exhibitionRepository;

    @Mock
    private ExhibitionArtistMapRepository exhibitionArtistMapRepository;

    @Mock
    private ArtworkRepository artworkRepository;

    @Mock
    private com.dolog.server.domain.notification.service.NotificationService notificationService;

    @Spy
    private ArtworkSubmissionCanceller artworkSubmissionCanceller =
            new ArtworkSubmissionCanceller(new ArtworkFileHandler(mock(FileService.class)));

    @InjectMocks
    private ExhibitionArtistServiceImpl service;

    @Test
    @DisplayName("전시 참여 작가 목록은 이름순으로 정렬하고 전체 인원 수를 반환한다")
    void returnsArtistsSortedByNameWithTotalCount() {
        UUID exhibitionId = UUID.randomUUID();
        ExhibitionArtistItemResponse first =
                new ExhibitionArtistItemResponse(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "김두록",
                        "Dolog Kim",
                        "https://cdn.test/first.webp"
                );
        ExhibitionArtistItemResponse second =
                new ExhibitionArtistItemResponse(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "박두록",
                        null,
                        null
                );

        when(exhibitionRepository.existsByIdAndDeletedAtIsNull(exhibitionId))
                .thenReturn(true);
        when(exhibitionArtistMapRepository.findArtists(exhibitionId))
                .thenReturn(new ArrayList<>(List.of(second, first)));

        var response = service.getArtistsByExhibition(
                exhibitionId,
                "NAME"
        );

        assertEquals(List.of(first, second), response.getArtists());
        assertEquals(2, response.getTotalCount());
        verify(exhibitionArtistMapRepository).findArtists(exhibitionId);
    }

    @Test
    @DisplayName("RANDOM 정렬에서도 참여 작가 목록과 전체 인원 수를 반환한다")
    void returnsArtistsWithTotalCountWhenRandomSortRequested() {
        UUID exhibitionId = UUID.randomUUID();
        ExhibitionArtistItemResponse first =
                new ExhibitionArtistItemResponse(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "김두록",
                        null,
                        null
                );
        ExhibitionArtistItemResponse second =
                new ExhibitionArtistItemResponse(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "박두록",
                        null,
                        null
                );

        when(exhibitionRepository.existsByIdAndDeletedAtIsNull(exhibitionId))
                .thenReturn(true);
        when(exhibitionArtistMapRepository.findArtists(exhibitionId))
                .thenReturn(new ArrayList<>(List.of(first, second)));

        var response = service.getArtistsByExhibition(
                exhibitionId,
                "RANDOM"
        );

        assertEquals(2, response.getArtists().size());
        assertTrue(response.getArtists().containsAll(List.of(first, second)));
        assertEquals(2, response.getTotalCount());
    }

    @Test
    @DisplayName("DELETE 제외는 참여 행을 유지한 채 REMOVED로 전환하고 출품작 연결을 해제한다")
    void softlyRemovesArtistAndCancelsArtworkSubmissions() {
        UUID ownerId = UUID.randomUUID();
        Account owner = account(ownerId, Role.EXHIBITION_ADMIN);
        Exhibition exhibition = lockedExhibition(ownerId);
        Artist artist = artist("제외 대상", "removed-delete@test.com");
        ExhibitionArtistMap map = map(
                exhibition,
                artist,
                ExhibitionArtistStatus.JOINED
        );
        Artwork artwork = artwork(exhibition, artist);

        when(accountRepository.findById(ownerId))
                .thenReturn(Optional.of(owner));
        when(exhibitionArtistMapRepository.findByExhibitionIdAndArtistId(
                exhibition.getId(),
                artist.getId()
        )).thenReturn(Optional.of(map));
        when(artworkRepository.findSubmittedArtworksByExhibitionIdAndArtistIdIn(
                exhibition.getId(),
                List.of(artist.getId())
        )).thenReturn(List.of(artwork));
        when(exhibitionArtistMapRepository.findJoinedArtistIds(
                eq(exhibition.getId()),
                anyCollection()
        )).thenReturn(List.of());

        service.removeArtistFromExhibition(
                ownerId,
                exhibition.getId(),
                artist.getId()
        );

        InOrder lockOrder = inOrder(
                exhibitionRepository,
                accountRepository
        );
        lockOrder.verify(accountRepository).findById(ownerId);
        lockOrder.verify(exhibitionRepository).findByIdAndDeletedAtIsNull(exhibition.getId());
        lockOrder.verify(exhibitionRepository)
                .findNotDeletedByIdForUpdate(exhibition.getId());

        assertEquals(ExhibitionArtistStatus.REMOVED, map.getStatus());
        assertNull(artwork.getExhibition());
        assertNull(artwork.getExhibitionZone());
        verify(exhibitionArtistMapRepository, never()).delete(any());
    }

    @Test
    @DisplayName("제외된 작가의 출품작이 없으면 공동 작가 상태를 조회하지 않는다")
    void skipsArtworkCancellationWhenNoSubmittedArtworkExists() {
        UUID ownerId = UUID.randomUUID();
        Account owner = account(ownerId, Role.EXHIBITION_ADMIN);
        Exhibition exhibition = lockedExhibition(ownerId);
        Artist artist = artist("제외 대상", "no-artwork@test.com");
        ExhibitionArtistMap map = map(
                exhibition,
                artist,
                ExhibitionArtistStatus.JOINED
        );

        when(accountRepository.findById(ownerId))
                .thenReturn(Optional.of(owner));
        when(exhibitionArtistMapRepository.findByExhibitionIdAndArtistId(
                exhibition.getId(),
                artist.getId()
        )).thenReturn(Optional.of(map));
        when(artworkRepository.findSubmittedArtworksByExhibitionIdAndArtistIdIn(
                exhibition.getId(),
                List.of(artist.getId())
        )).thenReturn(List.of());

        service.removeArtistFromExhibition(
                ownerId,
                exhibition.getId(),
                artist.getId()
        );

        assertEquals(ExhibitionArtistStatus.REMOVED, map.getStatus());
        verify(exhibitionArtistMapRepository, never()).findJoinedArtistIds(
                eq(exhibition.getId()),
                anyCollection()
        );
    }

    @Test
    @DisplayName("공동 작가가 참여 중이면 한 작가를 제외해도 공동 작품을 유지한다")
    void keepsJointArtworkWhenCoArtistRemainsJoined() {
        UUID ownerId = UUID.randomUUID();
        Account owner = account(ownerId, Role.EXHIBITION_ADMIN);
        Exhibition exhibition = lockedExhibition(ownerId);
        Artist removedArtist = artist("제외 대상", "removed-joint@test.com");
        Artist joinedArtist = artist("참여 유지", "joined-joint@test.com");
        ExhibitionArtistMap removedMap = map(
                exhibition,
                removedArtist,
                ExhibitionArtistStatus.JOINED
        );
        Artwork artwork = artwork(exhibition, removedArtist, joinedArtist);

        when(accountRepository.findById(ownerId))
                .thenReturn(Optional.of(owner));
        when(exhibitionArtistMapRepository.findByExhibitionIdAndArtistId(
                exhibition.getId(),
                removedArtist.getId()
        )).thenReturn(Optional.of(removedMap));
        when(artworkRepository.findSubmittedArtworksByExhibitionIdAndArtistIdIn(
                exhibition.getId(),
                List.of(removedArtist.getId())
        )).thenReturn(List.of(artwork));
        when(exhibitionArtistMapRepository.findJoinedArtistIds(
                eq(exhibition.getId()),
                anyCollection()
        )).thenReturn(List.of(joinedArtist.getId()));

        service.removeArtistFromExhibition(
                ownerId,
                exhibition.getId(),
                removedArtist.getId()
        );

        assertEquals(ExhibitionArtistStatus.REMOVED, removedMap.getStatus());
        assertSame(exhibition, artwork.getExhibition());
        assertNotNull(artwork.getExhibitionZone());
    }

    @Test
    @DisplayName("공동 작가가 모두 제외되면 공동 작품의 출품을 취소한다")
    void cancelsJointArtworkWhenAllCoArtistsAreRemoved() {
        UUID ownerId = UUID.randomUUID();
        Exhibition exhibition = lockedExhibition(ownerId);
        mockAccount(ownerId, Role.EXHIBITION_ADMIN);
        Artist firstArtist = artist("제외 대상 A", "removed-a@test.com");
        Artist secondArtist = artist("제외 대상 B", "removed-b@test.com");
        ExhibitionArtistMap firstMap = map(
                exhibition,
                firstArtist,
                ExhibitionArtistStatus.JOINED
        );
        ExhibitionArtistMap secondMap = map(
                exhibition,
                secondArtist,
                ExhibitionArtistStatus.JOINED
        );
        Artwork artwork = artwork(exhibition, firstArtist, secondArtist);
        List<UUID> artistIds = List.of(firstArtist.getId(), secondArtist.getId());

        when(exhibitionArtistMapRepository
                .findAllByExhibitionIdAndArtistIdIn(
                        eq(exhibition.getId()),
                        anyCollection()
                ))
                .thenReturn(List.of(firstMap, secondMap));
        when(artworkRepository.findSubmittedArtworksByExhibitionIdAndArtistIdIn(
                exhibition.getId(),
                artistIds
        )).thenReturn(List.of(artwork));
        when(exhibitionArtistMapRepository.findJoinedArtistIds(
                eq(exhibition.getId()),
                anyCollection()
        )).thenReturn(List.of());

        service.updateArtistStatuses(
                ownerId,
                exhibition.getId(),
                artistIds,
                ExhibitionArtistStatus.REMOVED
        );

        assertEquals(ExhibitionArtistStatus.REMOVED, firstMap.getStatus());
        assertEquals(ExhibitionArtistStatus.REMOVED, secondMap.getStatus());
        assertNull(artwork.getExhibition());
        assertNull(artwork.getExhibitionZone());
    }

    @Test
    @DisplayName("전시 관리자는 다른 관리자의 전시에서 작가를 제외할 수 없다")
    void exhibitionAdminCannotRemoveArtistFromAnotherExhibition() {
        UUID actorId = UUID.randomUUID();
        Account actor = account(actorId, Role.EXHIBITION_ADMIN);
        Exhibition exhibition = exhibition(UUID.randomUUID());

        when(accountRepository.findById(actorId))
                .thenReturn(Optional.of(actor));

        assertThrows(
                AccessDeniedException.class,
                () -> service.removeArtistFromExhibition(
                        actorId,
                        exhibition.getId(),
                        UUID.randomUUID()
                )
        );

        verify(exhibitionRepository, never())
                .findByIdForUpdate(exhibition.getId());
        verifyNoInteractions(exhibitionArtistMapRepository);
        verifyNoInteractions(artworkRepository);
    }

    @Test
    @DisplayName("참여 작가는 전시를 나가면 WITHDRAWN으로 전환되고 출품만 취소된다")
    void artistLeavesExhibitionAndKeepsProfile() {
        UUID accountId = UUID.randomUUID();
        Account artistAccount = account(accountId, Role.ARTIST_ADMIN);
        Artist artist = Artist.builder()
                .id(UUID.randomUUID())
                .account(artistAccount)
                .nameKo("나가는 작가")
                .build();
        Exhibition exhibition = buildExhibition(UUID.randomUUID());
        ExhibitionArtistMap map = map(
                exhibition,
                artist,
                ExhibitionArtistStatus.JOINED
        );
        ArtistProfile profile = ArtistProfile.builder()
                .id(UUID.randomUUID())
                .artist(artist)
                .nameKo("유지할 프로필")
                .build();
        artist.linkProfile(profile);
        Artwork artwork = artwork(exhibition, artist);
        artwork.getArtworkArtistMaps().get(0).linkProfile(profile);

        when(artistRepository.findByAccountId(accountId))
                .thenReturn(Optional.of(artist));
        when(exhibitionArtistMapRepository
                .existsByExhibitionIdAndArtistIdAndStatusIn(
                        exhibition.getId(),
                        artist.getId(),
                        List.of(ExhibitionArtistStatus.JOINED, ExhibitionArtistStatus.PENDING)
                ))
                .thenReturn(true);
        when(exhibitionRepository.findNotDeletedByIdForUpdate(exhibition.getId()))
                .thenReturn(Optional.of(exhibition));
        when(exhibitionArtistMapRepository.findByExhibitionIdAndArtistId(
                exhibition.getId(),
                artist.getId()
        )).thenReturn(Optional.of(map));
        when(artworkRepository.findSubmittedArtworksByExhibitionIdAndArtistIdIn(
                exhibition.getId(),
                List.of(artist.getId())
        )).thenReturn(List.of(artwork));
        when(exhibitionArtistMapRepository.findJoinedArtistIds(
                eq(exhibition.getId()),
                anyCollection()
        )).thenReturn(List.of());

        service.leaveExhibition(accountId, exhibition.getId());

        InOrder lockOrder = inOrder(
                artistRepository,
                exhibitionArtistMapRepository,
                exhibitionRepository
        );
        lockOrder.verify(artistRepository).findByAccountId(accountId);
        lockOrder.verify(exhibitionArtistMapRepository)
                .existsByExhibitionIdAndArtistIdAndStatusIn(
                        exhibition.getId(),
                        artist.getId(),
                        List.of(ExhibitionArtistStatus.JOINED, ExhibitionArtistStatus.PENDING)
                );
        lockOrder.verify(exhibitionRepository)
                .findNotDeletedByIdForUpdate(exhibition.getId());
        lockOrder.verify(exhibitionArtistMapRepository)
                .findByExhibitionIdAndArtistId(
                        exhibition.getId(),
                        artist.getId()
                );

        assertEquals(ExhibitionArtistStatus.WITHDRAWN, map.getStatus());
        assertNull(artwork.getExhibition());
        assertNull(artwork.getExhibitionZone());
        assertNull(artwork.getArtworkArtistMaps().get(0).getArtistProfile());
        assertEquals("유지할 프로필", profile.getNameKo());
        verify(artworkSubmissionCanceller).cancel(artwork);
        verify(exhibitionArtistMapRepository, never()).delete(any());
        verifyNoInteractions(accountRepository);
        verify(notificationService).send(eq(exhibition.getAccount()), eq(NotificationType.ARTIST_WITHDRAWN),
                argThat(payload -> "유지할 프로필".equals(payload.get("artistName"))), eq(exhibition.getId()));
    }

    @Test
    @DisplayName("참여 중이지 않은 작가는 전시 행 락 없이 404를 받는다")
    void nonJoinedArtistCannotLeaveExhibition() {
        UUID accountId = UUID.randomUUID();
        UUID exhibitionId = UUID.randomUUID();
        Artist artist = artist("미참여 작가", "not-joined@test.com");

        when(artistRepository.findByAccountId(accountId))
                .thenReturn(Optional.of(artist));
        when(exhibitionArtistMapRepository
                .existsByExhibitionIdAndArtistIdAndStatusIn(
                        exhibitionId,
                        artist.getId(),
                        List.of(ExhibitionArtistStatus.JOINED, ExhibitionArtistStatus.PENDING)
                ))
                .thenReturn(false);

        ExhibitionException exception = assertThrows(
                ExhibitionException.class,
                () -> service.leaveExhibition(accountId, exhibitionId)
        );

        assertEquals(
                ExhibitionErrorCode.EXHIBITION_ARTIST_NOT_JOINED,
                exception.getErrorCode()
        );
        verify(exhibitionRepository, never()).findByIdForUpdate(any());
        verifyNoInteractions(artworkRepository);
    }

    @Test
    @DisplayName("수락 대기중(PENDING)인 작가도 같은 나가기 API로 참여 신청을 취소하면 WITHDRAWN으로 전환되고, 어드민에겐 신청 취소 알림이 간다")
    void pendingArtistCancelsJoinRequestViaLeaveExhibition() {
        UUID accountId = UUID.randomUUID();
        Artist artist = artist("대기중 작가", "pending@test.com");
        Exhibition exhibition = buildExhibition(UUID.randomUUID());
        ExhibitionArtistMap map = map(exhibition, artist, ExhibitionArtistStatus.PENDING);

        when(artistRepository.findByAccountId(accountId))
                .thenReturn(Optional.of(artist));
        when(exhibitionArtistMapRepository
                .existsByExhibitionIdAndArtistIdAndStatusIn(
                        exhibition.getId(),
                        artist.getId(),
                        List.of(ExhibitionArtistStatus.JOINED, ExhibitionArtistStatus.PENDING)
                ))
                .thenReturn(true);
        when(exhibitionRepository.findNotDeletedByIdForUpdate(exhibition.getId()))
                .thenReturn(Optional.of(exhibition));
        when(exhibitionArtistMapRepository.findByExhibitionIdAndArtistId(
                exhibition.getId(),
                artist.getId()
        )).thenReturn(Optional.of(map));
        when(artworkRepository.findSubmittedArtworksByExhibitionIdAndArtistIdIn(
                exhibition.getId(),
                List.of(artist.getId())
        )).thenReturn(List.of());

        service.leaveExhibition(accountId, exhibition.getId());

        assertEquals(ExhibitionArtistStatus.WITHDRAWN, map.getStatus());
        verify(notificationService).send(eq(exhibition.getAccount()), eq(NotificationType.ARTIST_JOIN_CANCELLED),
                any(), eq(exhibition.getId()));
    }

    @Test
    @DisplayName("락 대기 중 참여 상태가 바뀌면 출품을 건드리지 않고 404를 반환한다")
    void rechecksJoinedStatusAfterExhibitionLock() {
        UUID accountId = UUID.randomUUID();
        Artist artist = artist("이미 제외된 작가", "removed-race@test.com");
        Exhibition exhibition = buildExhibition(UUID.randomUUID());
        ExhibitionArtistMap removedMap = map(
                exhibition,
                artist,
                ExhibitionArtistStatus.REMOVED
        );

        when(artistRepository.findByAccountId(accountId))
                .thenReturn(Optional.of(artist));
        when(exhibitionArtistMapRepository
                .existsByExhibitionIdAndArtistIdAndStatusIn(
                        exhibition.getId(),
                        artist.getId(),
                        List.of(ExhibitionArtistStatus.JOINED, ExhibitionArtistStatus.PENDING)
                ))
                .thenReturn(true);
        when(exhibitionRepository.findNotDeletedByIdForUpdate(exhibition.getId()))
                .thenReturn(Optional.of(exhibition));
        when(exhibitionArtistMapRepository.findByExhibitionIdAndArtistId(
                exhibition.getId(),
                artist.getId()
        )).thenReturn(Optional.of(removedMap));

        ExhibitionException exception = assertThrows(
                ExhibitionException.class,
                () -> service.leaveExhibition(accountId, exhibition.getId())
        );

        assertEquals(
                ExhibitionErrorCode.EXHIBITION_ARTIST_NOT_JOINED,
                exception.getErrorCode()
        );
        assertEquals(ExhibitionArtistStatus.REMOVED, removedMap.getStatus());
        verifyNoInteractions(artworkRepository);
    }

    @Test
    @DisplayName("참여 중인 공동 작가가 남아 있으면 나가도 공동 작품은 전시에 유지한다")
    void leavingArtistKeepsJointArtworkWhenCoArtistRemainsJoined() {
        UUID accountId = UUID.randomUUID();
        Artist leavingArtist = artist("나가는 공동 작가", "leaving-joint@test.com");
        Artist joinedArtist = artist("남는 공동 작가", "remaining-joint@test.com");
        Exhibition exhibition = buildExhibition(UUID.randomUUID());
        ExhibitionArtistMap leavingMap = map(
                exhibition,
                leavingArtist,
                ExhibitionArtistStatus.JOINED
        );
        Artwork artwork = artwork(exhibition, leavingArtist, joinedArtist);

        when(artistRepository.findByAccountId(accountId))
                .thenReturn(Optional.of(leavingArtist));
        when(exhibitionArtistMapRepository
                .existsByExhibitionIdAndArtistIdAndStatusIn(
                        exhibition.getId(),
                        leavingArtist.getId(),
                        List.of(ExhibitionArtistStatus.JOINED, ExhibitionArtistStatus.PENDING)
                ))
                .thenReturn(true);
        when(exhibitionRepository.findNotDeletedByIdForUpdate(exhibition.getId()))
                .thenReturn(Optional.of(exhibition));
        when(exhibitionArtistMapRepository.findByExhibitionIdAndArtistId(
                exhibition.getId(),
                leavingArtist.getId()
        )).thenReturn(Optional.of(leavingMap));
        when(artworkRepository.findSubmittedArtworksByExhibitionIdAndArtistIdIn(
                exhibition.getId(),
                List.of(leavingArtist.getId())
        )).thenReturn(List.of(artwork));
        when(exhibitionArtistMapRepository.findJoinedArtistIds(
                eq(exhibition.getId()),
                anyCollection()
        )).thenReturn(List.of(joinedArtist.getId()));

        service.leaveExhibition(accountId, exhibition.getId());

        assertEquals(ExhibitionArtistStatus.WITHDRAWN, leavingMap.getStatus());
        assertSame(exhibition, artwork.getExhibition());
        assertNotNull(artwork.getExhibitionZone());
        verify(artworkSubmissionCanceller, never()).cancel(artwork);
    }

    @Test
    @DisplayName("전시 관리자는 자신의 전시에 작가를 즉시 JOINED 상태로 추가한다")
    void exhibitionAdminAddsArtistAsJoined() {
        UUID ownerId = UUID.randomUUID();
        Account owner = account(ownerId, Role.EXHIBITION_ADMIN);
        Exhibition exhibition = exhibition(ownerId);
        Artist artist = artist("직접 추가", "direct@test.com");
        UUID mapId = UUID.randomUUID();

        when(accountRepository.findById(ownerId))
                .thenReturn(Optional.of(owner));
        when(artistRepository.findById(artist.getId()))
                .thenReturn(Optional.of(artist));
        when(exhibitionArtistMapRepository.findByExhibitionIdAndArtistId(
                exhibition.getId(),
                artist.getId()
        )).thenReturn(Optional.empty());
        when(exhibitionArtistMapRepository.save(any(ExhibitionArtistMap.class)))
                .thenAnswer(invocation -> {
                    ExhibitionArtistMap unsaved = invocation.getArgument(0);
                    return ExhibitionArtistMap.builder()
                            .id(mapId)
                            .exhibition(unsaved.getExhibition())
                            .artist(unsaved.getArtist())
                            .status(unsaved.getStatus())
                            .greeting(unsaved.getGreeting())
                            .build();
                });
        var response = service.addArtistToExhibition(
                ownerId,
                exhibition.getId(),
                artist.getId()
        );

        assertEquals(mapId, response.exhibitionArtistId());
        assertEquals(ExhibitionArtistStatus.JOINED, response.status());

    }

    @Test
    @DisplayName("두록 관리자는 자신이 소유하지 않은 전시에도 작가를 추가할 수 있다")
    void dologAdminCanAddArtistToAnyExhibition() {
        UUID ownerId = UUID.randomUUID();
        UUID dologAdminId = UUID.randomUUID();
        Account dologAdmin = account(dologAdminId, Role.DOLOG_ADMIN);
        Exhibition exhibition = exhibition(ownerId);
        Artist artist = artist("두록 추가", "dolog@test.com");
        UUID mapId = UUID.randomUUID();

        when(accountRepository.findById(dologAdminId))
                .thenReturn(Optional.of(dologAdmin));
        when(artistRepository.findById(artist.getId()))
                .thenReturn(Optional.of(artist));
        when(exhibitionArtistMapRepository.findByExhibitionIdAndArtistId(
                exhibition.getId(),
                artist.getId()
        )).thenReturn(Optional.empty());
        when(exhibitionArtistMapRepository.save(any(ExhibitionArtistMap.class)))
                .thenAnswer(invocation -> {
                    ExhibitionArtistMap unsaved = invocation.getArgument(0);
                    return ExhibitionArtistMap.builder()
                            .id(mapId)
                            .exhibition(unsaved.getExhibition())
                            .artist(unsaved.getArtist())
                            .status(unsaved.getStatus())
                            .build();
                });
        var response = service.addArtistToExhibition(
                dologAdminId,
                exhibition.getId(),
                artist.getId()
        );

        assertEquals(mapId, response.exhibitionArtistId());
        assertEquals(ExhibitionArtistStatus.JOINED, response.status());
    }

    @Test
    @DisplayName("기존 참여 이력은 새 행을 만들지 않고 JOINED로 복구하며 greeting을 보존한다")
    void reusesExistingParticipationHistory() {
        UUID ownerId = UUID.randomUUID();
        Account owner = account(ownerId, Role.EXHIBITION_ADMIN);
        Exhibition exhibition = exhibition(ownerId);
        Artist artist = artist("재추가", "readd@test.com");
        ExhibitionArtistMap existingMap = ExhibitionArtistMap.builder()
                .id(UUID.randomUUID())
                .exhibition(exhibition)
                .artist(artist)
                .status(ExhibitionArtistStatus.REMOVED)
                .greeting("기존 인사말")
                .build();

        when(accountRepository.findById(ownerId))
                .thenReturn(Optional.of(owner));
        when(artistRepository.findById(artist.getId()))
                .thenReturn(Optional.of(artist));
        when(exhibitionArtistMapRepository.findByExhibitionIdAndArtistId(
                exhibition.getId(),
                artist.getId()
        )).thenReturn(Optional.of(existingMap));
        var response = service.addArtistToExhibition(
                ownerId,
                exhibition.getId(),
                artist.getId()
        );

        assertEquals(existingMap.getId(), response.exhibitionArtistId());
        assertEquals(ExhibitionArtistStatus.JOINED, existingMap.getStatus());
        assertEquals("기존 인사말", existingMap.getGreeting());
        verify(exhibitionArtistMapRepository, never())
                .save(any(ExhibitionArtistMap.class));
    }

    @Test
    @DisplayName("이미 JOINED 상태인 작가는 중복 추가할 수 없다")
    void rejectsAlreadyJoinedArtist() {
        UUID ownerId = UUID.randomUUID();
        Account owner = account(ownerId, Role.EXHIBITION_ADMIN);
        Exhibition exhibition = exhibition(ownerId);
        Artist artist = artist("이미 참여", "joined-direct@test.com");
        ExhibitionArtistMap existingMap = map(
                exhibition,
                artist,
                ExhibitionArtistStatus.JOINED
        );

        when(accountRepository.findById(ownerId))
                .thenReturn(Optional.of(owner));
        when(artistRepository.findById(artist.getId()))
                .thenReturn(Optional.of(artist));
        when(exhibitionArtistMapRepository.findByExhibitionIdAndArtistId(
                exhibition.getId(),
                artist.getId()
        )).thenReturn(Optional.of(existingMap));

        ExhibitionException exception = assertThrows(
                ExhibitionException.class,
                () -> service.addArtistToExhibition(
                        ownerId,
                        exhibition.getId(),
                        artist.getId()
                )
        );

        assertEquals(
                ExhibitionErrorCode.EXHIBITION_ARTIST_ALREADY_EXISTS,
                exception.getErrorCode()
        );
        assertEquals(409, exception.getErrorCode().getHttpStatus());
    }

    @Test
    @DisplayName("전시 관리자는 다른 관리자의 전시에 작가를 추가할 수 없다")
    void exhibitionAdminCannotAddArtistToAnotherExhibition() {
        UUID actorId = UUID.randomUUID();
        Account actor = account(actorId, Role.EXHIBITION_ADMIN);
        Exhibition exhibition = exhibition(UUID.randomUUID());

        when(accountRepository.findById(actorId))
                .thenReturn(Optional.of(actor));

        assertThrows(
                AccessDeniedException.class,
                () -> service.addArtistToExhibition(
                        actorId,
                        exhibition.getId(),
                        UUID.randomUUID()
                )
        );

        verifyNoInteractions(artistRepository);
        verifyNoInteractions(exhibitionArtistMapRepository);
    }

    @Test
    @DisplayName("대기 중인 작가를 일괄 수락한다")
    void acceptsPendingArtists() {
        UUID ownerId = UUID.randomUUID();
        Exhibition exhibition = lockedExhibition(ownerId);
        mockAccount(ownerId, Role.EXHIBITION_ADMIN);
        Artist firstArtist = artist("첫 번째", "first@test.com");
        Artist secondArtist = artist("두 번째", "second@test.com");
        ExhibitionArtistMap firstMap = map(
                exhibition,
                firstArtist,
                ExhibitionArtistStatus.PENDING
        );
        ExhibitionArtistMap secondMap = map(
                exhibition,
                secondArtist,
                ExhibitionArtistStatus.PENDING
        );
        List<UUID> artistIds = List.of(
                firstArtist.getId(),
                secondArtist.getId()
        );

        when(exhibitionArtistMapRepository
                .findAllByExhibitionIdAndArtistIdIn(
                        eq(exhibition.getId()),
                        anyCollection()
                ))
                .thenReturn(List.of(firstMap, secondMap));
        var response = service.updateArtistStatuses(
                ownerId,
                exhibition.getId(),
                artistIds,
                ExhibitionArtistStatus.JOINED
        );

        assertEquals(2, response.updatedCount());
        assertEquals(ExhibitionArtistStatus.JOINED, firstMap.getStatus());
        assertEquals(ExhibitionArtistStatus.JOINED, secondMap.getStatus());

    }

    @Test
    @DisplayName("일괄 요청 중 잘못된 상태 전이가 있으면 어떤 작가도 변경하지 않는다")
    void rejectsWholeRequestWhenAnyTransitionIsInvalid() {
        UUID ownerId = UUID.randomUUID();
        Exhibition exhibition = lockedExhibition(ownerId);
        mockAccount(ownerId, Role.EXHIBITION_ADMIN);
        Artist pendingArtist = artist("대기", "pending@test.com");
        Artist joinedArtist = artist("참여", "joined@test.com");
        ExhibitionArtistMap pendingMap = map(
                exhibition,
                pendingArtist,
                ExhibitionArtistStatus.PENDING
        );
        ExhibitionArtistMap joinedMap = map(
                exhibition,
                joinedArtist,
                ExhibitionArtistStatus.JOINED
        );

        when(exhibitionArtistMapRepository
                .findAllByExhibitionIdAndArtistIdIn(
                        eq(exhibition.getId()),
                        anyCollection()
                ))
                .thenReturn(List.of(pendingMap, joinedMap));

        ExhibitionException exception = assertThrows(
                ExhibitionException.class,
                () -> service.updateArtistStatuses(
                        ownerId,
                        exhibition.getId(),
                        List.of(pendingArtist.getId(), joinedArtist.getId()),
                        ExhibitionArtistStatus.JOINED
                )
        );

        assertEquals(
                ExhibitionErrorCode.EXHIBITION_ARTIST_STATUS_INVALID,
                exception.getErrorCode()
        );
        assertEquals(ExhibitionArtistStatus.PENDING, pendingMap.getStatus());
        assertEquals(ExhibitionArtistStatus.JOINED, joinedMap.getStatus());
    }

    @Test
    @DisplayName("대기 중인 작가를 일괄 거절한다")
    void deniesPendingArtist() {
        UUID ownerId = UUID.randomUUID();
        Exhibition exhibition = lockedExhibition(ownerId);
        mockAccount(ownerId, Role.EXHIBITION_ADMIN);
        Artist artist = artist("거절 대상", "denied@test.com");
        ExhibitionArtistMap map = map(
                exhibition,
                artist,
                ExhibitionArtistStatus.PENDING
        );

        when(exhibitionArtistMapRepository
                .findAllByExhibitionIdAndArtistIdIn(
                        eq(exhibition.getId()),
                        anyCollection()
                ))
                .thenReturn(List.of(map));

        var response = service.updateArtistStatuses(
                ownerId,
                exhibition.getId(),
                List.of(artist.getId()),
                ExhibitionArtistStatus.DENIED
        );

        assertEquals(1, response.updatedCount());
        assertEquals(ExhibitionArtistStatus.DENIED, map.getStatus());
    }

    @Test
    @DisplayName("두록 관리자는 자신이 소유하지 않은 전시의 작가 상태도 변경할 수 있다")
    void dologAdminCanUpdateArtistStatusesForAnyExhibition() {
        UUID ownerId = UUID.randomUUID();
        UUID dologAdminId = UUID.randomUUID();
        Exhibition exhibition = lockedExhibition(ownerId);
        mockAccount(dologAdminId, Role.DOLOG_ADMIN);
        Artist artist = artist("거절 대상", "dolog-status@test.com");
        ExhibitionArtistMap map = map(
                exhibition,
                artist,
                ExhibitionArtistStatus.PENDING
        );

        when(exhibitionArtistMapRepository
                .findAllByExhibitionIdAndArtistIdIn(
                        eq(exhibition.getId()),
                        anyCollection()
                ))
                .thenReturn(List.of(map));

        var response = service.updateArtistStatuses(
                dologAdminId,
                exhibition.getId(),
                List.of(artist.getId()),
                ExhibitionArtistStatus.DENIED
        );

        assertEquals(1, response.updatedCount());
        assertEquals(ExhibitionArtistStatus.DENIED, map.getStatus());
    }

    @Test
    @DisplayName("참여 중인 작가는 관리자에 의해 제외 상태로 변경될 수 있다")
    void removesJoinedArtist() {
        UUID ownerId = UUID.randomUUID();
        Exhibition exhibition = lockedExhibition(ownerId);
        mockAccount(ownerId, Role.EXHIBITION_ADMIN);
        Artist artist = artist("제외 대상", "removed@test.com");
        ExhibitionArtistMap map = map(
                exhibition,
                artist,
                ExhibitionArtistStatus.JOINED
        );
        Artwork artwork = artwork(exhibition, artist);

        when(exhibitionArtistMapRepository
                .findAllByExhibitionIdAndArtistIdIn(
                        eq(exhibition.getId()),
                        anyCollection()
                ))
                .thenReturn(List.of(map));
        when(artworkRepository.findSubmittedArtworksByExhibitionIdAndArtistIdIn(
                exhibition.getId(),
                List.of(artist.getId())
        )).thenReturn(List.of(artwork));
        when(exhibitionArtistMapRepository.findJoinedArtistIds(
                eq(exhibition.getId()),
                anyCollection()
        )).thenReturn(List.of());

        service.updateArtistStatuses(
                ownerId,
                exhibition.getId(),
                List.of(artist.getId()),
                ExhibitionArtistStatus.REMOVED
        );

        InOrder lockOrder = inOrder(
                exhibitionRepository,
                accountRepository
        );
        lockOrder.verify(accountRepository).findById(ownerId);
        lockOrder.verify(exhibitionRepository).findByIdAndDeletedAtIsNull(exhibition.getId());
        lockOrder.verify(exhibitionRepository)
                .findNotDeletedByIdForUpdate(exhibition.getId());

        assertEquals(ExhibitionArtistStatus.REMOVED, map.getStatus());
        assertNull(artwork.getExhibition());
        assertNull(artwork.getExhibitionZone());
    }

    @Test
    @DisplayName("다른 전시 관리자의 전시 상태를 변경할 수 없다")
    void rejectsDifferentExhibitionOwner() {
        UUID ownerId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        Exhibition exhibition = exhibition(ownerId);
        mockAccount(actorId, Role.EXHIBITION_ADMIN);

        assertThrows(
                AccessDeniedException.class,
                () -> service.updateArtistStatuses(
                        actorId,
                        exhibition.getId(),
                        List.of(UUID.randomUUID()),
                        ExhibitionArtistStatus.JOINED
                )
        );

        verify(exhibitionRepository, never())
                .findByIdForUpdate(exhibition.getId());
        verifyNoInteractions(exhibitionArtistMapRepository);
    }

    @Test
    @DisplayName("일괄 변경 API에서 PENDING과 WITHDRAWN은 목표 상태로 받을 수 없다")
    void rejectsUnsupportedTargetStatus() {
        UUID ownerId = UUID.randomUUID();
        Exhibition exhibition = lockedExhibition(ownerId);
        mockAccount(ownerId, Role.EXHIBITION_ADMIN);

        for (ExhibitionArtistStatus targetStatus : List.of(
                ExhibitionArtistStatus.PENDING,
                ExhibitionArtistStatus.WITHDRAWN
        )) {
            ExhibitionException exception = assertThrows(
                    ExhibitionException.class,
                    () -> service.updateArtistStatuses(
                            ownerId,
                            exhibition.getId(),
                            List.of(UUID.randomUUID()),
                            targetStatus
                    )
            );

            assertEquals(
                    ExhibitionErrorCode.EXHIBITION_ARTIST_STATUS_INVALID,
                    exception.getErrorCode()
            );
        }

        verifyNoInteractions(exhibitionArtistMapRepository);
    }

    @Test
    @DisplayName("요청한 작가 중 전시 참여 관계가 없는 작가가 있으면 전체 요청을 거절한다")
    void rejectsWholeRequestWhenAnyArtistMapIsMissing() {
        UUID ownerId = UUID.randomUUID();
        Exhibition exhibition = lockedExhibition(ownerId);
        mockAccount(ownerId, Role.EXHIBITION_ADMIN);
        Artist existingArtist = artist("신청자", "applicant@test.com");
        ExhibitionArtistMap existingMap = map(
                exhibition,
                existingArtist,
                ExhibitionArtistStatus.PENDING
        );

        when(exhibitionArtistMapRepository
                .findAllByExhibitionIdAndArtistIdIn(
                        eq(exhibition.getId()),
                        anyCollection()
                ))
                .thenReturn(List.of(existingMap));

        ExhibitionException exception = assertThrows(
                ExhibitionException.class,
                () -> service.updateArtistStatuses(
                        ownerId,
                        exhibition.getId(),
                        List.of(existingArtist.getId(), UUID.randomUUID()),
                        ExhibitionArtistStatus.JOINED
                )
        );

        assertEquals(
                ExhibitionErrorCode.EXHIBITION_ARTIST_NOT_FOUND,
                exception.getErrorCode()
        );
        assertEquals(ExhibitionArtistStatus.PENDING, existingMap.getStatus());
    }

    @Test
    @DisplayName("참여 코드는 앞뒤 공백을 제거하고 대문자로 정규화해 검증한다")
    void normalizesJoinCodeWhenValidating() {
        UUID accountId = UUID.randomUUID();
        Artist artist = artist("신청 작가", "join-validate@test.com");
        Exhibition exhibition = joinableExhibition(
                "2345ABCD",
                null
        );

        when(artistRepository.findByAccountId(accountId))
                .thenReturn(Optional.of(artist));
        when(exhibitionRepository.findByArtistJoinCodeAndDeletedAtIsNull("2345ABCD"))
                .thenReturn(Optional.of(exhibition));
        when(exhibitionArtistMapRepository.findByExhibitionIdAndArtistId(
                exhibition.getId(),
                artist.getId()
        )).thenReturn(Optional.empty());

        var response = service.validateJoinCode(
                accountId,
                "  2345abcd  "
        );

        assertEquals(exhibition.getId(), response.exhibitionId());
        assertEquals("졸업전시", response.exhibitionTitle());
        assertNull(response.greetingFormat());
        verify(exhibitionRepository).findByArtistJoinCodeAndDeletedAtIsNull("2345ABCD");
    }

    @Test
    @DisplayName("신규 작가는 PENDING 상태로 전시 참여를 신청한다")
    void appliesToExhibitionAsPending() {
        UUID accountId = UUID.randomUUID();
        Artist artist = artist("기본이름", "join-new@test.com");
        artist.getProfile().updateProfile("프로필이름", null, null, null, null, null);
        Exhibition exhibition = joinableExhibition(
                "2345ABCD",
                null
        );

        when(artistRepository.findByAccountId(accountId))
                .thenReturn(Optional.of(artist));
        when(exhibitionRepository.findByArtistJoinCodeAndDeletedAtIsNull("2345ABCD"))
                .thenReturn(Optional.of(exhibition));
        when(exhibitionArtistMapRepository.findByExhibitionIdAndArtistId(
                exhibition.getId(),
                artist.getId()
        )).thenReturn(Optional.empty());
        when(exhibitionArtistMapRepository.save(any()))
                .thenAnswer(invocation -> invocation.getArgument(0));

        var response = service.joinExhibition(
                accountId,
                "2345ABCD",
                "  참여하고 싶습니다  "
        );

        ArgumentCaptor<ExhibitionArtistMap> mapCaptor =
                ArgumentCaptor.forClass(ExhibitionArtistMap.class);
        verify(exhibitionArtistMapRepository).save(mapCaptor.capture());

        ExhibitionArtistMap savedMap = mapCaptor.getValue();
        assertEquals(ExhibitionArtistStatus.PENDING, savedMap.getStatus());
        assertEquals("참여하고 싶습니다", savedMap.getGreeting());
        assertSame(exhibition, savedMap.getExhibition());
        assertSame(artist, savedMap.getArtist());
        assertEquals(exhibition.getId(), response.exhibitionId());
        assertEquals(ExhibitionArtistStatus.PENDING, response.status());
        verify(notificationService).send(eq(exhibition.getAccount()), eq(NotificationType.ARTIST_JOIN_REQUESTED),
                argThat(payload -> "프로필이름".equals(payload.get("artistName"))), eq(exhibition.getId()));
    }

    @Test
    @DisplayName("거절된 작가는 기존 참여 관계를 PENDING 상태로 되돌려 재신청한다")
    void reappliesWithExistingArtistMap() {
        UUID accountId = UUID.randomUUID();
        Artist artist = artist("재신청 작가", "join-reapply@test.com");
        Exhibition exhibition = joinableExhibition(
                "2345ABCD",
                null
        );
        ExhibitionArtistMap existingMap = ExhibitionArtistMap.builder()
                .id(UUID.randomUUID())
                .exhibition(exhibition)
                .artist(artist)
                .status(ExhibitionArtistStatus.DENIED)
                .greeting("기존 인사말")
                .build();

        when(artistRepository.findByAccountId(accountId))
                .thenReturn(Optional.of(artist));
        when(exhibitionRepository.findByArtistJoinCodeAndDeletedAtIsNull("2345ABCD"))
                .thenReturn(Optional.of(exhibition));
        when(exhibitionArtistMapRepository.findByExhibitionIdAndArtistId(
                exhibition.getId(),
                artist.getId()
        )).thenReturn(Optional.of(existingMap));

        var response = service.joinExhibition(
                accountId,
                "2345ABCD",
                "  다시 신청합니다  "
        );

        assertEquals(ExhibitionArtistStatus.PENDING, existingMap.getStatus());
        assertEquals("다시 신청합니다", existingMap.getGreeting());
        assertEquals(ExhibitionArtistStatus.PENDING, response.status());
        verify(exhibitionArtistMapRepository, never()).save(any());
    }

    @Test
    @DisplayName("만료된 참여 코드로는 검증할 수 없다")
    void rejectsExpiredJoinCode() {
        UUID accountId = UUID.randomUUID();
        Artist artist = artist("신청 작가", "join-expired@test.com");
        Exhibition exhibition = joinableExhibition(
                "2345ABCD",
                LocalDateTime.now().minusMinutes(1)
        );

        when(artistRepository.findByAccountId(accountId))
                .thenReturn(Optional.of(artist));
        when(exhibitionRepository.findByArtistJoinCodeAndDeletedAtIsNull("2345ABCD"))
                .thenReturn(Optional.of(exhibition));

        ExhibitionException exception = assertThrows(
                ExhibitionException.class,
                () -> service.validateJoinCode(accountId, "2345ABCD")
        );

        assertEquals(
                ExhibitionErrorCode.ARTIST_JOIN_CODE_EXPIRED,
                exception.getErrorCode()
        );
        verifyNoInteractions(exhibitionArtistMapRepository);
    }

    @Test
    @DisplayName("전시 관리자는 상태와 검색 조건으로 자신의 전시 작가를 조회한다")
    void getsArtistsForManagementWithFilters() {
        UUID ownerId = UUID.randomUUID();
        Account owner = account(ownerId, Role.EXHIBITION_ADMIN);
        Exhibition exhibition = exhibition(ownerId);

        Artist pendingArtist = artist("김지우", "jiwoo@test.com");
        ExhibitionArtistMap pendingMap = ExhibitionArtistMap.builder()
                .id(UUID.randomUUID())
                .exhibition(exhibition)
                .artist(pendingArtist)
                .status(ExhibitionArtistStatus.PENDING)
                .greeting("전시에 참여하고 싶습니다.")
                .build();

        PageRequest pageable = PageRequest.of(0, 10);

        when(accountRepository.findById(ownerId))
                .thenReturn(Optional.of(owner));
        when(exhibitionArtistMapRepository.findArtistsForManagement(
                exhibition.getId(),
                ExhibitionArtistStatus.PENDING,
                "지우",
                pageable
        )).thenReturn(new PageImpl<>(
                List.of(pendingMap),
                pageable,
                1
        ));

        var response = service.getArtistsForManagement(
                ownerId,
                exhibition.getId(),
                ExhibitionArtistStatus.PENDING,
                "  지우  ",
                0,
                10
        );

        assertEquals(1, response.artists().size());
        ExhibitionArtistManageItemResponse responseItem =
                response.artists().get(0);
        assertEquals(pendingArtist.getId(), responseItem.artistId());
        assertEquals(pendingArtist.getProfile().getId(), responseItem.profileId());
        assertEquals("김지우", responseItem.nameKo());
        assertEquals("jiwoo@test.com", responseItem.email());
        assertEquals(
                "전시에 참여하고 싶습니다.",
                responseItem.greeting()
        );
        assertNull(responseItem.artworkCount());
        assertEquals(1, response.totalCount());
        assertEquals(1, response.totalPages());

        verify(exhibitionArtistMapRepository).findArtistsForManagement(
                exhibition.getId(),
                ExhibitionArtistStatus.PENDING,
                "지우",
                pageable
        );
        verify(
                exhibitionArtistMapRepository,
                never()
        ).countArtworksByArtistIds(any(), anyCollection());
    }

    @Test
    @DisplayName("공통 프로필이 없는 작가는 관리자용 목록에서 profileId 가 null 이다")
    void returnsNullProfileIdForArtistWithoutProfile() {
        UUID ownerId = UUID.randomUUID();
        Account owner = account(ownerId, Role.EXHIBITION_ADMIN);
        Exhibition exhibition = exhibition(ownerId);
        Artist artistWithoutProfile = Artist.builder()
                .id(UUID.randomUUID())
                .nameKo("프로필없음")
                .build();
        ExhibitionArtistMap pendingMap = map(
                exhibition,
                artistWithoutProfile,
                ExhibitionArtistStatus.PENDING
        );
        PageRequest pageable = PageRequest.of(0, 10);

        when(accountRepository.findById(ownerId))
                .thenReturn(Optional.of(owner));
        when(exhibitionArtistMapRepository.findArtistsForManagement(
                exhibition.getId(),
                ExhibitionArtistStatus.PENDING,
                null,
                pageable
        )).thenReturn(new PageImpl<>(List.of(pendingMap), pageable, 1));

        var response = service.getArtistsForManagement(
                ownerId,
                exhibition.getId(),
                ExhibitionArtistStatus.PENDING,
                null,
                0,
                10
        );

        ExhibitionArtistManageItemResponse responseItem = response.artists().get(0);
        assertEquals(artistWithoutProfile.getId(), responseItem.artistId());
        assertNull(responseItem.profileId());
        assertNull(responseItem.nameKo());
    }

    @Test
    @DisplayName("JOINED 작가 목록은 현재 페이지 작가들의 작품 수를 한 번에 조회한다")
    void getsArtworkCountsForJoinedArtists() {
        UUID ownerId = UUID.randomUUID();
        Account owner = account(ownerId, Role.EXHIBITION_ADMIN);
        Exhibition exhibition = exhibition(ownerId);
        Artist joinedArtist = artist("김지우", "jiwoo@test.com");
        ExhibitionArtistMap joinedMap = map(
                exhibition,
                joinedArtist,
                ExhibitionArtistStatus.JOINED
        );
        PageRequest pageable = PageRequest.of(0, 10);

        ArtistArtworkCountProjection count =
                mock(ArtistArtworkCountProjection.class);

        when(accountRepository.findById(ownerId))
                .thenReturn(Optional.of(owner));
        when(exhibitionArtistMapRepository.findArtistsForManagement(
                exhibition.getId(),
                ExhibitionArtistStatus.JOINED,
                null,
                pageable
        )).thenReturn(new PageImpl<>(
                List.of(joinedMap),
                pageable,
                1
        ));
        when(exhibitionArtistMapRepository.countArtworksByArtistIds(
                exhibition.getId(),
                List.of(joinedArtist.getId())
        )).thenReturn(List.of(count));
        when(count.getArtistId()).thenReturn(joinedArtist.getId());
        when(count.getArtworkCount()).thenReturn(2L);

        var response = service.getArtistsForManagement(
                ownerId,
                exhibition.getId(),
                ExhibitionArtistStatus.JOINED,
                null,
                0,
                10
        );

        assertEquals(1, response.artists().size());
        assertEquals(2, response.artists().get(0).artworkCount());
        verify(exhibitionArtistMapRepository).countArtworksByArtistIds(
                exhibition.getId(),
                List.of(joinedArtist.getId())
        );
    }

    @Test
    @DisplayName("JOINED 작가에게 출품 작품이 없으면 작품 수를 0으로 반환한다")
    void returnsZeroWhenJoinedArtistHasNoArtwork() {
        UUID ownerId = UUID.randomUUID();
        Account owner = account(ownerId, Role.EXHIBITION_ADMIN);
        Exhibition exhibition = exhibition(ownerId);
        Artist joinedArtist = artist("작품 없는 작가", "empty@test.com");
        ExhibitionArtistMap joinedMap = map(
                exhibition,
                joinedArtist,
                ExhibitionArtistStatus.JOINED
        );
        PageRequest pageable = PageRequest.of(0, 10);

        when(accountRepository.findById(ownerId))
                .thenReturn(Optional.of(owner));
        when(exhibitionArtistMapRepository.findArtistsForManagement(
                exhibition.getId(),
                ExhibitionArtistStatus.JOINED,
                null,
                pageable
        )).thenReturn(new PageImpl<>(
                List.of(joinedMap),
                pageable,
                1
        ));
        when(exhibitionArtistMapRepository.countArtworksByArtistIds(
                exhibition.getId(),
                List.of(joinedArtist.getId())
        )).thenReturn(List.of());

        var response = service.getArtistsForManagement(
                ownerId,
                exhibition.getId(),
                ExhibitionArtistStatus.JOINED,
                null,
                0,
                10
        );

        assertEquals(0, response.artists().get(0).artworkCount());
    }

    @Test
    @DisplayName("전시 관리자는 다른 관리자의 전시 작가 목록을 조회할 수 없다")
    void exhibitionAdminCannotGetArtistsFromAnotherExhibition() {
        UUID actorId = UUID.randomUUID();
        Account actor = account(actorId, Role.EXHIBITION_ADMIN);

        // actorId와 다른 ID를 소유자로 지정한다.
        Exhibition exhibition = exhibition(UUID.randomUUID());

        when(accountRepository.findById(actorId))
                .thenReturn(Optional.of(actor));

        assertThrows(
                AccessDeniedException.class,
                () -> service.getArtistsForManagement(
                        actorId,
                        exhibition.getId(),
                        ExhibitionArtistStatus.PENDING,
                        null,
                        0,
                        10
                )
        );

        verify(
                exhibitionArtistMapRepository,
                never()
        ).findArtistsForManagement(any(), any(), any(), any());
    }

    @Test
    @DisplayName("음수 페이지로 관리자용 작가 목록을 조회할 수 없다")
    void rejectsNegativePage() {
        ExhibitionException exception = assertThrows(
                ExhibitionException.class,
                () -> service.getArtistsForManagement(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        ExhibitionArtistStatus.PENDING,
                        null,
                        -1,
                        10
                )
        );

        assertEquals(
                ExhibitionErrorCode.EXHIBITION_ARTIST_QUERY_INVALID,
                exception.getErrorCode()
        );

        verifyNoInteractions(
                accountRepository,
                exhibitionRepository,
                exhibitionArtistMapRepository
        );
    }

    @Test
    @DisplayName("한 번에 100명을 초과하여 조회할 수 없다")
    void rejectsTooLargePageSize() {
        ExhibitionException exception = assertThrows(
                ExhibitionException.class,
                () -> service.getArtistsForManagement(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        ExhibitionArtistStatus.PENDING,
                        null,
                        0,
                        101
                )
        );

        assertEquals(
                ExhibitionErrorCode.EXHIBITION_ARTIST_QUERY_INVALID,
                exception.getErrorCode()
        );
    }

    @Test
    @DisplayName("관리자용 목록은 PENDING과 JOINED 상태만 조회할 수 있다")
    void rejectsUnsupportedManagementStatus() {
        ExhibitionException exception = assertThrows(
                ExhibitionException.class,
                () -> service.getArtistsForManagement(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        ExhibitionArtistStatus.DENIED,
                        null,
                        0,
                        10
                )
        );

        assertEquals(
                ExhibitionErrorCode.EXHIBITION_ARTIST_QUERY_INVALID,
                exception.getErrorCode()
        );

        verifyNoInteractions(
                accountRepository,
                exhibitionRepository,
                exhibitionArtistMapRepository
        );
    }

    private Exhibition buildExhibition(UUID ownerId) {
        Account owner = account(ownerId, Role.EXHIBITION_ADMIN);

        return Exhibition.builder()
                .id(UUID.randomUUID())
                .account(owner)
                .univName("두록대학교")
                .deptName("시각디자인학과")
                .slug("test-" + UUID.randomUUID())
                .build();
    }

    private Exhibition exhibition(UUID ownerId) {
        Exhibition exhibition = buildExhibition(ownerId);

        when(exhibitionRepository.findByIdAndDeletedAtIsNull(exhibition.getId()))
                .thenReturn(Optional.of(exhibition));

        return exhibition;
    }

    private Exhibition lockedExhibition(UUID ownerId) {
        Exhibition exhibition = buildExhibition(ownerId);

        when(exhibitionRepository.findByIdAndDeletedAtIsNull(exhibition.getId()))
                .thenReturn(Optional.of(exhibition));
        when(exhibitionRepository.findNotDeletedByIdForUpdate(exhibition.getId()))
                .thenReturn(Optional.of(exhibition));

        return exhibition;
    }

    private Exhibition joinableExhibition(
            String artistJoinCode,
            LocalDateTime artistJoinCodeExpiresAt
    ) {
        ExhibitionDetail detail = ExhibitionDetail.builder()
                .title("졸업전시")
                .build();

        return Exhibition.builder()
                .id(UUID.randomUUID())
                .artistJoinCode(artistJoinCode)
                .artistJoinCodeExpiresAt(artistJoinCodeExpiresAt)
                .univName("두록대학교")
                .deptName("시각디자인학과")
                .slug("join-" + UUID.randomUUID())
                .exhibitionDetail(detail)
                .build();
    }

    private Account account(UUID accountId, Role role) {
        return Account.builder()
                .id(accountId)
                .role(role)
                .accountStatus(AccountStatus.ACTIVE)
                .build();
    }

    private void mockAccount(UUID accountId, Role role) {
        when(accountRepository.findById(accountId))
                .thenReturn(Optional.of(account(accountId, role)));
    }

    private Artist artist(String name, String email) {
        Account account = Account.builder()
                .id(UUID.randomUUID())
                .email(email)
                .role(Role.ARTIST_ADMIN)
                .accountStatus(AccountStatus.ACTIVE)
                .build();

        Artist artist = Artist.builder()
                .id(UUID.randomUUID())
                .account(account)
                .nameKo(name)
                .build();
        artist.linkProfile(ArtistProfile.builder().id(UUID.randomUUID()).artist(artist).nameKo(name).build());
        return artist;
    }

    private ExhibitionArtistMap map(
            Exhibition exhibition,
            Artist artist,
            ExhibitionArtistStatus status
    ) {
        return ExhibitionArtistMap.builder()
                .id(UUID.randomUUID())
                .exhibition(exhibition)
                .artist(artist)
                .status(status)
                .build();
    }

    private Artwork artwork(Exhibition exhibition, Artist... artists) {
        Artwork artwork = Artwork.builder()
                .id(UUID.randomUUID())
                .exhibition(exhibition)
                .exhibitionZone(ExhibitionZone.builder()
                        .id(UUID.randomUUID())
                        .exhibition(exhibition)
                        .build())
                .build();

        for (Artist artist : artists) {
            artwork.getArtworkArtistMaps().add(
                    ArtworkArtistMap.builder()
                            .artwork(artwork)
                            .artist(artist)
                            .artistRole("공동 작가")
                            .build()
            );
        }

        return artwork;
    }
}
