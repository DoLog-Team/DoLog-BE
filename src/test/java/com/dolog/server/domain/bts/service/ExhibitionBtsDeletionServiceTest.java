package com.dolog.server.domain.bts.service;

import com.dolog.server.domain.bts.repository.BtsArtworkMapRepository;
import com.dolog.server.domain.bts.repository.BtsRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ExhibitionBtsDeletionServiceTest {

    @Mock private BtsArtworkMapRepository mappings;
    @Mock private BtsRepository bts;
    @InjectMocks private ExhibitionBtsDeletionService service;

    private final UUID exhibitionId = UUID.randomUUID();
    private final LocalDateTime deletedAt = LocalDateTime.of(2026, 12, 5, 15, 0);

    @Test
    @DisplayName("작품 연결을 먼저 숨긴 뒤 같은 전시와 시각으로 BTS를 숨긴다")
    void hidesMappingsBeforeBts() {
        service.softDeleteByExhibitionId(exhibitionId, deletedAt);

        var order = inOrder(mappings, bts);
        order.verify(mappings).hideByExhibitionId(exhibitionId, deletedAt);
        order.verify(bts).hideByExhibitionId(exhibitionId, deletedAt);
        order.verifyNoMoreInteractions();
    }

    @Test
    @DisplayName("작품 연결이 없어도 BTS 자체의 삭제 처리는 진행한다")
    void btsWithoutArtworkMappingsIsStillHidden() {
        when(mappings.hideByExhibitionId(exhibitionId, deletedAt)).thenReturn(0);

        assertDoesNotThrow(() -> service.softDeleteByExhibitionId(exhibitionId, deletedAt));

        verify(bts).hideByExhibitionId(exhibitionId, deletedAt);
    }

    @Test
    @DisplayName("연결 갱신이 실패하면 예외를 전달하고 BTS 갱신은 실행하지 않는다")
    void mappingFailureStopsBtsUpdate() {
        IllegalStateException failure = new IllegalStateException("연결 갱신 실패");
        when(mappings.hideByExhibitionId(exhibitionId, deletedAt)).thenThrow(failure);

        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> service.softDeleteByExhibitionId(exhibitionId, deletedAt)));

        verifyNoInteractions(bts);
    }

    @Test
    @DisplayName("전시 ID 또는 삭제 시각이 없으면 DB 변경을 실행하지 않는다")
    void missingArgumentsDoNotUpdateAnything() {
        assertThrows(NullPointerException.class,
                () -> service.softDeleteByExhibitionId(null, deletedAt));
        assertThrows(NullPointerException.class,
                () -> service.softDeleteByExhibitionId(exhibitionId, null));

        verifyNoInteractions(mappings, bts);
    }
}
