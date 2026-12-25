package com.reeltrip.domain.place.repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.reeltrip.domain.place.entity.Place;

/**
 * 좌표 30일 갱신 작업 전용 (12-24 STO-05, Maps Service Specific Terms §15.3). 휴지통 카드도 다뤄야 해서 SQL로 직접 써요.
 * refresh_token(BE 1 테이블)은 "최근 30일 안에 로그인한 회원"을 고를 때 읽기만 해요.
 */
public interface PlaceCoordinateRepository extends Repository<Place, Long> {

    /**
     * 좌표를 다시 받을 장소 카드. 휴지통 제외, 장소 ID 있음, 좌표가 없거나 refreshBefore보다 먼저 받았음, 잡힌 카드 아님.
     * 그중 최근 로그인한 회원(activeTokenCutoff 뒤에 만료되는 리프레시 토큰이 있음)의 카드와,
     * 끝난 지 30일이 안 된 계획(공유 계획 포함)의 노드·플랜B·숙소 카드만이에요. 쉬는 회원 카드는 비용 때문에 갱신하지 않아요.
     * 다른 작업자가 잠근 행은 건너뛰어요(MySQL 8.0.1+, H2도 같은 문법).
     */
    @Query(value = "select p.* from place p"
            + " where p.deleted_at is null and p.google_place_id is not null"
            + " and p.category in ('FOOD','CAFE','STAY','SIGHTSEEING','ACTIVITY','SHOPPING')"
            + " and (p.coordinates_fetched_at is null or p.coordinates_fetched_at < :refreshBefore)"
            + " and (p.coordinates_refresh_lease_until is null or p.coordinates_refresh_lease_until <= :now)"
            + " and (exists (select 1 from refresh_token t where t.user_id = p.user_id and t.expires_at >= :activeTokenCutoff)"
            + "   or exists (select 1 from plan_node n join plan pl on pl.plan_id = n.plan_id"
            + "              where n.place_id = p.place_id and pl.end_date >= :planEndCutoff)"
            + "   or exists (select 1 from plan_alternative a join plan_node n on n.plan_node_id = a.plan_node_id"
            + "              join plan pl on pl.plan_id = n.plan_id where a.place_id = p.place_id and pl.end_date >= :planEndCutoff)"
            + "   or exists (select 1 from plan_stay s join plan pl on pl.plan_id = s.plan_id"
            + "              where s.place_id = p.place_id and pl.end_date >= :planEndCutoff))"
            + " order by p.coordinates_fetched_at, p.place_id limit :limit for update skip locked", nativeQuery = true)
    List<Place> findRefreshTargetsForUpdateSkipLocked(@Param("now") LocalDateTime now,
            @Param("refreshBefore") LocalDateTime refreshBefore,
            @Param("activeTokenCutoff") LocalDateTime activeTokenCutoff,
            @Param("planEndCutoff") LocalDate planEndCutoff,
            @Param("limit") int limit);

    /** 집은 카드를 leaseUntil까지 잡아 둬요. */
    @Modifying
    @Query(value = "update place set coordinates_refresh_lease_until = :leaseUntil where place_id in (:placeIds)", nativeQuery = true)
    int lease(@Param("placeIds") Collection<Long> placeIds, @Param("leaseUntil") LocalDateTime leaseUntil);

    /** 갱신 결과를 써요. 좌표·시각·장소 ID와 다음 시도 시각을 한 번에 바꿔요. updated_at은 건드리지 않아요(사용자가 고친 시각이 아니라서). */
    @Modifying
    @Query(value = "update place set latitude = :latitude, longitude = :longitude, coordinates_fetched_at = :fetchedAt,"
            + " google_place_id = :googlePlaceId, coordinates_refresh_lease_until = :retryAfter where place_id = :placeId",
            nativeQuery = true)
    int applyRefresh(@Param("placeId") Long placeId, @Param("googlePlaceId") String googlePlaceId,
            @Param("latitude") java.math.BigDecimal latitude, @Param("longitude") java.math.BigDecimal longitude,
            @Param("fetchedAt") LocalDateTime fetchedAt, @Param("retryAfter") LocalDateTime retryAfter);

    /** 실패한 카드는 retryAfter까지 다시 집지 않아요. 좌표는 그대로 둬요(30일이 지나면 아래 삭제가 지워요). */
    @Modifying
    @Query(value = "update place set coordinates_refresh_lease_until = :retryAfter where place_id = :placeId", nativeQuery = true)
    int postpone(@Param("placeId") Long placeId, @Param("retryAfter") LocalDateTime retryAfter);

    /**
     * cutoff보다 먼저 받은 Google 좌표를 지워요(휴지통 카드 포함). 장소 ID는 남아서 갱신 작업이 다시 받을 수 있어요.
     * 받은 시각이 없는 좌표(장소 ID 없는 사용자 입력)는 지우지 않아요.
     */
    @Modifying
    @Query(value = "update place set latitude = null, longitude = null, coordinates_fetched_at = null"
            + " where coordinates_fetched_at < :cutoff", nativeQuery = true)
    int purgeExpired(@Param("cutoff") LocalDateTime cutoff);

    /**
     * 상세에서 Google이 낡은 ID(404)라고 하면 다음 갱신 작업이 이름+도시로 다시 찾게 받은 시각을 staleAt으로 당겨요.
     * staleAt은 30일보다 짧아서 그 사이 좌표는 그대로 써요.
     */
    @Modifying
    @Query(value = "update place set coordinates_fetched_at = :staleAt, coordinates_refresh_lease_until = null"
            + " where place_id = :placeId and coordinates_fetched_at > :staleAt", nativeQuery = true)
    int markForRefresh(@Param("placeId") Long placeId, @Param("staleAt") LocalDateTime staleAt);
}
