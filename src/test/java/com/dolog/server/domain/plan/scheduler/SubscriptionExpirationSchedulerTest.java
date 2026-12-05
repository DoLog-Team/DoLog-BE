package com.dolog.server.domain.plan.scheduler;

import com.dolog.server.domain.exhibition.entity.Exhibition;
import com.dolog.server.domain.exhibition.repository.ExhibitionRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import com.dolog.server.domain.exhibition.support.ExhibitionPublicityNotifier;
import com.dolog.server.domain.plan.entity.Subscription;
import com.dolog.server.domain.plan.entity.enums.BillingCycle;
import com.dolog.server.domain.plan.entity.enums.SubscriptionStatus;
import com.dolog.server.domain.plan.repository.SubscriptionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class SubscriptionExpirationSchedulerTest {

    @Mock
    private SubscriptionRepository subscriptionRepository;

    @Mock
    private ExhibitionPublicityNotifier exhibitionPublicityNotifier;

    @Mock private ExhibitionRepository exhibitionRepository;
    @Mock private EntityManager entityManager;

    @InjectMocks
    private SubscriptionExpirationScheduler scheduler;

    @Test
    @DisplayName("만료된 구독을 EXPIRED로 바꾸고, 연결된 전시도 비공개로 전환하면서 영향받는 작가에게 알린다")
    void expiresSubscriptionAndUnpublishesExhibition() {
        Exhibition exhibition = Exhibition.builder().id(UUID.randomUUID()).isPublic(true).build();
        Subscription subscription = Subscription.builder()
                .exhibition(exhibition).status(SubscriptionStatus.ACTIVE)
                .billingCycle(BillingCycle.MONTHLY).months(1)
                .startedAt(LocalDateTime.now().minusMonths(2))
                .endedAt(LocalDateTime.now().minusDays(1))
                .build();

        when(subscriptionRepository.findByStatusAndEndedAtBefore(eq(SubscriptionStatus.ACTIVE), any()))
                .thenReturn(List.of(subscription));
        when(exhibitionRepository.findNotDeletedByIdForUpdate(exhibition.getId())).thenReturn(Optional.of(exhibition));

        scheduler.expireOverdueSubscriptions();

        assertEquals(SubscriptionStatus.EXPIRED, subscription.getStatus());
        assertFalse(exhibition.isPublic());
        verify(exhibitionPublicityNotifier).notify(exhibition, false);
    }

    @Test
    @DisplayName("삭제 전시는 만료 처리와 비공개 알림 대상에서 제외한다")
    void skipsDeletedExhibitions() {
        Exhibition deleted = Exhibition.builder().id(UUID.randomUUID()).build();
        deleted.softDelete(LocalDateTime.now());
        Subscription subscription = Subscription.builder().exhibition(deleted)
                .status(SubscriptionStatus.ACTIVE).endedAt(LocalDateTime.now().minusDays(1)).build();
        when(subscriptionRepository.findByStatusAndEndedAtBefore(eq(SubscriptionStatus.ACTIVE), any()))
                .thenReturn(List.of(subscription));

        scheduler.expireOverdueSubscriptions();

        assertEquals(SubscriptionStatus.ACTIVE, subscription.getStatus());
        verifyNoInteractions(entityManager, exhibitionPublicityNotifier);
    }

    @Test
    @DisplayName("후보 조회 후 해지된 구독을 EXPIRED로 덮어쓰거나 알리지 않는다")
    void doesNotOverwriteCancellationWhileWaiting() {
        Exhibition exhibition = Exhibition.builder().id(UUID.randomUUID()).build();
        Subscription subscription = Subscription.builder().exhibition(exhibition)
                .status(SubscriptionStatus.ACTIVE).endedAt(LocalDateTime.now().minusDays(1)).build();
        when(subscriptionRepository.findByStatusAndEndedAtBefore(eq(SubscriptionStatus.ACTIVE), any()))
                .thenReturn(List.of(subscription));
        when(exhibitionRepository.findNotDeletedByIdForUpdate(exhibition.getId())).thenReturn(Optional.of(exhibition));
        doAnswer(invocation -> {
            subscription.cancelSubscription(LocalDateTime.now());
            return null;
        }).when(entityManager).refresh(subscription, LockModeType.PESSIMISTIC_WRITE);

        scheduler.expireOverdueSubscriptions();

        assertEquals(SubscriptionStatus.CANCELED, subscription.getStatus());
        verifyNoInteractions(exhibitionPublicityNotifier);
    }
}
