package com.dolog.server.domain.plan.service;

import com.dolog.server.domain.exhibition.entity.Exhibition;
import com.dolog.server.domain.plan.entity.SubscriptionRefund;
import com.dolog.server.domain.plan.entity.enums.SubscriptionStatus;
import com.dolog.server.domain.plan.repository.SubscriptionRefundRepository;
import com.dolog.server.domain.plan.repository.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class ExhibitionSubscriptionTerminationService {

    private final SubscriptionRepository subscriptionRepository;
    private final SubscriptionRefundRepository subscriptionRefundRepository;

    /**
     * 전시 삭제로 인한 구독 종료. 호출자는 전시 행 잠금을 획득한 상태에서
     * 같은 트랜잭션 안에서 이 메서드와 전시 소프트 삭제를 실행해야 한다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void terminateForExhibitionDeletion(
            Exhibition exhibition,
            LocalDateTime deletedAt
    ) {
        Objects.requireNonNull(deletedAt, "삭제 시각은 필수입니다.");
        exhibition.requireNotDeleted();

        subscriptionRepository
                .findFirstByExhibitionIdAndStatusInOrderByCreatedAtDesc(
                        exhibition.getId(),
                        List.of(
                                SubscriptionStatus.PENDING_PAYMENT,
                                SubscriptionStatus.ACTIVE
                        )
                )
                .ifPresent(subscription -> {
                    if (subscription.getStatus() == SubscriptionStatus.ACTIVE) {
                        // 원래 계약 종료일을 변경하기 전에 기존 계산식으로 환불액을 계산한다.
                        SubscriptionRefund refund = SubscriptionRefund.calculate(
                                subscription, deletedAt, deletedAt
                        );
                        subscriptionRefundRepository.save(refund);
                    }

                    // 전시 삭제에만 적용한다. 일반 해지의 유예기간 로직은 별도로 유지한다.
                    subscription.cancelSubscription(deletedAt);
                });
    }
}
