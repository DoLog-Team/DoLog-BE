package com.dolog.server.domain.exhibition.entity;

import com.dolog.server.domain.exhibition.exception.ExhibitionErrorCode;
import com.dolog.server.domain.exhibition.exception.ExhibitionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

class ExhibitionTest {

    @Test
    @DisplayName("새 전시는 삭제되지 않은 상태다")
    void newExhibitionIsNotDeleted() {
        Exhibition exhibition = Exhibition.builder().build();

        assertNull(exhibition.getDeletedAt());
        assertFalse(exhibition.isDeleted());
        assertDoesNotThrow(exhibition::requireNotDeleted);
    }

    @Test
    @DisplayName("소프트 삭제하면 비공개가 되고 삭제된 전시로 검증되며 기존 만료일은 유지된다")
    void softDeleteMarksExhibitionDeletedWithoutChangingExpiration() {
        LocalDateTime deletedAt = LocalDateTime.of(2026, 12, 5, 12, 0);
        LocalDateTime expiresAt = deletedAt.plusMonths(1);
        Exhibition exhibition = Exhibition.builder()
                .isPublic(true)
                .expiresAt(expiresAt)
                .build();

        exhibition.softDelete(deletedAt);

        assertTrue(exhibition.isDeleted());
        assertEquals(deletedAt, exhibition.getDeletedAt());
        assertFalse(exhibition.isPublic());
        assertEquals(expiresAt, exhibition.getExpiresAt());

        ExhibitionException exception = assertThrows(
                ExhibitionException.class,
                exhibition::requireNotDeleted
        );
        assertEquals(ExhibitionErrorCode.EXHIBITION_NOT_FOUND, exception.getErrorCode());
    }

    @Test
    @DisplayName("중복 삭제 시 최초 삭제 시각을 유지한다")
    void repeatedDeletionKeepsOriginalTimestamp() {
        LocalDateTime firstDeletedAt = LocalDateTime.of(2026, 12, 5, 12, 0);
        Exhibition exhibition = Exhibition.builder()
                .isPublic(true)
                .build();

        exhibition.softDelete(firstDeletedAt);
        exhibition.softDelete(firstDeletedAt.plusHours(1));

        assertEquals(firstDeletedAt, exhibition.getDeletedAt());
        assertFalse(exhibition.isPublic());
    }

    @Test
    @DisplayName("삭제 시각이 없으면 예외가 발생하고 전시 상태는 유지된다")
    void nullDeletionTimestampDoesNotChangeState() {
        Exhibition exhibition = Exhibition.builder()
                .isPublic(true)
                .build();

        assertThrows(NullPointerException.class, () -> exhibition.softDelete(null));

        assertNull(exhibition.getDeletedAt());
        assertFalse(exhibition.isDeleted());
        assertTrue(exhibition.isPublic());
        assertDoesNotThrow(exhibition::requireNotDeleted);
    }
}
