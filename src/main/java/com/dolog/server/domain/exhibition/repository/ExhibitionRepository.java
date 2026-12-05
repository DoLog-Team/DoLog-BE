package com.dolog.server.domain.exhibition.repository;

import com.dolog.server.domain.exhibition.entity.Exhibition;
import com.dolog.server.domain.exhibition.entity.ExhibitionZone;
import com.dolog.server.domain.exhibition.entity.enums.ExhibitionType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ExhibitionRepository extends JpaRepository<Exhibition, UUID> {

    Optional<Exhibition> findByEntryCode(String entryCode);
    Optional<Exhibition> findByAccountId(UUID accountId);
    boolean existsByEntryCodeOrArtistJoinCode(String entryCode, String artistJoinCode);
    Optional<Exhibition> findByArtistJoinCode(String artistJoinCode);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Exhibition e where e.id = :id")
    Optional<Exhibition> findByIdForUpdate(@Param("id") UUID id);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Exhibition e where e.id = :id and e.deletedAt is null")
    Optional<Exhibition> findNotDeletedByIdForUpdate(@Param("id") UUID id);

    @Query("SELECT e FROM Exhibition e LEFT JOIN FETCH e.exhibitionDetail d " +
            "WHERE e.deletedAt IS NULL " +
            "AND (:isPublic IS NULL OR e.isPublic = :isPublic) " +
            "AND (:univName IS NULL OR e.univName = :univName) " +
            "AND (:exhibitionType IS NULL OR e.exhibitionType = :exhibitionType) " +
            "AND (:search IS NULL OR d.title LIKE CONCAT('%', :search, '%')) " +
            "ORDER BY e.createdAt DESC")
    List<Exhibition> findExhibitions(
            @Param("isPublic") Boolean isPublic,
            @Param("univName") String univName,
            @Param("exhibitionType") ExhibitionType exhibitionType,
            @Param("search") String search);

    // 진행 + 진행 예정
    @Query("""
            SELECT e FROM Exhibition e
            JOIN FETCH e.exhibitionDetail d
            WHERE e.deletedAt IS NULL
              AND e.isPublic = true
              AND d.endDate >= :today
        """)
    List<Exhibition> findDefaultExhibitions(
            @Param("today") LocalDate today
    );

    // 진행중·예정이 부족할 때 메인 노출을 채우기 위한 종료된 전시 (최근에 끝난 순)
    @Query("""
            SELECT e FROM Exhibition e
            JOIN FETCH e.exhibitionDetail d
            WHERE e.deletedAt IS NULL
              AND e.isPublic = true
              AND d.endDate < :today
            ORDER BY d.endDate DESC
        """)
    List<Exhibition> findEndedExhibitions(
            @Param("today") LocalDate today,
            Pageable pageable
    );

    Optional<Exhibition> findBySlug(String slug);
    boolean existsBySlug(String slug);

    // 진행 중 전시 (최신순)
    @Query("""
            SELECT e FROM Exhibition e
            JOIN FETCH e.exhibitionDetail d
            WHERE e.deletedAt IS NULL
              AND e.isPublic = true
              AND d.startDate <= :today
              AND d.endDate >= :today
            ORDER BY d.startDate DESC
        """)
    List<Exhibition> findLatestExhibitions(@Param("today") LocalDate today);

    Optional<Exhibition> findByIdAndDeletedAtIsNull(UUID id);

    boolean existsByIdAndDeletedAtIsNull(UUID id);

    Optional<Exhibition> findBySlugAndDeletedAtIsNull(String slug);

    Optional<Exhibition> findByEntryCodeAndDeletedAtIsNull(String entryCode);

    Optional<Exhibition> findByArtistJoinCodeAndDeletedAtIsNull(
            String artistJoinCode
    );

    Optional<Exhibition> findByAccountIdAndDeletedAtIsNull(UUID accountId);
}
