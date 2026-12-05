package com.dolog.server.domain.bts.service;

import com.dolog.server.domain.bts.repository.BtsArtworkMapRepository;
import com.dolog.server.domain.bts.repository.BtsRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ExhibitionBtsDeletionService {

    private final BtsArtworkMapRepository btsArtworkMapRepository;
    private final BtsRepository btsRepository;

    /**
     * 호출자는 전시 행 잠금을 획득한 뒤 전시 삭제와 같은 트랜잭션에서 호출한다.
     * 벌크 갱신이므로 이미 로드한 BTS나 연결 엔티티의 상태는 자동 갱신되지 않는다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void softDeleteByExhibitionId(UUID exhibitionId, LocalDateTime deletedAt) {
        Objects.requireNonNull(exhibitionId, "전시 ID는 필수입니다.");
        Objects.requireNonNull(deletedAt, "삭제 시각은 필수입니다.");

        btsArtworkMapRepository.hideByExhibitionId(exhibitionId, deletedAt);
        btsRepository.hideByExhibitionId(exhibitionId, deletedAt);
    }
}
