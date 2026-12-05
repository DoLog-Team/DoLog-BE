package com.dolog.server.domain.plan.service;

import com.dolog.server.domain.account.entity.Account;
import com.dolog.server.domain.artwork.service.artwork.command.ArtworkPlanLimitService;
import com.dolog.server.domain.exhibition.entity.Exhibition;
import com.dolog.server.domain.exhibition.exception.ExhibitionErrorCode;
import com.dolog.server.domain.exhibition.exception.ExhibitionException;
import com.dolog.server.domain.exhibition.repository.ExhibitionDetailRepository;
import com.dolog.server.domain.exhibition.repository.ExhibitionRepository;
import com.dolog.server.domain.plan.entity.Plan;
import com.dolog.server.domain.plan.entity.Subscription;
import com.dolog.server.domain.plan.entity.SubscriptionRefund;
import com.dolog.server.domain.plan.entity.enums.RefundStatus;
import com.dolog.server.domain.plan.entity.enums.SubscriptionStatus;
import com.dolog.server.domain.plan.repository.PlanRepository;
import com.dolog.server.domain.plan.repository.SubscriptionRefundRepository;
import com.dolog.server.domain.plan.repository.SubscriptionRepository;
import com.dolog.server.domain.plan.repository.SystemSettingRepository;
import com.dolog.server.domain.plan.web.dto.request.SubscriptionStatusUpdateRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DeletedExhibitionSubscriptionAccessTest {

    @Mock private SubscriptionRepository subscriptions;
    @Mock private SubscriptionRefundRepository refunds;
    @Mock private SystemSettingRepository settings;
    @Mock private ExhibitionRepository exhibitions;
    @Mock private ExhibitionDetailRepository details;
    @Mock private PlanRepository plans;
    @Mock private ArtworkPlanLimitService limits;
    @InjectMocks private SubscriptionServiceImpl service;

    @Test
    @DisplayName("삭제된 전시는 구독 신청·요금제 변경·일반 해지를 진행할 수 없다")
    void deletedExhibitionMutationsAreBlockedBeforeSubscriptionChanges() {
        Exhibition deleted = exhibition(true);
        UUID ownerId = deleted.getAccount().getId();

        assertNotFound(() -> service.createSubscription(deleted.getId(), ownerId, null));
        assertNotFound(() -> service.changePlan(deleted.getId(), ownerId, null));
        assertNotFound(() -> service.cancelSubscription(deleted.getId(), ownerId));

        verifyNoInteractions(subscriptions, refunds, plans, limits);
    }

    @Test
    @DisplayName("구독 ID로 직접 활성화해도 삭제된 전시면 상태를 변경하지 않는다")
    void deletedExhibitionCannotBeActivatedBySubscriptionId() {
        Exhibition deleted = exhibition(true);
        UUID subscriptionId = UUID.randomUUID();
        when(subscriptions.findExhibitionIdById(subscriptionId)).thenReturn(Optional.of(deleted.getId()));

        assertNotFound(() -> service.updateStatus(subscriptionId, request(SubscriptionStatus.ACTIVE)));

        verify(subscriptions, never()).findByIdForUpdate(any());
        verifyNoInteractions(refunds, limits);
    }

    @Test
    @DisplayName("삭제된 전시의 관리자 구독·환불 조회와 환불 완료 처리는 유지한다")
    void adminHistoryAndRefundCompletionRemainAvailable() {
        Exhibition deleted = exhibition(true);
        Subscription subscription = Subscription.builder().id(UUID.randomUUID()).exhibition(deleted)
                .plan(Plan.builder().id(UUID.randomUUID()).name("기존 요금제").build())
                .status(SubscriptionStatus.CANCELED).build();
        SubscriptionRefund refund = SubscriptionRefund.builder().id(UUID.randomUUID())
                .subscription(subscription).exhibition(deleted).status(RefundStatus.PENDING)
                .refundAmount(BigDecimal.TEN).build();
        when(subscriptions.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(subscription));
        when(refunds.findAllByOrderByRequestedAtDesc()).thenReturn(List.of(refund));
        when(refunds.findById(refund.getId())).thenReturn(Optional.of(refund));

        assertEquals(deleted.getId(), service.getSubscriptions(null).get(0).getExhibitionId());
        assertEquals(deleted.getId(), service.getRefunds(null).get(0).getExhibitionId());
        assertEquals(RefundStatus.COMPLETED, service.completeRefund(refund.getId()).getStatus());
        assertNotNull(refund.getCompletedAt());
        verifyNoInteractions(exhibitions, limits);
    }

    @Test
    @DisplayName("내 구독은 삭제 제외 계정 조회를 사용해 삭제 전시를 반환하지 않는다")
    void mySubscriptionsExcludeDeletedExhibition() {
        UUID accountId = UUID.randomUUID();

        assertTrue(service.getMySubscriptions(accountId).isEmpty());

        verify(exhibitions).findByAccountIdAndDeletedAtIsNull(accountId);
        verifyNoInteractions(subscriptions);
    }

    @Test
    @DisplayName("정상 전시의 결제 대기→활성 전이와 전시 만료일 반영은 유지한다")
    void normalActivationStillUpdatesExhibitionExpiration() {
        Exhibition exhibition = exhibition(false);
        Subscription subscription = Subscription.builder().id(UUID.randomUUID()).exhibition(exhibition)
                .status(SubscriptionStatus.PENDING_PAYMENT).months(1).build();
        when(subscriptions.findExhibitionIdById(subscription.getId())).thenReturn(Optional.of(exhibition.getId()));
        when(exhibitions.findNotDeletedByIdForUpdate(exhibition.getId())).thenReturn(Optional.of(exhibition));
        when(subscriptions.findByIdForUpdate(subscription.getId())).thenReturn(Optional.of(subscription));

        var result = service.updateStatus(subscription.getId(), request(SubscriptionStatus.ACTIVE));

        assertEquals(SubscriptionStatus.ACTIVE, result.getStatus());
        assertNotNull(subscription.getStartedAt());
        assertEquals(subscription.getEndedAt(), exhibition.getExpiresAt());
        verifyNoInteractions(refunds);
        verify(limits).recompute(eq(exhibition.getId()), any());
    }

    private Exhibition exhibition(boolean deleted) {
        Exhibition exhibition = Exhibition.builder().id(UUID.randomUUID())
                .account(Account.builder().id(UUID.randomUUID()).build())
                .publishedAt(LocalDateTime.now().minusDays(1)).build();
        if (deleted) exhibition.softDelete(LocalDateTime.now());
        return exhibition;
    }

    private SubscriptionStatusUpdateRequest request(SubscriptionStatus status) {
        SubscriptionStatusUpdateRequest request = new SubscriptionStatusUpdateRequest();
        ReflectionTestUtils.setField(request, "status", status);
        return request;
    }

    private void assertNotFound(org.junit.jupiter.api.function.Executable action) {
        ExhibitionException error = assertThrows(ExhibitionException.class, action);
        assertEquals(ExhibitionErrorCode.EXHIBITION_NOT_FOUND, error.getErrorCode());
    }
}
