package com.dolog.server.domain.artwork.service.artist;

import com.dolog.server.domain.account.entity.Account;
import com.dolog.server.domain.account.entity.enums.AccountStatus;
import com.dolog.server.domain.account.entity.enums.Role;
import com.dolog.server.domain.account.repository.AccountRepository;
import com.dolog.server.domain.artist.entity.Artist;
import com.dolog.server.domain.artist.repository.ArtistProfileRepository;
import com.dolog.server.domain.artist.repository.ArtistRepository;
import com.dolog.server.domain.artist.service.ArtistProfileProvisionService;
import com.dolog.server.domain.artwork.entity.Artwork;
import com.dolog.server.domain.artwork.entity.ArtworkArtistMap;
import com.dolog.server.domain.artwork.exception.ArtworkErrorCode;
import com.dolog.server.domain.artwork.exception.ArtworkException;
import com.dolog.server.domain.artwork.repository.ArtworkArtistMapRepository;
import com.dolog.server.domain.artwork.repository.ArtworkRepository;
import com.dolog.server.domain.artwork.support.ArtworkValidator;
import com.dolog.server.domain.artwork.web.dto.request.ArtworkAccountLinkRequest;
import com.dolog.server.domain.artwork.web.dto.request.ArtworkAccountLinkRequest.Item;
import com.dolog.server.domain.exhibition.entity.Exhibition;
import com.dolog.server.domain.exhibition.entity.enums.ExhibitionArtistStatus;
import com.dolog.server.domain.exhibition.repository.ExhibitionArtistMapRepository;
import com.dolog.server.domain.exhibition.repository.ExhibitionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=true"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ArtworkArtistServiceImpl.class, ArtworkValidator.class, ArtistProfileProvisionService.class})
@Testcontainers(disabledWithoutDocker = true)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ArtworkAccountLinkIntegrationTest {

    @Container
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4")
            .withDatabaseName("dolog_artwork_link_test");

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.datasource.driver-class-name", MYSQL::getDriverClassName);
    }

    @Autowired ArtworkArtistService artworkArtistService;
    @Autowired AccountRepository accountRepository;
    @Autowired ArtistRepository artistRepository;
    @Autowired ArtistProfileRepository artistProfileRepository;
    @Autowired ArtworkRepository artworkRepository;
    @Autowired ArtworkArtistMapRepository artworkArtistMapRepository;
    @Autowired ExhibitionRepository exhibitionRepository;
    @Autowired ExhibitionArtistMapRepository exhibitionArtistMapRepository;

    private final TransactionTemplate tx;

    @Autowired
    ArtworkAccountLinkIntegrationTest(PlatformTransactionManager transactionManager) {
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Test
    @DisplayName("선택한 작품의 v1 작가만 계정 작가로 바뀌고, 역할과 공동 작가는 그대로며, 작품 전시에 참여된다")
    void replacesOnlySelectedV1ArtistAndJoinsExhibition() {
        UUID accountId = account(Role.ARTIST_ADMIN);
        UUID target = artist(accountId);
        UUID v1 = artist(null);
        UUID coArtist = artist(null);
        UUID exhibitionId = exhibition();
        UUID artworkId = artwork(exhibitionId, v1, coArtist);

        artworkArtistService.linkArtworksToAccount(request(accountId, new Item(artworkId, v1)));

        tx.executeWithoutResult(status -> {
            ArtworkArtistMap moved = artworkArtistMapRepository.findByArtworkIdAndArtistId(artworkId, target).orElseThrow();
            assertEquals("역할" + v1, moved.getArtistRole());
            assertEquals(artistProfileRepository.findByArtistId(target).orElseThrow().getId(), moved.getArtistProfile().getId());
            assertTrue(artworkArtistMapRepository.findByArtworkIdAndArtistId(artworkId, v1).isEmpty());
            assertTrue(artworkArtistMapRepository.findByArtworkIdAndArtistId(artworkId, coArtist).isPresent());
            assertEquals(ExhibitionArtistStatus.JOINED,
                    exhibitionArtistMapRepository.findByExhibitionIdAndArtistId(exhibitionId, target).orElseThrow().getStatus());
        });
    }

    @Test
    @DisplayName("계정 있는 작가의 작품이 하나라도 섞이면 전부 취소된다")
    void rejectsAccountOwnedArtistAndRollsBackAll() {
        UUID accountId = account(Role.ARTIST_ADMIN);
        artist(accountId);
        UUID v1 = artist(null);
        UUID owned = artist(account(Role.ARTIST_ADMIN));
        UUID v1Artwork = artwork(null, v1);
        UUID ownedArtwork = artwork(null, owned);

        ArtworkException e = assertThrows(ArtworkException.class, () -> artworkArtistService.linkArtworksToAccount(
                request(accountId, new Item(v1Artwork, v1), new Item(ownedArtwork, owned))));

        assertEquals(ArtworkErrorCode.ARTIST_ALREADY_HAS_ACCOUNT, e.getErrorCode());
        tx.executeWithoutResult(status ->
                assertTrue(artworkArtistMapRepository.findByArtworkIdAndArtistId(v1Artwork, v1).isPresent()));
    }

    private ArtworkAccountLinkRequest request(UUID accountId, Item... items) {
        return new ArtworkAccountLinkRequest(accountId, List.of(items));
    }

    private UUID account(Role role) {
        return accountRepository.saveAndFlush(
                Account.builder().role(role).accountStatus(AccountStatus.ACTIVE).build()).getId();
    }

    private UUID artist(UUID accountId) {
        return tx.execute(status -> {
            Account account = accountId == null ? null : accountRepository.getReferenceById(accountId);
            return artistRepository.saveAndFlush(Artist.builder().account(account).nameKo("작가").build()).getId();
        });
    }

    private UUID exhibition() {
        return exhibitionRepository.saveAndFlush(Exhibition.builder()
                .account(accountRepository.getReferenceById(account(Role.EXHIBITION_ADMIN)))
                .univName("두록대학교")
                .deptName("시각디자인학과")
                .slug("link-" + UUID.randomUUID())
                .build()).getId();
    }

    private UUID artwork(UUID exhibitionId, UUID... artistIds) {
        return tx.execute(status -> {
            Artwork artwork = Artwork.builder().title("작품").category("회화").description("설명")
                    .exhibition(exhibitionId == null ? null : exhibitionRepository.getReferenceById(exhibitionId))
                    .build();
            for (UUID artistId : artistIds) {
                artwork.getArtworkArtistMaps().add(ArtworkArtistMap.builder()
                        .artwork(artwork)
                        .artist(artistRepository.getReferenceById(artistId))
                        .artistRole("역할" + artistId)
                        .build());
            }
            return artworkRepository.saveAndFlush(artwork).getId();
        });
    }
}
