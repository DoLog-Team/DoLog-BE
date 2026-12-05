package com.dolog.server.domain.exhibition.repository;

import com.dolog.server.domain.account.entity.Account;
import com.dolog.server.domain.account.entity.enums.AccountStatus;
import com.dolog.server.domain.account.entity.enums.Role;
import com.dolog.server.domain.artist.entity.Artist;
import com.dolog.server.domain.artist.entity.ArtistProfile;
import com.dolog.server.domain.exhibition.entity.Exhibition;
import com.dolog.server.domain.exhibition.entity.ExhibitionArtistMap;
import com.dolog.server.domain.exhibition.entity.ExhibitionDetail;
import com.dolog.server.domain.exhibition.entity.enums.ExhibitionArtistStatus;
import com.dolog.server.domain.exhibition.entity.enums.ExhibitionType;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=true",
        "spring.flyway.locations=classpath:db/migration"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
class ExhibitionSoftDeleteRepositoryIntegrationTest {

    @Container
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4")
            .withDatabaseName("dolog_exhibition_soft_delete_test");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.datasource.driver-class-name", MYSQL::getDriverClassName);
    }

    @Autowired EntityManager em;
    @Autowired ExhibitionRepository exhibitions;
    @Autowired ExhibitionArtistMapRepository participants;

    private final LocalDate today = LocalDate.of(2026, 12, 5);
    private int sequence;

    @Test
    @DisplayName("목록은 삭제 전시만 제외하고 기존 공개 여부·대학·유형·검색·최신순 조건을 유지한다")
    void listKeepsExistingFiltersAndOrder() {
        Exhibition older = exhibition(true, "A대", ExhibitionType.GRADUATION, "도시 전시", -2, 2);
        Exhibition newer = exhibition(false, "A대", ExhibitionType.GRADUATION, "도시 전시", -2, 2);
        Exhibition otherUniversity = exhibition(true, "B대", ExhibitionType.GRADUATION, "도시 전시", -2, 2);
        Exhibition otherType = exhibition(true, "A대", ExhibitionType.ASSIGNMENT, "도시 전시", -2, 2);
        Exhibition otherTitle = exhibition(true, "A대", ExhibitionType.GRADUATION, "숲 전시", -2, 2);
        Exhibition deleted = exhibition(true, "A대", ExhibitionType.GRADUATION, "도시 전시", -2, 2);
        deleted.softDelete(today.atStartOfDay());
        ReflectionTestUtils.setField(older, "createdAt", today.minusDays(2).atStartOfDay());
        ReflectionTestUtils.setField(newer, "createdAt", today.minusDays(1).atStartOfDay());
        em.flush();
        em.clear();

        assertEquals(java.util.List.of(older.getId()), exhibitions.findExhibitions(true, "A대", ExhibitionType.GRADUATION, "도시")
                .stream().map(Exhibition::getId).toList());
        assertEquals(java.util.List.of(newer.getId()), exhibitions.findExhibitions(false, "A대", ExhibitionType.GRADUATION, "도시")
                .stream().map(Exhibition::getId).toList());
        assertEquals(java.util.List.of(newer.getId(), older.getId()), exhibitions.findExhibitions(null, "A대", ExhibitionType.GRADUATION, "도시")
                .stream().map(Exhibition::getId).toList());
        assertEquals(2, exhibitions.findExhibitions(true, null, ExhibitionType.GRADUATION, "도시").size());
        assertEquals(2, exhibitions.findExhibitions(true, "A대", null, "도시").size());
        assertEquals(2, exhibitions.findExhibitions(true, "A대", ExhibitionType.GRADUATION, null).size());
    }

    @Test
    @DisplayName("메인 전시는 기존 날짜 경계·공개 조건·종료일 정렬·페이지 제한을 유지한다")
    void mainQueriesKeepDateBoundariesAndPagination() {
        Exhibition ongoing = exhibition(true, "A대", ExhibitionType.GRADUATION, "진행", 0, 0);
        Exhibition upcoming = exhibition(true, "A대", ExhibitionType.GRADUATION, "예정", 1, 3);
        Exhibition recentEnd = exhibition(true, "A대", ExhibitionType.GRADUATION, "최근 종료", -3, -1);
        exhibition(true, "A대", ExhibitionType.GRADUATION, "이전 종료", -5, -2);
        exhibition(false, "A대", ExhibitionType.GRADUATION, "비공개", 0, 1);
        Exhibition deleted = exhibition(true, "A대", ExhibitionType.GRADUATION, "삭제", 0, 1);
        deleted.softDelete(today.atStartOfDay());
        em.flush();
        em.clear();

        assertEquals(java.util.Set.of(ongoing.getId(), upcoming.getId()), exhibitions.findDefaultExhibitions(today)
                .stream().map(Exhibition::getId).collect(java.util.stream.Collectors.toSet()));
        assertEquals(java.util.List.of(ongoing.getId()), exhibitions.findLatestExhibitions(today)
                .stream().map(Exhibition::getId).toList());
        assertEquals(java.util.List.of(recentEnd.getId()), exhibitions.findEndedExhibitions(today, PageRequest.of(0, 1))
                .stream().map(Exhibition::getId).toList());
    }

    @Test
    @DisplayName("일반 ID·코드 조회와 잠금은 삭제 전시를 제외하지만 원본 조회는 보존한다")
    void filteredLookupsKeepRawHistoricalAccess() {
        Exhibition deleted = exhibition(true, "A대", ExhibitionType.GRADUATION, "삭제", -1, 1);
        UUID id = deleted.getId();
        UUID accountId = deleted.getAccount().getId();
        deleted.softDelete(today.atStartOfDay());
        em.flush();
        em.clear();

        assertTrue(exhibitions.findByIdAndDeletedAtIsNull(id).isEmpty());
        assertFalse(exhibitions.existsByIdAndDeletedAtIsNull(id));
        assertTrue(exhibitions.findBySlugAndDeletedAtIsNull(deleted.getSlug()).isEmpty());
        assertTrue(exhibitions.findByEntryCodeAndDeletedAtIsNull(deleted.getEntryCode()).isEmpty());
        assertTrue(exhibitions.findByArtistJoinCodeAndDeletedAtIsNull(deleted.getArtistJoinCode()).isEmpty());
        assertTrue(exhibitions.findByAccountIdAndDeletedAtIsNull(accountId).isEmpty());
        assertTrue(exhibitions.findNotDeletedByIdForUpdate(id).isEmpty());
        assertTrue(exhibitions.findById(id).orElseThrow().isDeleted());
        assertTrue(exhibitions.findByIdForUpdate(id).isPresent());
        assertTrue(exhibitions.existsBySlug(deleted.getSlug()));
    }

    @Test
    @DisplayName("참여 전시·관리 목록은 상태·검색 이스케이프·페이지 총계를 유지하며 삭제 전시만 제외한다")
    void participationQueriesKeepStatusSearchAndPageCounts() {
        Exhibition first = exhibition(true, "A대", ExhibitionType.GRADUATION, "첫 전시", -1, 1);
        Exhibition second = exhibition(true, "B대", ExhibitionType.GRADUATION, "다른 전시", -1, 1);
        Exhibition deleted = exhibition(true, "A대", ExhibitionType.GRADUATION, "삭제", -1, 1);
        deleted.softDelete(today.atStartOfDay());
        Artist percentName = artist("이름%작가");
        Artist plainName = artist("이름X작가");
        participation(first, percentName, ExhibitionArtistStatus.JOINED);
        participation(second, plainName, ExhibitionArtistStatus.JOINED);
        participation(deleted, percentName, ExhibitionArtistStatus.JOINED);
        participation(second, percentName, ExhibitionArtistStatus.PENDING);
        em.flush();
        em.clear();

        var page = participants.findAllForManagement(null, ExhibitionArtistStatus.JOINED, null, PageRequest.of(0, 1));
        assertEquals(2, page.getTotalElements());
        assertEquals(2, page.getTotalPages());
        assertEquals(1, participants.findAllForManagement(null, ExhibitionArtistStatus.JOINED, "이름\\%", PageRequest.of(0, 10)).getTotalElements());
        assertEquals(1, participants.findAllForManagement(first.getId(), ExhibitionArtistStatus.JOINED, null, PageRequest.of(0, 10)).getTotalElements());
        assertEquals(1, participants.findAllForManagement(null, ExhibitionArtistStatus.PENDING, null, PageRequest.of(0, 10)).getTotalElements());
        assertEquals(java.util.List.of(first.getId()), participants.findPublicJoinedExhibitionsByArtistId(percentName.getId())
                .stream().map(map -> map.getExhibition().getId()).toList());
    }

    private Exhibition exhibition(boolean isPublic, String university, ExhibitionType type, String title, int start, int end) {
        Account account = Account.builder().role(Role.EXHIBITION_ADMIN).accountStatus(AccountStatus.ACTIVE).build();
        em.persist(account);
        int index = ++sequence;
        Exhibition exhibition = Exhibition.builder().account(account).univName(university).deptName("학과")
                .exhibitionType(type).slug("soft-delete-" + index).isPublic(isPublic)
                .entryCode(String.format("E%07d", index)).artistJoinCode(String.format("J%07d", index)).build();
        em.persist(exhibition);
        ExhibitionDetail detail = ExhibitionDetail.builder().exhibition(exhibition).title(title)
                .startDate(today.plusDays(start)).endDate(today.plusDays(end)).build();
        em.persist(detail);
        ReflectionTestUtils.setField(exhibition, "exhibitionDetail", detail);
        return exhibition;
    }

    private Artist artist(String name) {
        Account account = Account.builder().role(Role.ARTIST_ADMIN).accountStatus(AccountStatus.ACTIVE).build();
        em.persist(account);
        Artist artist = Artist.builder().account(account).build();
        em.persist(artist);
        ArtistProfile profile = ArtistProfile.builder().artist(artist).nameKo(name).build();
        em.persist(profile);
        artist.linkProfile(profile);
        return artist;
    }

    private void participation(Exhibition exhibition, Artist artist, ExhibitionArtistStatus status) {
        em.persist(ExhibitionArtistMap.builder().exhibition(exhibition).artist(artist).status(status).build());
    }
}
