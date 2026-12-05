package com.dolog.server.domain.artwork.support;

import com.dolog.server.domain.account.entity.Account;
import com.dolog.server.domain.artist.repository.ArtistRepository;
import com.dolog.server.domain.artwork.entity.Artwork;
import com.dolog.server.domain.artwork.exception.ArtworkErrorCode;
import com.dolog.server.domain.artwork.exception.ArtworkException;
import com.dolog.server.domain.artwork.repository.ArtworkRepository;
import com.dolog.server.domain.exhibition.entity.Exhibition;
import com.dolog.server.domain.exhibition.exception.ExhibitionErrorCode;
import com.dolog.server.domain.exhibition.exception.ExhibitionException;
import com.dolog.server.domain.exhibition.repository.ExhibitionRepository;
import com.dolog.server.domain.exhibition.repository.ExhibitionZoneRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ArtworkExhibitionMutationLockTest {

    @Mock private ArtistRepository artists;
    @Mock private ArtworkRepository artworks;
    @Mock private ExhibitionZoneRepository zones;
    @Mock private ExhibitionRepository exhibitions;
    @InjectMocks private ArtworkValidator validator;

    @Test
    @DisplayName("전시에 소속되지 않은 개인 작품 수정에는 전시 잠금이나 조회를 추가하지 않는다")
    void personalArtworkDoesNotRequireExhibition() {
        assertDoesNotThrow(() -> validator.lockSubmittedExhibitionForUpdate(Artwork.builder().build()));
        verifyNoInteractions(exhibitions);
    }

    @Test
    @DisplayName("출품된 작품을 변경할 때는 소속 전시를 삭제와 같은 잠금으로 확인한다")
    void submittedArtworkLocksParentExhibition() {
        Exhibition exhibition = Exhibition.builder().id(UUID.randomUUID()).build();
        when(exhibitions.findNotDeletedByIdForUpdate(exhibition.getId())).thenReturn(Optional.of(exhibition));

        validator.lockSubmittedExhibitionForUpdate(Artwork.builder().exhibition(exhibition).build());

        verify(exhibitions).findNotDeletedByIdForUpdate(exhibition.getId());
    }

    @Test
    @DisplayName("삭제가 먼저 끝났으면 과거 전시 연결을 가진 작품 수정은 진행하지 않는다")
    void deletedParentCannotBeReattachedByStaleArtwork() {
        Exhibition oldParent = Exhibition.builder().id(UUID.randomUUID()).build();

        ExhibitionException error = assertThrows(ExhibitionException.class,
                () -> validator.lockSubmittedExhibitionForUpdate(Artwork.builder().exhibition(oldParent).build()));

        assertEquals(ExhibitionErrorCode.EXHIBITION_NOT_FOUND, error.getErrorCode());
    }

    @Test
    @DisplayName("전시 소유자 검증을 통과하지 못한 요청은 기존 오류를 유지하고 잠금을 잡지 않는다")
    void ownershipCheckPrecedesWriteLock() {
        Exhibition exhibition = Exhibition.builder().id(UUID.randomUUID())
                .account(Account.builder().id(UUID.randomUUID()).build()).build();
        when(exhibitions.findByIdAndDeletedAtIsNull(exhibition.getId())).thenReturn(Optional.of(exhibition));

        ArtworkException error = assertThrows(ArtworkException.class,
                () -> validator.getOwnedExhibitionForUpdate(UUID.randomUUID(), exhibition.getId()));

        assertEquals(ArtworkErrorCode.NOT_EXHIBITION_OWNER, error.getErrorCode());
        verify(exhibitions, never()).findNotDeletedByIdForUpdate(any());
    }
}
