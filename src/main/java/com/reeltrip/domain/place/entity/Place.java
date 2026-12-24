package com.reeltrip.domain.place.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.hibernate.annotations.SQLRestriction;

import com.reeltrip.domain.source.entity.SourceLink;
import com.reeltrip.domain.user.entity.User;
import com.reeltrip.global.common.BaseTimeEntity;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;

/**
 * 요약카드 (ERD place). 장소 6종과 교통·팁을 한 테이블에 담아요. 교통·팁 전용 컬럼은 장소 카드에서 null.
 * 지운 카드는 deleted_at을 채워 휴지통에 둬요(#58). JPA 조회는 모두 휴지통 카드를 빼고 봐요.
 * 휴지통 목록·복구·완전 삭제만 PlaceTrashRepository의 SQL로 직접 다뤄요.
 */
@Entity
@SQLRestriction("deleted_at IS NULL")
@Table(name = "place", indexes = {
        @Index(name = "idx_place_user_category", columnList = "user_id, category"),
        @Index(name = "idx_place_user_city", columnList = "user_id, city"),
        @Index(name = "idx_place_coordinates_fetched", columnList = "coordinates_fetched_at")
})
public class Place extends BaseTimeEntity {

    /** Google 좌표를 둘 수 있는 날 수 (Maps Service Specific Terms §15.3) */
    public static final int COORDINATE_TTL_DAYS = 30;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "place_id")
    private Long placeId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    /** AI가 만든 카드만 있음. 직접 추가한 카드는 null */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "source_link_id")
    private SourceLink sourceLink;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 20)
    private Category category;

    @Column(name = "name", nullable = false, length = 50)
    private String name;

    @Column(name = "address", length = 255)
    private String address;

    @Column(name = "latitude", precision = 10, scale = 7)
    private BigDecimal latitude;

    @Column(name = "longitude", precision = 10, scale = 7)
    private BigDecimal longitude;

    @Column(name = "google_place_id", length = 255)
    private String googlePlaceId;

    @Column(name = "city", length = 100)
    private String city;

    @Column(name = "image_url", length = 2048)
    private String imageUrl;

    @Column(name = "source_url", length = 2048)
    private String sourceUrl;

    @Column(name = "source_timestamp_sec")
    private Integer sourceTimestampSec;

    @Column(name = "price_text", length = 50)
    private String priceText;

    @Column(name = "review_count")
    private Integer reviewCount;

    @Column(name = "opening_hours", length = 100)
    private String openingHours;

    @Column(name = "access_text", length = 255)
    private String accessText;

    @Column(name = "memo", length = 500)
    private String memo;

    @Column(name = "sub_type", length = 30)
    private String subType;

    @Column(name = "applicable_region", length = 100)
    private String applicableRegion;

    @Column(name = "cost", length = 255)
    private String cost;

    @Column(name = "benefit", columnDefinition = "TEXT")
    private String benefit;

    @Column(name = "method", columnDefinition = "TEXT")
    private String method;

    @Column(name = "place_text", length = 255)
    private String placeText;

    @Column(name = "caution", columnDefinition = "TEXT")
    private String caution;

    /**
     * Google에서 좌표를 받은 시각 (12-24 STO-05). Places 좌표는 30일까지만 둘 수 있어서(Maps SST §15.3) 이 시각으로 만료를 판단해요.
     * null이면서 googlePlaceId가 없으면 Google 좌표가 아니라 사용자·관리자가 넣은 값이에요.
     */
    @Column(name = "coordinates_fetched_at")
    private LocalDateTime coordinatesFetchedAt;

    /** 좌표 갱신 작업이 이 카드를 잡아 둔 시각까지. 지나면 다른 작업이 다시 집어요. 실패한 카드의 다음 시도 시각으로도 써요. */
    @Column(name = "coordinates_refresh_lease_until")
    private LocalDateTime coordinatesRefreshLeaseUntil;

    /** 휴지통으로 옮긴 시각. null이면 보관함에 있는 카드 */
    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    @OneToMany(mappedBy = "place", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("orderIndex ASC")
    private List<PlaceKeyPoint> keyPoints = new ArrayList<>();

    protected Place() {
    }

    private Place(User user, SourceLink sourceLink) {
        this.user = user;
        this.sourceLink = sourceLink;
    }

    /** sourceLink는 직접 추가한 카드면 null */
    public static Place create(User user, SourceLink sourceLink, PlaceContent content) {
        Place place = new Place(user, sourceLink);
        place.update(content);
        return place;
    }

    /** 값을 통째로 바꿔요. PATCH는 서비스에서 기존 값과 합친 PlaceContent를 넘겨요. 핵심 포인트도 다시 매겨요. */
    public void update(PlaceContent content) {
        this.category = content.category();
        this.name = content.name();
        this.address = content.address();
        this.latitude = content.latitude();
        this.longitude = content.longitude();
        this.googlePlaceId = content.googlePlaceId();
        this.city = content.city();
        this.imageUrl = content.imageUrl();
        this.sourceUrl = content.sourceUrl();
        this.sourceTimestampSec = content.sourceTimestampSec();
        this.priceText = content.priceText();
        this.reviewCount = content.reviewCount();
        this.openingHours = content.openingHours();
        this.accessText = content.accessText();
        this.memo = content.memo();
        this.subType = content.subType();
        this.applicableRegion = content.applicableRegion();
        this.cost = content.cost();
        this.benefit = content.benefit();
        this.method = content.method();
        this.placeText = content.placeText();
        this.caution = content.caution();
        replaceKeyPoints(content.keyPoints());
    }

    private void replaceKeyPoints(List<String> contents) {
        this.keyPoints.clear();
        if (contents == null) {
            return;
        }
        for (int i = 0; i < contents.size(); i++) {
            this.keyPoints.add(new PlaceKeyPoint(this, contents.get(i), i));
        }
    }

    /** 지금 값을 PlaceContent로 꺼내요. PATCH에서 바뀐 필드만 덮어쓸 때 써요. */
    public PlaceContent toContent() {
        return new PlaceContent(category, name, address, latitude, longitude, googlePlaceId, city, imageUrl,
                sourceUrl, sourceTimestampSec, getKeyPointContents(), priceText, reviewCount, openingHours,
                accessText, memo, subType, applicableRegion, cost, benefit, method, placeText, caution);
    }

    /**
     * 좌표를 받은 시각과 함께 바꿔요. 받은 좌표가 없으면 시각도 비워요.
     * fetchedAt은 Google에서 좌표를 받은 시각이에요(분석 카드는 분석이 끝난 시각).
     */
    public void recordCoordinates(BigDecimal latitude, BigDecimal longitude, LocalDateTime fetchedAt) {
        this.latitude = latitude;
        this.longitude = longitude;
        this.coordinatesFetchedAt = latitude == null || longitude == null ? null : fetchedAt;
    }

    /** 장소 ID가 바뀌었을 때(갱신 결과의 id, movedPlaceId, 다시 찾은 ID) 고쳐요. 좌표는 따로 다뤄요. */
    public void replaceGooglePlaceId(String googlePlaceId) {
        this.googlePlaceId = googlePlaceId;
    }

    /**
     * now 기준으로 쓸 수 있는 좌표인지. Google 좌표는 받은 지 30일까지만 써요.
     * 받은 시각이 없는 좌표는 장소 ID가 없을 때(사용자·관리자 입력)만 써요. ID가 있으면 갱신을 기다려요.
     */
    public boolean hasFreshCoordinates(LocalDateTime now) {
        if (latitude == null || longitude == null) {
            return false;
        }
        if (coordinatesFetchedAt == null) {
            return googlePlaceId == null;
        }
        return !coordinatesFetchedAt.isBefore(coordinateCutoff(now));
    }

    /** 만료된 좌표는 null로 돌려줘요. 목록·계획·경로·AI 초안은 getLatitude() 대신 이걸 써요. */
    public BigDecimal freshLatitude(LocalDateTime now) {
        return hasFreshCoordinates(now) ? latitude : null;
    }

    public BigDecimal freshLongitude(LocalDateTime now) {
        return hasFreshCoordinates(now) ? longitude : null;
    }

    /** 이 시각보다 먼저 받은 좌표는 만료예요. */
    public static LocalDateTime coordinateCutoff(LocalDateTime now) {
        return now.minusDays(COORDINATE_TTL_DAYS);
    }

    public LocalDateTime getCoordinatesFetchedAt() {
        return coordinatesFetchedAt;
    }

    public boolean isOwnedBy(Long userId) {
        return user.getUserId().equals(userId);
    }

    public List<String> getKeyPointContents() {
        return keyPoints.stream().map(PlaceKeyPoint::getContent).toList();
    }

    public Long getPlaceId() {
        return placeId;
    }

    public User getUser() {
        return user;
    }

    public SourceLink getSourceLink() {
        return sourceLink;
    }

    public Category getCategory() {
        return category;
    }

    public String getName() {
        return name;
    }

    public String getAddress() {
        return address;
    }

    /** 저장된 값 그대로예요. 만료를 따지는 곳은 freshLatitude(now)를 써요. */
    public BigDecimal getLatitude() {
        return latitude;
    }

    public BigDecimal getLongitude() {
        return longitude;
    }

    public String getGooglePlaceId() {
        return googlePlaceId;
    }

    public String getCity() {
        return city;
    }

    public String getImageUrl() {
        return imageUrl;
    }

    public String getSourceUrl() {
        return sourceUrl;
    }

    public Integer getSourceTimestampSec() {
        return sourceTimestampSec;
    }

    public String getPriceText() {
        return priceText;
    }

    public Integer getReviewCount() {
        return reviewCount;
    }

    public String getOpeningHours() {
        return openingHours;
    }

    public String getAccessText() {
        return accessText;
    }

    public String getMemo() {
        return memo;
    }

    public String getSubType() {
        return subType;
    }

    public String getApplicableRegion() {
        return applicableRegion;
    }

    public String getCost() {
        return cost;
    }

    public String getBenefit() {
        return benefit;
    }

    public String getMethod() {
        return method;
    }

    public String getPlaceText() {
        return placeText;
    }

    public String getCaution() {
        return caution;
    }

    public List<PlaceKeyPoint> getKeyPoints() {
        return keyPoints;
    }

    /** 휴지통으로 옮겨요(#58). 계획의 노드·플랜B·숙소는 서비스가 먼저 빼요. */
    public void moveToTrash(LocalDateTime now) {
        this.deletedAt = now;
    }

    public LocalDateTime getDeletedAt() {
        return deletedAt;
    }
}
