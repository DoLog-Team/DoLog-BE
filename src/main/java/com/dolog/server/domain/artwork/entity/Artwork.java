package com.dolog.server.domain.artwork.entity;

import com.dolog.server.domain.artwork.entity.enums.ArtworkSizeType;
import com.dolog.server.domain.artwork.entity.enums.ArtworkStatus;
import com.dolog.server.domain.exhibition.entity.Exhibition;
import com.dolog.server.domain.exhibition.entity.ExhibitionZone;
import com.dolog.server.global.entity.BaseEntity;
import com.dolog.server.global.order.Orderable;
import com.dolog.server.global.util.TextUtils;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.BatchSize;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import java.util.UUID;

@Entity
@org.hibernate.annotations.SQLRestriction("deleted_at IS NULL")
@Getter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Table(name = "artworks")
public class Artwork extends BaseEntity implements Orderable {

    @Column(name = "deleted_at")
    private java.time.LocalDateTime deletedAt;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(columnDefinition = "BINARY(16)")
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "exhibition_id")
    private Exhibition exhibition;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "zone_id")
    private ExhibitionZone exhibitionZone;

    @Column(name = "submitted_at")
    private LocalDateTime submittedAt;

    @Builder.Default
    @BatchSize(size = 100)
    @OneToMany(mappedBy = "artwork", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("orderIndex ASC")
    private List<ArtworkImg> artworkImg = new ArrayList<>();

    @Column(length = 255)
    private String title;

    @Column(length = 100)
    private String category;

    @Column(length = 1000)
    private String material;

    private String size;

    @Lob
    @Column(columnDefinition = "TEXT")
    private String description;

    @Lob
    @Column(name = "main_img", length = 700)
    private String mainImg;

    @Column(name = "location_map", length = 700)
    private String locationMap;

    @Column(name = "purchase_url")
    private String purchaseUrl;

    @Column(name = "youtube_url")
    private String youtubeUrl;

    @Column(name = "order_index")
    private Integer orderIndex;

    @Column(name = "short_intro")
    private String shortIntro;

    @Column(precision = 10, scale = 2)
    private BigDecimal width;

    @Column(precision = 10, scale = 2)
    private BigDecimal height;

    @Column(precision = 10, scale = 2)
    private BigDecimal depth;

    // null이면 사이즈 미입력. 숫자 입력이 들어오면 DIMENSIONS가 된다.
    @Enumerated(EnumType.STRING)
    @Column(name = "size_type")
    private ArtworkSizeType sizeType;

    // 영상 길이(초). 아직 입력은 받지 않고 v1 데이터 정리로만 채운다.
    @Column(name = "duration_seconds")
    private Integer durationSeconds;

    @Column(name = "production_start_year")
    private Integer productionStartYear;

    @Column(name = "production_start_month")
    private Integer productionStartMonth;

    @Column(name = "production_start_day")
    private Integer productionStartDay;

    @Column(name = "production_end_year")
    private Integer productionEndYear;

    @Column(name = "production_end_month")
    private Integer productionEndMonth;

    @Column(name = "production_end_day")
    private Integer productionEndDay;

    @Column(name = "purchase_chat_url")
    private String purchaseChatUrl;

    @Column(name = "show_purchase_button")
    private Boolean showPurchaseButton;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ArtworkStatus status = ArtworkStatus.DRAFT;

    @Column(name = "hidden_at")
    private LocalDateTime hiddenAt;

    // 작가 설정(status), 관리자 숨김(hiddenAt)과는 별개로, 플랜의 작품 노출 한도를 넘어 자동으로 미노출된 상태
    @Column(name = "plan_limit_exceeded_at")
    private LocalDateTime planLimitExceededAt;

    // 전시 필수 항목 설정 때문에 시스템이 자동으로 비공개 처리했는지. 작가가 직접 상태를 바꾸면 비워진다.
    @Column(name = "auto_drafted_at")
    private LocalDateTime autoDraftedAt;

    // true면 출품된 작품이어도 두록 개인 페이지에는 노출되지 않고 전시에서만 보인다.
    @Builder.Default
    @Column(name = "exhibition_only", nullable = false)
    private boolean exhibitionOnly = false;

    @Builder.Default
    @Column(name = "view_count", nullable = false)
    private long viewCount = 0L;

    @Builder.Default
    @BatchSize(size = 100)
    @OneToMany(mappedBy = "artwork", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<ArtworkArtistMap> artworkArtistMaps = new ArrayList<>();

    @Builder.Default
    @BatchSize(size = 100)
    @OneToMany(mappedBy = "artwork", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("orderIndex ASC")
    private List<ArtworkMaterial> materials = new ArrayList<>();


    /**
     * 기본 정보 업데이트
     */
    public void updateBasicInfo(String title, String description, String purchaseUrl, String youtubeUrl) {
        if (title != null) this.title = title;
        if (description != null) this.description = description;
        if (purchaseUrl != null) this.purchaseUrl = purchaseUrl;
        if (youtubeUrl != null) this.youtubeUrl = youtubeUrl;
    }

    // 아래 update 메서드들은 PATCH 용으로 null(안 보냄)은 무시하고, 선택 문자열의 빈 값은 비우기(null)로 본다.
    public void updateText(String title, String category, String description, String shortIntro) {
        if (title != null) this.title = title;
        if (category != null) this.category = TextUtils.blankToNull(category);
        if (description != null) this.description = TextUtils.blankToNull(description);
        if (shortIntro != null) this.shortIntro = TextUtils.blankToNull(shortIntro);
    }

    // clear* 가 true면 값을 지운다(null). 작가 입력은 가로·세로·높이만 받으므로, 숫자가 하나라도 남아있으면
    // DIMENSIONS로 본다. 실제로 지운(clear) 게 있는데 그 결과 숫자가 하나도 안 남으면 사이즈 자체가 없는
    // 것으로 보고 sizeType도 같이 비운다 — clear 없이 그냥 숫자 없는 호출(no-op)은 기존 유형(VARIABLE/ROUND)을 유지한다.
    public void updateSize(BigDecimal width, BigDecimal height, BigDecimal depth,
                            boolean clearWidth, boolean clearHeight, boolean clearDepth) {
        if (clearWidth) this.width = null;
        else if (width != null) this.width = width;
        if (clearHeight) this.height = null;
        else if (height != null) this.height = height;
        if (clearDepth) this.depth = null;
        else if (depth != null) this.depth = depth;

        if (this.width != null || this.height != null || this.depth != null) {
            this.sizeType = ArtworkSizeType.DIMENSIONS;
        } else if (clearWidth || clearHeight || clearDepth) {
            this.sizeType = null;
        }
    }

    // 전시 "사이즈 필수" 충족 여부. 가변은 숫자 없이, 원형은 지름만으로 충족한다. 높이는 부피가 있는 작품만 입력한다.
    public boolean hasRequiredSize() {
        if (sizeType == ArtworkSizeType.VARIABLE) return true;
        if (sizeType == ArtworkSizeType.ROUND) return width != null;
        return width != null && height != null;
    }

    public void updateProductionPeriod(Integer startYear, Integer startMonth, Integer startDay,
                                       Integer endYear, Integer endMonth, Integer endDay) {
        if (startYear != null) this.productionStartYear = startYear;
        if (startMonth != null) this.productionStartMonth = startMonth;
        if (startDay != null) this.productionStartDay = startDay;
        if (endYear != null) this.productionEndYear = endYear;
        if (endMonth != null) this.productionEndMonth = endMonth;
        if (endDay != null) this.productionEndDay = endDay;
    }

    // 시작 날짜 입력 체크를 해제했을 때: updateProductionPeriod는 null을 "값 유지"로 보기 때문에 따로 명시적으로 지운다
    public void clearProductionStartDate() {
        this.productionStartYear = null;
        this.productionStartMonth = null;
        this.productionStartDay = null;
    }

    // 종료 날짜 입력 체크를 해제했을 때: updateProductionPeriod는 null을 "값 유지"로 보기 때문에 따로 명시적으로 지운다
    public void clearProductionEndDate() {
        this.productionEndYear = null;
        this.productionEndMonth = null;
        this.productionEndDay = null;
    }

    public void updatePurchaseInfo(String purchaseUrl, String purchaseChatUrl,
                                   Boolean showPurchaseButton, String youtubeUrl) {
        if (purchaseUrl != null) this.purchaseUrl = TextUtils.blankToNull(purchaseUrl);
        if (purchaseChatUrl != null) this.purchaseChatUrl = TextUtils.blankToNull(purchaseChatUrl);
        if (showPurchaseButton != null) this.showPurchaseButton = showPurchaseButton;
        if (youtubeUrl != null) this.youtubeUrl = TextUtils.blankToNull(youtubeUrl);
    }

    public void updateMainImg(String mainImg) {
        if (mainImg != null) this.mainImg = mainImg;
    }

    public void clearMainImg() {
        this.mainImg = null;
    }

    public boolean isLinkedTo(UUID artistId) {
        return artworkArtistMaps.stream()
                .anyMatch(map -> map.getArtist().getId().equals(artistId));
    }

    // 작가·관리자가 직접 상태를 바꾸는 경우. 시스템이 걸어둔 자동 비공개 표시는 더 이상 유효하지 않으므로 지운다.
    public void changeStatus(ArtworkStatus status) {
        this.status = status;
        this.autoDraftedAt = null;
    }

    // 전시 필수 항목을 못 채워 시스템이 자동으로 비공개 처리하는 경우
    public void autoDraft(LocalDateTime at) {
        this.status = ArtworkStatus.DRAFT;
        this.autoDraftedAt = at;
    }

    // 항목 설정이 완화되어 시스템이 자동으로 다시 공개 처리하는 경우
    public void autoPublish() {
        this.status = ArtworkStatus.PUBLISHED;
        this.autoDraftedAt = null;
    }

    public boolean isAutoDrafted() {
        return autoDraftedAt != null;
    }

    public void hide(LocalDateTime hiddenAt) {
        this.hiddenAt = hiddenAt;
    }

    public void unhide() {
        this.hiddenAt = null;
    }

    public boolean isHidden() {
        return hiddenAt != null;
    }

    public boolean exceedsPlanLimit() {
        return planLimitExceededAt != null;
    }

    public void markPlanLimitExceeded(LocalDateTime at) {
        this.planLimitExceededAt = at;
    }

    public void clearPlanLimitExceeded() {
        this.planLimitExceededAt = null;
    }

    // 두록 개인 페이지는 작가 본인이 설정한 값(공개 여부)에만 좌우된다. 전시 상태(비공개·만료)와는 무관하다 —
    // 전시가 비공개/만료되어도 출품 작가의 두록 개인 페이지 노출은 그대로 유지된다.
    public boolean isVisibleOnDolog() {
        return status == ArtworkStatus.PUBLISHED && !exhibitionOnly;
    }

    // 전시 경유 상세 페이지는 작품 자체가 공개여도 전시가 비공개면 같이 숨는다 (출품 안 한 개인 작품은 해당 없음).
    // exhibitionOnly 여부와는 무관하다 — 전시 노출은 항상 그대로 유지된다.
    public boolean isVisibleOnExhibition() {
        return status == ArtworkStatus.PUBLISHED
                && exhibition != null && exhibition.isPublic()
                && !isHidden() && !exceedsPlanLimit()
                && (exhibitionZone == null || !exhibitionZone.isHidden());
    }

    // 전시에서만 공개 토글. 출품 안 한 개인 작품에는 의미가 없다.
    public void updateExhibitionOnly(boolean exhibitionOnly) {
        this.exhibitionOnly = exhibitionOnly;
    }

    public boolean isVisibleAnywhere() {
        return isVisibleOnDolog() || isVisibleOnExhibition();
    }

    // 공백 이름은 버린다. multipart 에서 빈 값 하나만 보내면 재료 전체 삭제가 된다.
    public void replaceMaterials(List<String> names) {
        List<String> trimmed = names.stream()
                .filter(name -> name != null && !name.isBlank())
                .map(String::trim)
                .toList();

        this.materials.clear();
        for (int i = 0; i < trimmed.size(); i++) {
            this.materials.add(ArtworkMaterial.builder()
                    .artwork(this)
                    .name(trimmed.get(i))
                    .orderIndex(i + 1)
                    .build());
        }
    }


    // 순서 정렬
    @Override
    public Integer getOrderIndex() {
        return this.orderIndex;
    }

    @Override
    public void updateOrder(Integer orderIndex) {
        this.orderIndex = orderIndex;
    }

    public void updateZone(ExhibitionZone zone) {
        this.exhibitionZone = zone;
    }

    public void submitTo(Exhibition exhibition, ExhibitionZone zone) {
        this.exhibition = exhibition;
        this.exhibitionZone = zone;
        this.submittedAt = LocalDateTime.now();
    }

    public void updateLocationMap(String locationMap) {
        if (locationMap != null) this.locationMap = locationMap;
    }

    public void clearLocationMap() {
        this.locationMap = null;
    }

    public void cancelExhibitionSubmission() {
        if (this.exhibitionOnly) {
            this.status = ArtworkStatus.DRAFT;
        }
        this.exhibition = null;
        this.exhibitionZone = null;
        this.submittedAt = null;
        this.orderIndex = null;
        this.locationMap = null;
        this.hiddenAt = null;
        this.planLimitExceededAt = null;
        this.exhibitionOnly = false;
        this.artworkArtistMaps.forEach(map -> map.linkProfile(null));
    }

    // 관리자가 전시를 통째로 삭제하는 경우. 작가 의사와 무관하게 발생하므로,
    // 출품 취소(cancelExhibitionSubmission)와 달리 공개 유지가 아니라 안전하게 비공개(DRAFT)로 내린다.
    public void removeFromDeletedExhibition() {
        cancelExhibitionSubmission();
        changeStatus(ArtworkStatus.DRAFT);
    }

    public void markDeleted(java.time.LocalDateTime at) {
        if (deletedAt == null) deletedAt = at;
    }
}
