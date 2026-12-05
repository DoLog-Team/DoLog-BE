package com.dolog.server.domain.exhibition.service;

import com.dolog.server.domain.account.entity.Account;
import com.dolog.server.domain.account.entity.enums.AccountStatus;
import com.dolog.server.domain.account.entity.enums.Role;
import com.dolog.server.domain.artist.entity.Artist;
import com.dolog.server.domain.artwork.entity.Artwork;
import com.dolog.server.domain.artwork.entity.ArtworkArtistMap;
import com.dolog.server.domain.artwork.entity.enums.ArtworkStatus;
import com.dolog.server.domain.artwork.service.artwork.command.ArtworkPlanLimitService;
import com.dolog.server.domain.bts.entity.Bts;
import com.dolog.server.domain.bts.entity.BtsArtworkMap;
import com.dolog.server.domain.bts.repository.BtsRepository;
import com.dolog.server.domain.bts.service.ExhibitionBtsDeletionService;
import com.dolog.server.domain.exhibition.entity.Exhibition;
import com.dolog.server.domain.exhibition.entity.ExhibitionDetail;
import com.dolog.server.domain.exhibition.entity.ExhibitionZone;
import com.dolog.server.domain.exhibition.exception.ExhibitionErrorCode;
import com.dolog.server.domain.exhibition.exception.ExhibitionException;
import com.dolog.server.domain.exhibition.repository.ExhibitionRepository;
import com.dolog.server.domain.exhibition.support.ExhibitionPublicityNotifier;
import com.dolog.server.domain.exhibition.support.ExhibitionPublishRequirement;
import com.dolog.server.domain.notification.service.NotificationService;
import com.dolog.server.domain.plan.entity.Plan;
import com.dolog.server.domain.plan.entity.Subscription;
import com.dolog.server.domain.plan.entity.enums.BillingCycle;
import com.dolog.server.domain.plan.entity.enums.RefundStatus;
import com.dolog.server.domain.plan.entity.enums.SubscriptionStatus;
import com.dolog.server.domain.plan.repository.SubscriptionRefundRepository;
import com.dolog.server.domain.plan.repository.SubscriptionRepository;
import com.dolog.server.domain.plan.service.ExhibitionSubscriptionTerminationService;
import com.dolog.server.domain.plan.service.SubscriptionService;
import com.dolog.server.domain.plan.service.SubscriptionServiceImpl;
import com.dolog.server.domain.plan.web.dto.request.SubscriptionStatusUpdateRequest;
import com.dolog.server.global.util.FileService;
import com.dolog.server.global.util.SiteUrlProvider;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;

@DataJpaTest(showSql = false, properties = {
        "spring.jpa.hibernate.ddl-auto=validate", "spring.flyway.enabled=true",
        "spring.flyway.locations=classpath:db/migration"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ExhibitionServiceImpl.class, ExhibitionSubscriptionTerminationService.class,
        ExhibitionBtsDeletionService.class, SubscriptionServiceImpl.class})
