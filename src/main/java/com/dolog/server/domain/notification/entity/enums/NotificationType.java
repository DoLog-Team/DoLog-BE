package com.dolog.server.domain.notification.entity.enums;

// 알림 종류. 대상은 주석의 역할 기준
public enum NotificationType {

    // 작가 알림
    ARTIST_JOIN_APPROVED,       // 참여 승인
    ARTIST_JOIN_REJECTED,       // 참여 거절
    ARTIST_REMOVED,             // 참여 제외
    ZONE_HIDDEN,                // 작품 그룹 숨김
    ZONE_SHOWN,                 // 작품 그룹 재공개
    ARTWORK_HIDDEN,             // 작품 숨김 처리 (관리자 조치)
    ARTWORK_SHOWN,              // 작품 숨김 해제 (관리자 조치)
    ARTWORK_GROUP_ASSIGNED,     // 작품을 다른 그룹으로 배치 (관리자 조치), 그룹 없는 작품이 있는 전시에 새 그룹 등록
    ARTWORK_GROUP_REMOVED,      // 소속 그룹이 삭제되어 그룹 해제됨
    ARTWORK_UNPUBLISHED,        // 전시 필수 항목 설정 변경으로 자동 비공개 처리
    ARTWORK_REPUBLISHED,        // 전시 필수 항목 설정 완화로 자동 재공개 처리
    ARTWORK_FIELDS_HIDDEN,      // 전시 항목 설정 변경으로 출품 정보 항목이 새로 숨겨짐
    ARTWORK_EXHIBITION_DELETED, // 소속 전시가 삭제되어 작품이 비공개 처리됨
    EXHIBITION_UNPUBLISHED,     // 소속 전시가 비공개로 전환되어 전시에만 공개였던 작품이 노출되지 않게 됨
    EXHIBITION_REPUBLISHED,     // 소속 전시가 다시 공개되어 작품이 다시 노출됨
    ARTWORK_PLAN_LIMIT_CLEARED, // 플랜 한도 자리 확보로 미노출이 풀려 작품이 다시 노출됨
    ARTWORK_PLAN_LIMIT_EXCEEDED, // 출품 시점에 플랜 한도를 초과해 작품이 미노출 처리됨
    PLAN_UPGRADE_ARTWORKS_PUBLISHED, // 플랜 업그레이드로 미노출이었던 작품(들)이 공개로 전환됨 (전시 기준 묶음)
    PLAN_DOWNGRADE_ARTWORKS_HIDDEN, // 플랜 다운그레이드로 공개였던 작품(들)이 미노출로 전환됨 (전시 기준 묶음)

    // 전시 어드민 알림
    ARTIST_JOIN_REQUESTED,      // 작가 참여 신청
    ARTIST_JOIN_CANCELLED,      // 승인 전 참여 신청 취소
    ARTIST_WITHDRAWN,           // 소속 작가 참여 종료
    ARTWORK_CANCELLED,          // 소속 작가 작품 출품 취소
    ARTIST_ACCOUNT_DELETED,     // 소속 작가 계정 탈퇴
    PLAN_EXPIRING_SOON,         // 플랜 만료 임박
    PLAN_LIMIT_EXCEEDED         // 플랜 한도 초과
}
