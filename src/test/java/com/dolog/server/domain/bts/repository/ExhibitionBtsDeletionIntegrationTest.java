package com.dolog.server.domain.bts.repository;

import com.dolog.server.domain.account.entity.Account;
import com.dolog.server.domain.account.entity.enums.AccountStatus;
import com.dolog.server.domain.account.entity.enums.Role;
import com.dolog.server.domain.artwork.entity.Artwork;
import com.dolog.server.domain.artwork.entity.enums.ArtworkStatus;
import com.dolog.server.domain.bts.entity.Bts;
import com.dolog.server.domain.bts.entity.BtsArtworkMap;
import com.dolog.server.domain.bts.service.ExhibitionBtsDeletionService;
import com.dolog.server.domain.exhibition.entity.Exhibition;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import java.nio.ByteBuffer;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=true",
        "spring.flyway.locations=classpath:db/migration"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(ExhibitionBtsDeletionService.class)
@Testcontainers(disabledWithoutDocker = true)
class ExhibitionBtsDeletionIntegrationTest {

    @Container
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4")
            .withDatabaseName("dolog_bts_deletion_test");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.datasource.driver-class-name", MYSQL::getDriverClassName);
    }

    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired ExhibitionBtsDeletionService service;
    @Autowired BtsRepository bts;
    @Autowired BtsArtworkMapRepository mappings;

    private final LocalDateTime deletedAt = LocalDateTime.of(2026, 12, 5, 15, 0);

    @Test
    @DisplayName("해당 전시의 BTS와 연결만 숨기고 다른 전시·작품·이미지 정보와 DB 행은 보존한다")
    void hidesOnlyTargetExhibitionContent() {
        Exhibition target = exhibition();
        Exhibition other = exhibition();
        Artwork targetArtwork = artwork(target);
        Artwork otherArtwork = artwork(other);
        Bts targetBts = bts(target);
        Bts unmappedBts = bts(target);
        Bts otherBts = bts(other);
        BtsArtworkMap targetMap = mapping(targetBts, targetArtwork);
        BtsArtworkMap otherMap = mapping(otherBts, otherArtwork);
        em.flush();

        service.softDeleteByExhibitionId(target.getId(), deletedAt);
        em.clear();

        assertEquals(deletedAt, timestamp("bts", "deleted_at", bytes(targetBts.getId())));
        assertEquals(deletedAt, timestamp("bts", "updated_at", bytes(targetBts.getId())));
        assertEquals(deletedAt, timestamp("bts", "deleted_at", bytes(unmappedBts.getId())));
        assertEquals(deletedAt, timestamp("bts_artwork_map", "deleted_at", targetMap.getId()));
        assertNull(timestamp("bts", "deleted_at", bytes(otherBts.getId())));
        assertNull(timestamp("bts_artwork_map", "deleted_at", otherMap.getId()));
        assertFalse(bts.existsById(targetBts.getId()));
        assertFalse(mappings.existsById(targetMap.getId()));
        assertTrue(bts.existsById(otherBts.getId()));
        assertTrue(mappings.existsById(otherMap.getId()));
        assertEquals(targetBts.getMainImg(), jdbc.queryForObject(
                "SELECT main_img FROM bts WHERE id = ?", String.class, bytes(targetBts.getId())));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM bts_artwork_map WHERE id = ?",
                Integer.class, targetMap.getId()));
        Artwork remainingArtwork = em.find(Artwork.class, targetArtwork.getId());
        assertEquals(ArtworkStatus.PUBLISHED, remainingArtwork.getStatus());
        assertEquals(targetArtwork.getMainImg(), remainingArtwork.getMainImg());
        assertEquals(target.getId(), remainingArtwork.getExhibition().getId());
    }

    @Test
    @DisplayName("기존 삭제 시각은 보존하고 이미 숨겨진 BTS의 남은 연결도 정리한다")
    void retainsOldDeletionDatesAndHidesRemainingMappings() {
        Exhibition exhibition = exhibition();
        Artwork artwork = artwork(exhibition);
        LocalDateTime originalBtsDeletion = deletedAt.minusMonths(1);
        LocalDateTime originalMapDeletion = deletedAt.minusDays(10);
        Bts oldBts = bts(exhibition);
        oldBts.markDeleted(originalBtsDeletion);
        BtsArtworkMap oldMap = mapping(oldBts, artwork);
        ReflectionTestUtils.setField(oldMap, "deletedAt", originalMapDeletion);
        BtsArtworkMap remainingMap = mapping(oldBts, artwork);
        em.flush();

        service.softDeleteByExhibitionId(exhibition.getId(), deletedAt);
        em.clear();

        assertEquals(originalBtsDeletion, timestamp("bts", "deleted_at", bytes(oldBts.getId())));
        assertEquals(originalMapDeletion, timestamp("bts_artwork_map", "deleted_at", oldMap.getId()));
        assertEquals(deletedAt, timestamp("bts_artwork_map", "deleted_at", remainingMap.getId()));
    }

    @Test
    @DisplayName("반복 실행은 최초 삭제 시각을 유지하고 다른 대상이 없으면 갱신 행 수가 0이다")
    void retryDoesNotRestartRetentionPeriod() {
        Exhibition exhibition = exhibition();
        Bts content = bts(exhibition);
        BtsArtworkMap map = mapping(content, artwork(exhibition));
        em.flush();
        service.softDeleteByExhibitionId(exhibition.getId(), deletedAt);

        service.softDeleteByExhibitionId(exhibition.getId(), deletedAt.plusDays(1));

        assertEquals(0, mappings.hideByExhibitionId(exhibition.getId(), deletedAt.plusDays(2)));
        assertEquals(0, bts.hideByExhibitionId(exhibition.getId(), deletedAt.plusDays(2)));
        assertEquals(deletedAt, timestamp("bts", "deleted_at", bytes(content.getId())));
        assertEquals(deletedAt, timestamp("bts_artwork_map", "deleted_at", map.getId()));
    }

    @Test
    @DisplayName("벌크 갱신 전 변경을 반영하고 전시를 분리하지 않아 후속 삭제 표시도 저장된다")
    void bulkUpdateFlushesWithoutDetachingExhibition() {
        Exhibition exhibition = exhibition();
        bts(exhibition);
        em.flush();
        String newSlug = "changed-" + UUID.randomUUID();
        exhibition.updateBasicInfo(null, null, null, null, newSlug, null);

        service.softDeleteByExhibitionId(exhibition.getId(), deletedAt);

        assertTrue(em.contains(exhibition));
        exhibition.softDelete(deletedAt);
        em.flush();
        em.clear();
        Exhibition remaining = em.find(Exhibition.class, exhibition.getId());
        assertEquals(newSlug, remaining.getSlug());
        assertEquals(deletedAt, remaining.getDeletedAt());
    }

    private Exhibition exhibition() {
        Account account = Account.builder().role(Role.EXHIBITION_ADMIN).accountStatus(AccountStatus.ACTIVE).build();
        em.persist(account);
        Exhibition exhibition = Exhibition.builder().account(account).univName("테스트대").deptName("학과")
                .slug("bts-delete-" + UUID.randomUUID()).isPublic(true).build();
        em.persist(exhibition);
        return exhibition;
    }

    private Artwork artwork(Exhibition exhibition) {
        Artwork artwork = Artwork.builder().exhibition(exhibition).title("보존할 작품")
                .mainImg("https://example.com/artwork.webp").status(ArtworkStatus.PUBLISHED).build();
        em.persist(artwork);
        return artwork;
    }

    private Bts bts(Exhibition exhibition) {
        Bts content = Bts.builder().exhibition(exhibition).title("보관할 BTS")
                .mainImg("https://example.com/bts.webp").build();
        em.persist(content);
        return content;
    }

    private BtsArtworkMap mapping(Bts content, Artwork artwork) {
        BtsArtworkMap mapping = BtsArtworkMap.builder().bts(content).artwork(artwork).build();
        em.persist(mapping);
        return mapping;
    }

    private LocalDateTime timestamp(String table, String column, Object id) {
        return jdbc.queryForObject("SELECT " + column + " FROM " + table + " WHERE id = ?", LocalDateTime.class, id);
    }

    private byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }
}
