package com.dolog.server.domain.exhibition.entity;

import com.dolog.server.domain.account.entity.Account;
import com.dolog.server.domain.exhibition.entity.enums.ExhibitionType;
import com.dolog.server.global.entity.BaseEntity;
import com.dolog.server.domain.exhibition.exception.ExhibitionException;
import com.dolog.server.domain.exhibition.exception.ExhibitionErrorCode;
import jakarta.persistence.*;
import lombok.*;

import java.util.UUID;
import java.time.LocalDateTime;
import java.util.Objects;

@Entity
@Getter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Table(name = "exhibitions")
public class Exhibition extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", columnDefinition = "BINARY(16)")
    private UUID id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false, unique = true)
    private Account account;

    @Column(name = "entry_code", length = 8, unique = true)
    private String entryCode;

    @Column(name = "artist_join_code", length = 8, unique = true)
    private String artistJoinCode;

    @Column(name = "entry_code_expires_at")
    private LocalDateTime entryCodeExpiresAt;

    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    @Column(name = "artist_join_code_expires_at")
    private LocalDateTime artistJoinCodeExpiresAt;

    @Column(name = "published_at")
    private LocalDateTime publishedAt;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    public boolean isDeleted() {
        return deletedAt != null;
    }

    public void softDelete(LocalDateTime at) {
        Objects.requireNonNull(at, "삭제 시각은 필수입니다.");

        // 중복 호출되어도 최초 삭제 시각을 유지한다.
        if (isDeleted()) {
            return;
        }

        this.deletedAt = at;
        this.isPublic = false;
    }

    public void requireNotDeleted() {
        if (isDeleted()) {
            throw new ExhibitionException(
                    ExhibitionErrorCode.EXHIBITION_NOT_FOUND
            );
        }
    }

    public void reissueEntryCode(String code, LocalDateTime codeExpiresAt) {
        this.entryCode = code;
        this.entryCodeExpiresAt = codeExpiresAt;
    }

    public void applySubscriptionEnd(LocalDateTime endAt) {
        this.expiresAt = endAt;
    }

    public void requireAvailable() {
        if (expiresAt != null && !expiresAt.isAfter(LocalDateTime.now())) {
            throw new ExhibitionException(ExhibitionErrorCode.EXHIBITION_EXPIRED);
        }
    }

    public void requireEntryCodeValid() {
        if (entryCodeExpiresAt != null && !entryCodeExpiresAt.isAfter(LocalDateTime.now())) {
            throw new ExhibitionException(ExhibitionErrorCode.ENTRY_CODE_EXPIRED);
        }
    }

    public void reissueArtistJoinCode(
            String artistJoinCode,
            LocalDateTime artistJoinCodeExpiresAt
    ) {
        this.artistJoinCode = artistJoinCode;
        this.artistJoinCodeExpiresAt = artistJoinCodeExpiresAt;
    }

    public void requireArtistJoinCodeValid() {
        if (artistJoinCodeExpiresAt != null
                && !artistJoinCodeExpiresAt.isAfter(LocalDateTime.now())) {
            throw new ExhibitionException(
                    ExhibitionErrorCode.ARTIST_JOIN_CODE_EXPIRED
            );
        }
    }

    // expiresAt은 활성 구독의 종료 시각이며, 활성 구독이 없으면 null(만료 없음)로 게시한다
    public void publish(LocalDateTime expiresAt) {
        if (this.isPublic) {
            throw new ExhibitionException(ExhibitionErrorCode.EXHIBITION_ALREADY_PUBLISHED);
        }
        this.isPublic = true;
        this.publishedAt = LocalDateTime.now();
        this.expiresAt = expiresAt;
    }

    // 구독 만료로 자동 비공개 전환 (스케줄러). 전시만 비공개되며, 출품된 작품의 두록 개인 페이지 노출은 별개로 유지된다.
    public void unpublish() {
        this.isPublic = false;
    }

    // 과거 시각도 허용한다 (전시 종료 후 기록 정리, 즉시 만료 처리 등). null이면 만료 없음으로 설정된다.
    public void extendExpiresAt(LocalDateTime newExpiresAt) {
        if (this.publishedAt == null) {
            throw new ExhibitionException(ExhibitionErrorCode.EXHIBITION_NOT_PUBLISHED);
        }
        this.expiresAt = newExpiresAt;
    }

    @Column(name = "univ_name", length = 100, nullable = false)
    private String univName;

    @Column(name = "college_name", length = 100)
    private String collegeName;

    @Column(name = "dept_name", length = 100, nullable = false)
    private String deptName;

    @Enumerated(EnumType.STRING)
    @Column(name = "exhibition_type", length = 50)
    private ExhibitionType exhibitionType;

    @Column(name = "slug", length = 100, unique = true, nullable = false)
    private String slug;

    @Column(name = "is_public", nullable = false)
    private boolean isPublic;

    @OneToOne(mappedBy = "exhibition", cascade = CascadeType.REMOVE, orphanRemoval = true)
    private ExhibitionMap exhibitionMap;

    @OneToOne(mappedBy = "exhibition", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private ExhibitionDetail exhibitionDetail;

    public void updateBasicInfo(String univName, String collegeName, String deptName, ExhibitionType exhibitionType, String slug, Boolean isPublic) {
        if (univName != null) {
            this.univName = univName;
        }
        if (collegeName != null) {
            this.collegeName = collegeName;
        }
        if (deptName != null) {
            this.deptName = deptName;
        }
        if (exhibitionType != null) {
            this.exhibitionType = exhibitionType;
        }
        if (slug != null) {
            this.slug = slug;
        }
        if (isPublic != null) {
            this.isPublic = isPublic;
        }
    }

}
