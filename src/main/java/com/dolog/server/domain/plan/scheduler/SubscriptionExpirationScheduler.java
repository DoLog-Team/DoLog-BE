package com.dolog.server.domain.plan.scheduler;

import com.dolog.server.domain.exhibition.support.ExhibitionPublicityNotifier;
import com.dolog.server.domain.plan.entity.Subscription;
import com.dolog.server.domain.plan.entity.enums.SubscriptionStatus;
import com.dolog.server.domain.plan.repository.SubscriptionRepository;
import com.dolog.server.domain.exhibition.entity.Exhibition;
import com.dolog.server.domain.exhibition.repository.ExhibitionRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class SubscriptionExpirationScheduler {

    private final SubscriptionRepository subscriptionRepository;
    private final ExhibitionPublicityNotifier exhibitionPublicityNotifier;
    private final ExhibitionRepository exhibitionRepository;

    private final EntityManager entityManager;

    @Scheduled(cron = "0 0 4 * * *", zone = "Asia/Seoul")
    @Transactional
    public void expireOverdueSubscriptions() {
        LocalDateTime now = LocalDateTime.now();
        List<Subscription> overdue = subscriptionRepository
                .findByStatusAndEndedAtBefore(SubscriptionStatus.ACTIVE, now);

        int expiredCount = 0;
        for (Subscription subscription : overdue) {
            Exhibition exhibition = exhibitionRepository
                    .findNotDeletedByIdForUpdate(subscription.getExhibition().getId())
                    .orElse(null);
            if (exhibition == null) {
                continue;
            }
            // 후보를 조회한 뒤 삭제·해지가 진행됐을 수 있어 잠금 후 현재 상태를 확인한다.
            entityManager.refresh(subscription, LockModeType.PESSIMISTIC_WRITE);
            if (subscription.getStatus() != SubscriptionStatus.ACTIVE
                    || !subscription.getEndedAt().isBefore(now)) {
                continue;
            }
            subscription.markAsExpired();
            // 전시는 비공개 전환되지만, 출품된 작품의 두록 개인 페이지 노출은 별개로 유지된다
            exhibition.unpublish();
            exhibitionPublicityNotifier.notify(exhibition, false);
            expiredCount++;
        }

        log.info("만료 처리된 구독 {}건", expiredCount);
    }
}
