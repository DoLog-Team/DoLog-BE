package com.dolog.server.domain.notification.scheduler;

import com.dolog.server.domain.account.entity.Account;
import com.dolog.server.domain.exhibition.entity.Exhibition;
import com.dolog.server.domain.exhibition.repository.ExhibitionDetailRepository;
import com.dolog.server.domain.exhibition.repository.ExhibitionRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import com.dolog.server.domain.notification.entity.enums.NotificationType;
import com.dolog.server.domain.notification.service.NotificationService;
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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class PlanExpiringNotificationSchedulerTest {

    @Mock
    private SubscriptionRepository subscriptionRepository;

    @Mock
    private ExhibitionDetailRepository exhibitionDetailRepository;

    @Mock
    private NotificationService notificationService;

    @Mock private ExhibitionRepository exhibitionRepository;
    @Mock private EntityManager entityManager;

    @InjectMocks
    private PlanExpiringNotificationScheduler scheduler;

    @Test
    @DisplayName("종료일 D-7/D-3/D-1인 구독마다 각각 전시 어드민에게 알림이 간다")
    void notifiesAtEachCheckpoint() {
        Subscription d7 = subscription(7);
        Subscription d3 = subscription(3);
        Subscription d1 = subscription(1);

        LocalDateTime now = LocalDateTime.now();
        when(subscriptionRepository.findByStatusAndEndedAtBetween(
                eq(SubscriptionStatus.ACTIVE), any(), any()))
                .thenAnswer(invocation -> {
                    LocalDateTime from = invocation.getArgument(1);
                    long daysFromNow = java.time.Duration.between(now, from).toDays();
                    if (daysFromNow == 6) return List.of(d7);
                    if (daysFromNow == 2) return List.of(d3);
                    if (daysFromNow == 0) return List.of(d1);
                    return List.of();
                });
        when(exhibitionDetailRepository.findByExhibitionId(any())).thenReturn(java.util.Optional.empty());
        for (Subscription subscription : List.of(d7, d3, d1)) {
            when(exhibitionRepository.findNotDeletedByIdForUpdate(subscription.getExhibition().getId()))
                    .thenReturn(Optional.of(subscription.getExhibition()));
        }

        scheduler.notifyPlanExpiringSoon();

        verify(notificationService).send(eq(d7.getExhibition().getAccount()), eq(NotificationType.PLAN_EXPIRING_SOON),
                argThat(payload -> "7".equals(payload.get("daysLeft"))), eq(d7.getExhibition().getId()));
        verify(notificationService).send(eq(d3.getExhibition().getAccount()), eq(NotificationType.PLAN_EXPIRING_SOON),
                argThat(payload -> "3".equals(payload.get("daysLeft"))), eq(d3.getExhibition().getId()));
        verify(notificationService).send(eq(d1.getExhibition().getAccount()), eq(NotificationType.PLAN_EXPIRING_SOON),
                argThat(payload -> "1".equals(payload.get("daysLeft"))), eq(d1.getExhibition().getId()));
    }

    @Test
    @DisplayName("삭제된 전시에는 만료 임박 알림을 보내지 않는다")
    void skipsDeletedExhibition() {
        Subscription subscription = subscription(7);
        subscription.getExhibition().softDelete(LocalDateTime.now());
        when(subscriptionRepository.findByStatusAndEndedAtBetween(eq(SubscriptionStatus.ACTIVE), any(), any()))
                .thenReturn(List.of(subscription));

        scheduler.notifyPlanExpiringSoon();

        verifyNoInteractions(entityManager, notificationService, exhibitionDetailRepository);
    }

    @Test
    @DisplayName("알림 후보 조회 후 취소된 구독에는 알림을 보내지 않는다")
    void skipsCancellationWhileWaiting() {
        Subscription subscription = subscription(7);
        when(subscriptionRepository.findByStatusAndEndedAtBetween(eq(SubscriptionStatus.ACTIVE), any(), any()))
                .thenReturn(List.of(subscription));
        when(exhibitionRepository.findNotDeletedByIdForUpdate(subscription.getExhibition().getId()))
                .thenReturn(Optional.of(subscription.getExhibition()));
        doAnswer(invocation -> {
            subscription.cancelSubscription(LocalDateTime.now());
            return null;
        }).when(entityManager).refresh(subscription, LockModeType.PESSIMISTIC_WRITE);

        scheduler.notifyPlanExpiringSoon();

        verifyNoInteractions(notificationService, exhibitionDetailRepository);
    }

    private Subscription subscription(int daysLeft) {
        Exhibition exhibition = Exhibition.builder().id(UUID.randomUUID()).slug("exp-" + daysLeft)
                .account(Account.builder().id(UUID.randomUUID()).build())
                .build();
        return Subscription.builder()
                .id(UUID.randomUUID())
                .exhibition(exhibition)
                .status(SubscriptionStatus.ACTIVE)
                .billingCycle(BillingCycle.MONTHLY)
                .months(1)
                .startedAt(LocalDateTime.now().minusMonths(1))
                .endedAt(LocalDateTime.now().plusDays(daysLeft))
                .build();
    }
}
