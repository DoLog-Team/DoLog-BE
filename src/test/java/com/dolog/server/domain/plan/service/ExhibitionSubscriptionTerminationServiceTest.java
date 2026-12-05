package com.dolog.server.domain.plan.service;

import com.dolog.server.domain.account.entity.Account;
import com.dolog.server.domain.artwork.service.artwork.command.ArtworkPlanLimitService;
import com.dolog.server.domain.exhibition.entity.Exhibition;
import com.dolog.server.domain.exhibition.exception.ExhibitionErrorCode;
import com.dolog.server.domain.exhibition.exception.ExhibitionException;
import com.dolog.server.domain.exhibition.repository.ExhibitionDetailRepository;
import com.dolog.server.domain.exhibition.repository.ExhibitionRepository;
import com.dolog.server.domain.plan.entity.Subscription;
import com.dolog.server.domain.plan.entity.SubscriptionRefund;
import com.dolog.server.domain.plan.entity.SystemSetting;
import com.dolog.server.domain.plan.entity.enums.RefundStatus;
import com.dolog.server.domain.plan.entity.enums.SubscriptionStatus;
import com.dolog.server.domain.plan.repository.PlanRepository;
import com.dolog.server.domain.plan.repository.SubscriptionRefundRepository;
import com.dolog.server.domain.plan.repository.SubscriptionRepository;
import com.dolog.server.domain.plan.repository.SystemSettingRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ExhibitionSubscriptionTerminationServiceTest {

    private static final List<SubscriptionStatus> ONGOING_STATUSES =
            List.of(SubscriptionStatus.PENDING_PAYMENT, SubscriptionStatus.ACTIVE);
    private static final LocalDateTime DELETED_AT = LocalDateTime.of(2026, 12, 6, 14, 30);

    @Mock private SubscriptionRepository subscriptionRepository;
    @Mock private SubscriptionRefundRepository refundRepository;
    @InjectMocks private ExhibitionSubscriptionTerminationService service;

    @Test
    @DisplayName("활성 구독은 기존 계약 기간으로 환불 대기 기록을 만든 뒤 삭제 시각에 종료한다")
    void activeSubscriptionCreatesRefundBeforeImmediateCancellation() {
        Exhibition exhibition = exhibition();
        Subscription subscription = activeSubscription(exhibition);
        LocalDateTime plannedEnd = subscription.getEndedAt();
        when(subscriptionRepository.findFirstByExhibitionIdAndStatusInOrderByCreatedAtDesc(
                exhibition.getId(), ONGOING_STATUSES)).thenReturn(Optional.of(subscription));
        when(refundRepository.save(any(SubscriptionRefund.class))).thenAnswer(invocation -> {
            assertEquals(SubscriptionStatus.ACTIVE, subscription.getStatus());
            assertEquals(plannedEnd, subscription.getEndedAt());
            return invocation.getArgument(0);
        });

        service.terminateForExhibitionDeletion(exhibition, DELETED_AT);

        ArgumentCaptor<SubscriptionRefund> captor = ArgumentCaptor.forClass(SubscriptionRefund.class);
        verify(refundRepository).save(captor.capture());
        SubscriptionRefund refund = captor.getValue();
        assertSame(subscription, refund.getSubscription());
        assertSame(exhibition, refund.getExhibition());
        assertEquals(30, refund.getTotalDays());
        assertEquals(6, refund.getUsedDays());
        assertEquals(0, new BigDecimal("24000").compareTo(refund.getRefundAmount()));
        assertEquals(RefundStatus.PENDING, refund.getStatus());
        assertEquals(DELETED_AT, refund.getRequestedAt());
        assertNull(refund.getCompletedAt());
        assertEquals(SubscriptionStatus.CANCELED, subscription.getStatus());
        assertEquals(DELETED_AT, subscription.getEndedAt());
        // 전시 자체의 상태 변경은 최종 삭제 서비스에서 함께 수행한다.
        assertFalse(exhibition.isDeleted());
        assertTrue(exhibition.isPublic());
        assertEquals(LocalDateTime.of(2026, 12, 30, 23, 59, 59), exhibition.getExpiresAt());
    }

    @Test
    @DisplayName("결제 대기 구독은 환불 없이 삭제 시각에 취소한다")
    void pendingPaymentIsCanceledWithoutRefund() {
        Exhibition exhibition = exhibition();
        Subscription subscription = Subscription.builder().exhibition(exhibition)
                .status(SubscriptionStatus.PENDING_PAYMENT).build();
        when(subscriptionRepository.findFirstByExhibitionIdAndStatusInOrderByCreatedAtDesc(
                exhibition.getId(), ONGOING_STATUSES)).thenReturn(Optional.of(subscription));

        service.terminateForExhibitionDeletion(exhibition, DELETED_AT);

        assertEquals(SubscriptionStatus.CANCELED, subscription.getStatus());
        assertEquals(DELETED_AT, subscription.getEndedAt());
        verifyNoInteractions(refundRepository);
    }

    @Test
    @DisplayName("진행 중인 구독이 없으면 환불 기록을 만들지 않고 정상 종료한다")
    void noOngoingSubscriptionIsAllowed() {
        Exhibition exhibition = exhibition();
        when(subscriptionRepository.findFirstByExhibitionIdAndStatusInOrderByCreatedAtDesc(
                exhibition.getId(), ONGOING_STATUSES)).thenReturn(Optional.empty());

        assertDoesNotThrow(() -> service.terminateForExhibitionDeletion(exhibition, DELETED_AT));

        verifyNoInteractions(refundRepository);
    }

    @Test
    @DisplayName("다시 호출할 때 취소된 구독은 조회 대상에서 빠져 환불을 중복 생성하지 않는다")
    void sequentialRetryDoesNotCreateDuplicateRefund() {
        Exhibition exhibition = exhibition();
        Subscription subscription = activeSubscription(exhibition);
        when(subscriptionRepository.findFirstByExhibitionIdAndStatusInOrderByCreatedAtDesc(
                eq(exhibition.getId()), any())).thenAnswer(invocation -> {
            Collection<SubscriptionStatus> statuses = invocation.getArgument(1);
            return statuses.contains(subscription.getStatus())
                    ? Optional.of(subscription) : Optional.empty();
        });

        service.terminateForExhibitionDeletion(exhibition, DELETED_AT);
        service.terminateForExhibitionDeletion(exhibition, DELETED_AT.plusHours(1));

        verify(refundRepository, times(1)).save(any(SubscriptionRefund.class));
        assertEquals(SubscriptionStatus.CANCELED, subscription.getStatus());
        assertEquals(DELETED_AT, subscription.getEndedAt());
    }

    @Test
    @DisplayName("환불 기록 저장이 실패하면 구독 취소를 먼저 진행하지 않는다")
    void refundFailureDoesNotCancelSubscription() {
        Exhibition exhibition = exhibition();
        Subscription subscription = activeSubscription(exhibition);
        LocalDateTime plannedEnd = subscription.getEndedAt();
        when(subscriptionRepository.findFirstByExhibitionIdAndStatusInOrderByCreatedAtDesc(
                exhibition.getId(), ONGOING_STATUSES)).thenReturn(Optional.of(subscription));
        when(refundRepository.save(any(SubscriptionRefund.class)))
                .thenThrow(new IllegalStateException("환불 기록 저장 실패"));

        assertThrows(IllegalStateException.class,
                () -> service.terminateForExhibitionDeletion(exhibition, DELETED_AT));

        assertEquals(SubscriptionStatus.ACTIVE, subscription.getStatus());
        assertEquals(plannedEnd, subscription.getEndedAt());
    }

    @Test
    @DisplayName("이미 삭제된 전시는 구독과 환불 내역을 변경하지 않는다")
    void alreadyDeletedExhibitionIsRejected() {
        Exhibition exhibition = exhibition();
        exhibition.softDelete(DELETED_AT);

        ExhibitionException exception = assertThrows(ExhibitionException.class,
                () -> service.terminateForExhibitionDeletion(exhibition, DELETED_AT.plusHours(1)));

        assertEquals(ExhibitionErrorCode.EXHIBITION_NOT_FOUND, exception.getErrorCode());
        verifyNoInteractions(subscriptionRepository, refundRepository);
    }

    @Test
    @DisplayName("일반 구독 해지는 기존 유예기간과 환불 대기 기록 생성을 유지한다")
    void normalCancellationKeepsGracePeriod() {
        Exhibition exhibition = exhibition();
        // 일반 해지는 현재 날짜를 기준으로 하므로 계약 기간도 현재에 맞춘다.
        LocalDate today = LocalDate.now();
        Subscription subscription = Subscription.builder().exhibition(exhibition).status(SubscriptionStatus.ACTIVE)
                .startedAt(today.minusDays(5).atStartOfDay())
                .endedAt(today.plusDays(24).atTime(23, 59, 59))
                .paidAmount(new BigDecimal("30000")).build();
        ExhibitionRepository exhibitions = mock(ExhibitionRepository.class);
        SystemSettingRepository settings = mock(SystemSettingRepository.class);
        SubscriptionServiceImpl normalService = new SubscriptionServiceImpl(
                subscriptionRepository, refundRepository, settings, exhibitions,
                mock(ExhibitionDetailRepository.class), mock(PlanRepository.class),
                mock(ArtworkPlanLimitService.class)
        );
        when(exhibitions.findNotDeletedByIdForUpdate(exhibition.getId())).thenReturn(Optional.of(exhibition));
        when(subscriptionRepository.findFirstByExhibitionIdAndStatusInOrderByCreatedAtDesc(
                exhibition.getId(), ONGOING_STATUSES)).thenReturn(Optional.of(subscription));
        when(settings.findById(SubscriptionServiceImpl.CANCEL_GRACE_DAYS_KEY)).thenReturn(Optional.of(
                SystemSetting.builder().key(SubscriptionServiceImpl.CANCEL_GRACE_DAYS_KEY).value("3").build()
        ));

        normalService.cancelSubscription(exhibition.getId(), exhibition.getAccount().getId());

        assertEquals(SubscriptionStatus.CANCELED, subscription.getStatus());
        assertEquals(today.plusDays(3).atTime(LocalTime.of(23, 59, 59)), subscription.getEndedAt());
        assertEquals(subscription.getEndedAt(), exhibition.getExpiresAt());
        verify(refundRepository).save(any(SubscriptionRefund.class));
    }

    private Exhibition exhibition() {
        return Exhibition.builder().id(UUID.randomUUID())
                .account(Account.builder().id(UUID.randomUUID()).build())
                .isPublic(true).expiresAt(LocalDateTime.of(2026, 12, 30, 23, 59, 59)).build();
    }

    private Subscription activeSubscription(Exhibition exhibition) {
        return Subscription.builder().id(UUID.randomUUID()).exhibition(exhibition)
                .status(SubscriptionStatus.ACTIVE)
                .startedAt(LocalDateTime.of(2026, 12, 1, 0, 0))
                .endedAt(LocalDateTime.of(2026, 12, 30, 23, 59, 59))
                .paidAmount(new BigDecimal("30000")).build();
    }
}
