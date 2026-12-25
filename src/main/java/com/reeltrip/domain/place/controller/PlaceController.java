package com.reeltrip.domain.place.controller;

import java.util.List;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;
import com.reeltrip.domain.place.dto.PlaceCardRequest;
import com.reeltrip.domain.place.dto.PlaceCreateRequest;
import com.reeltrip.domain.place.dto.PlaceCreateResponse;
import com.reeltrip.domain.place.dto.PlaceGoogleDetailsResponse;
import com.reeltrip.domain.place.dto.PlaceListRequest;
import com.reeltrip.domain.place.dto.PlaceListResponse;
import com.reeltrip.domain.place.dto.PlaceResponse;
import com.reeltrip.domain.place.dto.PlaceSortType;
import com.reeltrip.domain.place.dto.PlaceTrashResponse;
import com.reeltrip.domain.place.dto.PlaceTrashRestoreRequest;
import com.reeltrip.domain.place.entity.Category;
import com.reeltrip.domain.place.service.PlaceGoogleDetailsService;
import com.reeltrip.domain.place.service.PlaceService;
import com.reeltrip.domain.place.service.PlaceTrashService;
import com.reeltrip.global.security.LoginUser;

import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;

/** POST/GET /places, GET/PATCH/DELETE /places/{placeId}. 소유: place 팀원 */
@RestController
public class PlaceController {

    private final PlaceService placeService;
    private final PlaceTrashService placeTrashService;
    private final PlaceGoogleDetailsService placeGoogleDetailsService;

    public PlaceController(PlaceService placeService, PlaceTrashService placeTrashService,
                           PlaceGoogleDetailsService placeGoogleDetailsService) {
        this.placeService = placeService;
        this.placeTrashService = placeTrashService;
        this.placeGoogleDetailsService = placeGoogleDetailsService;
    }

    /** S2-1 "모두 저장", S3-3 직접 추가 */
    @PostMapping("/places")
    @ResponseStatus(HttpStatus.CREATED)
    public PlaceCreateResponse createPlaces(@LoginUser Long userId, @Valid @RequestBody PlaceCreateRequest request) {
        return placeService.createPlaces(userId, request);
    }

    /** S3-1 보관함, 여행지역 선택의 구역 주변 카드 */
    @GetMapping("/places")
    public PlaceListResponse getPlaces(@LoginUser Long userId,
                                       @RequestParam(required = false) Category category,
                                       @RequestParam(required = false) Double latitude,
                                       @RequestParam(required = false) Double longitude,
                                       @RequestParam(defaultValue = "1500") int radiusM,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "20") int size,
                                       @RequestParam(defaultValue = "LATEST") PlaceSortType sortType) {
        return placeService.getPlaces(userId,
                new PlaceListRequest(category, latitude, longitude, radiusM, page, size, sortType));
    }

    /** S3-2 카드 상세 */
    @GetMapping("/places/{placeId}")
    public PlaceResponse getPlace(@LoginUser Long userId, @PathVariable Long placeId) {
        return placeService.getPlace(userId, placeId);
    }

    /**
     * S3-2 카드 보기의 Google 값(주소·영업시간·리뷰 수·가격). 저장할 수 없는 값이라 볼 때만 불러와요(12-24 STO-05).
     * 브라우저·프록시도 남기지 않게 no-store예요.
     */
    @GetMapping("/places/{placeId}/google-details")
    public ResponseEntity<PlaceGoogleDetailsResponse> getGoogleDetails(@LoginUser Long userId, @PathVariable Long placeId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(placeGoogleDetailsService.getGoogleDetails(userId, placeId));
    }

    /** S2-2·S3-2 카드 수정. 들어온 필드만 바꾸고, null로 온 필드는 비워요. */
    @PatchMapping("/places/{placeId}")
    public PlaceResponse modifyPlace(@LoginUser Long userId, @PathVariable Long placeId,
                                     // 보낸 필드만 바꾸려고 JsonNode로 받지만, 문서에는 카드 형식으로 보여줘요.
                                     @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                                             schema = @Schema(implementation = PlaceCardRequest.class)))
                                     @RequestBody JsonNode body) {
        return placeService.modifyPlace(userId, placeId, body);
    }

    /** S3-2 카드 삭제. 휴지통으로 옮겨요(#58) */
    @DeleteMapping("/places/{placeId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removePlace(@LoginUser Long userId, @PathVariable Long placeId) {
        placeService.removePlace(userId, placeId);
    }

    /** Figma 3-3 휴지통 보기 (#58) */
    @GetMapping("/places/trash")
    public PlaceTrashResponse getTrash(@LoginUser Long userId) {
        return placeTrashService.getTrash(userId);
    }

    /** Figma 3-3 휴지통 → 선택 → 복구. 보관함으로만 돌아와요 */
    @PostMapping("/places/trash/restore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void restoreFromTrash(@LoginUser Long userId, @Valid @RequestBody PlaceTrashRestoreRequest request) {
        placeTrashService.restore(userId, request.placeIds());
    }

    /** Figma 3-3 휴지통 → 선택 → 삭제. 완전히 지워요 */
    @DeleteMapping("/places/trash")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void purgeTrash(@LoginUser Long userId, @RequestParam List<Long> placeIds) {
        placeTrashService.purge(userId, placeIds);
    }
}