@Testcontainers(disabledWithoutDocker = true)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ExhibitionDeletionIntegrationTest {

    @Container
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4").withDatabaseName("dolog_deletion_test");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.datasource.driver-class-name", MYSQL::getDriverClassName);
    }

    @Autowired ExhibitionService exhibitionService;
    @Autowired SubscriptionService subscriptionService;
    @Autowired ExhibitionRepository exhibitions;
    @Autowired SubscriptionRepository subscriptions;
    @Autowired SubscriptionRefundRepository refunds;
    @Autowired BtsRepository btsRepository;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean ExhibitionBtsDeletionService btsDeletion;
    @MockitoBean FileService files;
    @MockitoBean NotificationService notifications;
    @MockitoBean ExhibitionPublicityNotifier publicity;
    @MockitoBean ExhibitionPublishRequirement publishRequirement;
    @MockitoBean SiteUrlProvider urls;
    @MockitoBean ArtworkPlanLimitService limits;

    private final TransactionTemplate transaction;

    @Autowired
    ExhibitionDeletionIntegrationTest(PlatformTransactionManager manager) {
        transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Test
    @DisplayName("삭제는 구독 즉시 종료·환불 기록·작품 연결 해제·BTS 숨김을 함께 저장하고 내역을 보존한다")
    void deletionPreservesHistoryAndRelatedRows() {
        Fixture f = fixture(SubscriptionStatus.ACTIVE);

        exhibitionService.deleteExhibition(f.exhibitionId());

        inTransaction(() -> {
            Exhibition deleted = exhibitions.findById(f.exhibitionId()).orElseThrow();
            assertTrue(deleted.isDeleted());
            assertFalse(deleted.isPublic());
            assertEquals(deleted.getDeletedAt(), deleted.getExpiresAt());
            assertTrue(exhibitions.findByIdAndDeletedAtIsNull(f.exhibitionId()).isEmpty());
            Artwork artwork = em.find(Artwork.class, f.artworkId());
            assertNull(artwork.getExhibition());
            assertNull(artwork.getExhibitionZone());
            assertFalse(artwork.isExhibitionOnly());
            assertEquals(ArtworkStatus.DRAFT, artwork.getStatus());
            assertEquals("https://example.com/artwork.webp", artwork.getMainImg());
            assertNotNull(em.find(ExhibitionZone.class, f.zoneId()));
            assertFalse(btsRepository.existsById(f.btsId()));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM bts WHERE id = ? AND deleted_at IS NOT NULL",
                    Integer.class, bytes(f.btsId())));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM bts_artwork_map WHERE bts_id = ? AND deleted_at IS NOT NULL",
                    Integer.class, bytes(f.btsId())));
            Subscription subscription = subscriptions.findById(f.subscriptionId()).orElseThrow();
            assertEquals(SubscriptionStatus.CANCELED, subscription.getStatus());
            assertEquals(deleted.getDeletedAt(), subscription.getEndedAt());
            var history = refunds.findAllByOrderByRequestedAtDesc().stream()
                    .filter(refund -> refund.getExhibition().getId().equals(f.exhibitionId())).toList();
            assertEquals(1, history.size());
            assertEquals(RefundStatus.PENDING, history.get(0).getStatus());
            assertEquals(0, new BigDecimal("24000").compareTo(history.get(0).getRefundAmount()));
            assertTrue(subscriptionService.getSubscriptions(null).stream()
                    .anyMatch(item -> item.getSubscriptionId().equals(f.subscriptionId())));
            assertEquals(RefundStatus.COMPLETED, subscriptionService.completeRefund(history.get(0).getId()).getStatus());
            assertTrue(subscriptionService.getMySubscriptions(f.ownerId()).isEmpty());
            return null;
        });
    }

    @Test
    @DisplayName("BTS 처리 실패 시 전시·구독·환불·작품 변경이 모두 롤백된다")
    void failureRollsBackWholeDeletion() {
        Fixture f = fixture(SubscriptionStatus.ACTIVE);
        // 트랜잭션 프록시를 거치지 않고 실제 spy에 실패를 주입한다.
        ExhibitionBtsDeletionService target = AopTestUtils.getUltimateTargetObject(btsDeletion);
        doThrow(new IllegalStateException("BTS 처리 실패"))
                .when(target).softDeleteByExhibitionId(eq(f.exhibitionId()), any());

        assertThrows(IllegalStateException.class, () -> exhibitionService.deleteExhibition(f.exhibitionId()));

        inTransaction(() -> {
            assertFalse(exhibitions.findById(f.exhibitionId()).orElseThrow().isDeleted());
            assertEquals(SubscriptionStatus.ACTIVE, subscriptions.findById(f.subscriptionId()).orElseThrow().getStatus());
            assertEquals(f.exhibitionId(), em.find(Artwork.class, f.artworkId()).getExhibition().getId());
            assertTrue(btsRepository.existsById(f.btsId()));
            assertEquals(0, refundCount(f));
            return null;
        });
    }

    @Test
    @DisplayName("동시 삭제는 한 요청만 성공하고 환불 기록은 한 번만 생성된다")
    void simultaneousDeletionCreatesOneRefund() throws Exception {
        Fixture f = fixture(SubscriptionStatus.ACTIVE);
        int successes = runTogether(() -> deleteOrNotFound(f), () -> deleteOrNotFound(f));

        assertEquals(1, successes);
        assertEquals(1, refundCount(f));
    }

    @Test
    @DisplayName("구독 활성화와 삭제가 겹쳐도 삭제된 전시에 활성 구독이 남지 않는다")
    void activationCannotReviveDeletedExhibition() throws Exception {
        Fixture f = fixture(SubscriptionStatus.PENDING_PAYMENT);
        SubscriptionStatusUpdateRequest request = new SubscriptionStatusUpdateRequest();
        ReflectionTestUtils.setField(request, "status", SubscriptionStatus.ACTIVE);

        runTogether(() -> deleteOrNotFound(f), () -> {
            try {
                subscriptionService.updateStatus(f.subscriptionId(), request);
            } catch (ExhibitionException exception) {
                assertEquals(ExhibitionErrorCode.EXHIBITION_NOT_FOUND, exception.getErrorCode());
            }
            return true;
        });

        inTransaction(() -> {
            assertTrue(exhibitions.findById(f.exhibitionId()).orElseThrow().isDeleted());
            assertEquals(SubscriptionStatus.CANCELED, subscriptions.findById(f.subscriptionId()).orElseThrow().getStatus());
            assertTrue(refundCount(f) <= 1);
            return null;
        });
    }

    @Test
    @DisplayName("일반 해지와 전시 삭제가 겹쳐도 환불을 중복 생성하지 않는다")
    void cancellationAndDeletionShareExhibitionLock() throws Exception {
        Fixture f = fixture(SubscriptionStatus.ACTIVE);

        runTogether(() -> deleteOrNotFound(f), () -> {
            try {
                subscriptionService.cancelSubscription(f.exhibitionId(), f.ownerId());
            } catch (ExhibitionException exception) {
                assertEquals(ExhibitionErrorCode.EXHIBITION_NOT_FOUND, exception.getErrorCode());
            }
            return true;
        });

        assertEquals(1, refundCount(f));
        inTransaction(() -> {
            assertTrue(exhibitions.findById(f.exhibitionId()).orElseThrow().isDeleted());
            assertEquals(SubscriptionStatus.CANCELED, subscriptions.findById(f.subscriptionId()).orElseThrow().getStatus());
            return null;
        });
    }

    private boolean deleteOrNotFound(Fixture f) {
        try {
            exhibitionService.deleteExhibition(f.exhibitionId());
            return true;
        } catch (ExhibitionException exception) {
            assertEquals(ExhibitionErrorCode.EXHIBITION_NOT_FOUND, exception.getErrorCode());
            return false;
        }
    }

    private int runTogether(Callable<Boolean> first, Callable<Boolean> second) throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var a = executor.submit(() -> { assertTrue(start.await(10, TimeUnit.SECONDS)); return first.call(); });
            var b = executor.submit(() -> { assertTrue(start.await(10, TimeUnit.SECONDS)); return second.call(); });
            start.countDown();
            return (a.get(20, TimeUnit.SECONDS) ? 1 : 0) + (b.get(20, TimeUnit.SECONDS) ? 1 : 0);
        } finally {
            executor.shutdownNow();
        }
    }

    private int refundCount(Fixture f) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT COUNT(*) FROM subscription_refunds WHERE exhibition_id = ?", Integer.class, bytes(f.exhibitionId())));
    }

    private Fixture fixture(SubscriptionStatus status) {
        return Objects.requireNonNull(transaction.execute(ignored -> {
            Account owner = Account.builder().role(Role.EXHIBITION_ADMIN).accountStatus(AccountStatus.ACTIVE).build();
            em.persist(owner);
            Exhibition exhibition = Exhibition.builder().account(owner).univName("테스트대").deptName("학과")
                    .slug("deletion-" + UUID.randomUUID()).isPublic(true).publishedAt(LocalDateTime.now()).build();
            em.persist(exhibition);
            em.persist(ExhibitionDetail.builder().exhibition(exhibition).title("테스트 전시").build());
            ExhibitionZone zone = ExhibitionZone.builder().exhibition(exhibition).name("그룹").build();
            em.persist(zone);
            Account artistAccount = Account.builder().role(Role.ARTIST_ADMIN).accountStatus(AccountStatus.ACTIVE).build();
            em.persist(artistAccount);
            Artist artist = Artist.builder().account(artistAccount).build();
            em.persist(artist);
            Artwork artwork = Artwork.builder().exhibition(exhibition).exhibitionZone(zone).title("작품")
                    .status(ArtworkStatus.PUBLISHED).exhibitionOnly(true).mainImg("https://example.com/artwork.webp").build();
            em.persist(artwork);
            ArtworkArtistMap author = ArtworkArtistMap.builder().artwork(artwork).artist(artist).artistRole("작가").build();
            artwork.getArtworkArtistMaps().add(author);
            em.persist(author);
            Bts bts = Bts.builder().exhibition(exhibition).title("BTS").mainImg("https://example.com/bts.webp").build();
            em.persist(bts);
            em.persist(BtsArtworkMap.builder().bts(bts).artwork(artwork).build());
            Plan plan = Plan.builder().name("기존 요금제").maxArtworkCount(100).build();
            em.persist(plan);
            Subscription subscription = Subscription.builder().exhibition(exhibition).plan(plan).status(status)
                    .billingCycle(BillingCycle.MONTHLY).months(1).paidAmount(new BigDecimal("30000"))
                    .startedAt(status == SubscriptionStatus.ACTIVE ? LocalDate.now().minusDays(5).atStartOfDay() : null)
                    .endedAt(status == SubscriptionStatus.ACTIVE ? LocalDate.now().plusDays(24).atTime(23, 59, 59) : null).build();
            em.persist(subscription);
            em.flush();
            return new Fixture(exhibition.getId(), owner.getId(), artwork.getId(), zone.getId(), bts.getId(), subscription.getId());
        }));
    }

    private <T> T inTransaction(Supplier<T> action) {
        return transaction.execute(ignored -> action.get());
    }

    private byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }

    private record Fixture(UUID exhibitionId, UUID ownerId, UUID artworkId, UUID zoneId, UUID btsId, UUID subscriptionId) { }
}
