package com.reeltrip.domain.source.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.reeltrip.domain.place.repository.PlaceRepository;
import com.reeltrip.domain.source.dto.SourceCreateRequest;
import com.reeltrip.domain.source.dto.SourceCreateResponse;
import com.reeltrip.domain.source.dto.SourceDetailResponse;
import com.reeltrip.domain.source.dto.SourceLinkResponse;
import com.reeltrip.domain.source.entity.AnalysisStatus;
import com.reeltrip.domain.source.entity.Platform;
import com.reeltrip.domain.source.entity.Source;
import com.reeltrip.domain.source.entity.SourceLink;
import com.reeltrip.domain.source.event.SourceAnalysisRequested;
import com.reeltrip.domain.source.repository.SourceLinkRepository;
import com.reeltrip.domain.source.repository.SourceRepository;
import com.reeltrip.domain.user.entity.User;
import com.reeltrip.domain.user.repository.UserRepository;
import com.reeltrip.global.exception.BusinessException;
import com.reeltrip.global.exception.ErrorCode;
import com.reeltrip.infra.ai.PlaceDraft;

@Service
public class SourceService {

    private static final Logger log = LoggerFactory.getLogger(SourceService.class);

    private final SourceRepository sources;
    private final SourceLinkRepository links;
    private final UserRepository users;
    private final SourceUrlParser urlParser;
    private final ObjectMapper mapper;
    private final ApplicationEventPublisher events;
    private final AnalysisStateService analysis;
    private final PlaceRepository places;
    private final AnalysisDailyLimit dailyLimit;
    private final Clock clock;

    public SourceService(SourceRepository sources, SourceLinkRepository links, UserRepository users,
                         SourceUrlParser urlParser, ObjectMapper mapper, ApplicationEventPublisher events, AnalysisStateService analysis,
                         PlaceRepository places, AnalysisDailyLimit dailyLimit, Clock clock) {
        this.sources = sources;
        this.links = links;
        this.users = users;
        this.urlParser = urlParser;
        this.mapper = mapper;
        this.events = events;
        this.analysis = analysis;
        this.places = places;
        this.dailyLimit = dailyLimit;
        this.clock = clock;
    }

    /**
     * S1-2 링크 접수. 검사 순서: 형식·지원 출처(12-21 COL-02) → 중복(COL-06) → 하루 한도(COL-07) → 저장.
     * 지원하지 않는 링크가 하나라도 있으면 아무것도 저장하지 않아요(FE가 칸마다 먼저 막아요).
     * 보관함 카드나 분석 중인 링크와 같은 영상·게시물·글은 분석하지 않고 그 링크만 DUPLICATE_SOURCE로 실패시켜요.
     * 모두 중복이면 수집 내역을 만들지 않고 409예요. 같은 요청 안에서 반복된 링크는 첫 번째만 남겨요.
     */
    @Transactional
    public SourceCreateResponse createSource(Long userId, SourceCreateRequest request) {
        var parsed = request.urls().stream().map(urlParser::parse).toList();
        if (parsed.stream().anyMatch(url -> url.platform() == Platform.ETC)) {
            throw new BusinessException(ErrorCode.UNSUPPORTED_SOURCE);
        }
        // 같은 회원의 접수를 줄 세워 중복·한도 판정이 동시에 들어온 요청 사이에서 어긋나지 않게 해요.
        User user = users.findByIdForUpdate(userId).orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
        Set<String> existing = existingKeys(userId);
        Set<String> seen = new HashSet<>();
        List<IntakeLink> intake = new ArrayList<>();
        for (var url : parsed) {
            Optional<String> key = SourceDedupKey.of(url.url(), url.platform());
            if (key.isPresent() && !seen.add(key.get())) {
                continue;
            }
            intake.add(new IntakeLink(url, key.isPresent() && existing.contains(key.get())));
        }
        long fresh = intake.stream().filter(link -> !link.isDuplicate()).count();
        if (fresh == 0) {
            throw new BusinessException(ErrorCode.DUPLICATE_SOURCE);
        }
        dailyLimit.check(userId, (int) fresh);
        Source source = sources.save(Source.create(user));
        links.saveAll(intake.stream().map(link -> {
            SourceLink saved = SourceLink.create(source, link.url().url(), link.url().platform());
            if (link.isDuplicate()) {
                saved.markFailed(ErrorCode.DUPLICATE_SOURCE);
            }
            return saved;
        }).toList());
        // 분석 리스너는 커밋된 source_link를 읽도록 AFTER_COMMIT에서 연결해요(#23).
        events.publishEvent(new SourceAnalysisRequested(source.getSourceId()));
        return new SourceCreateResponse(source.getSourceId(), AnalysisStatus.PENDING);
    }

    /** 보관함 카드(휴지통 제외)와 아직 분석 중인 링크의 중복 판정 키 */
    private Set<String> existingKeys(Long userId) {
        Set<String> keys = new HashSet<>();
        var urls = new ArrayList<>(places.findSourceUrlsByUserId(userId));
        urls.addAll(links.findUrlsByUserIdAndStatusIn(userId, List.of(AnalysisStatus.PENDING, AnalysisStatus.ANALYZING)));
        for (String url : urls) {
            SourceDedupKey.of(url, platformOf(url)).ifPresent(keys::add);
        }
        return keys;
    }

    /** 카드에 저장된 주소는 형식이 틀릴 수도 있어서(직접 추가 카드) 예외 대신 ETC로 봐요 */
    private Platform platformOf(String url) {
        try {
            return urlParser.parse(url).platform();
        } catch (BusinessException e) {
            return Platform.ETC;
        }
    }

    private record IntakeLink(SourceUrlParser.ParsedUrl url, boolean isDuplicate) { }

    @Transactional
    public SourceDetailResponse getSource(Long userId, Long sourceId) {
        analysis.recover(sourceId,userId);
        Source source = sources.findBySourceIdAndUser_UserId(sourceId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.SOURCE_NOT_FOUND));
        var responses = links.findAllBySource_SourceIdOrderBySourceLinkIdAsc(sourceId).stream()
                .map(this::toLinkResponse).toList();
        return new SourceDetailResponse(source.getSourceId(), source.getTitle(), source.getStatus(), responses);
    }

    private SourceLinkResponse toLinkResponse(SourceLink link) {
        if (link.getStatus() == AnalysisStatus.FAILED) {
            return new SourceLinkResponse(link.getSourceLinkId(), link.getUrl(), link.getStatus(), List.of(),
                    link.getFailCode(), link.getFailMessage());
        }
        List<PlaceDraft> drafts = link.getStatus() == AnalysisStatus.DONE ? readDrafts(link) : List.of();
        return new SourceLinkResponse(link.getSourceLinkId(), link.getUrl(), link.getStatus(), drafts, null, null);
    }

    private List<PlaceDraft> readDrafts(SourceLink link) {
        try {
            List<PlaceDraft> drafts = mapper.readValue(link.getDraftJson(), new TypeReference<List<PlaceDraft>>() { });
            if (drafts == null || drafts.stream().anyMatch(java.util.Objects::isNull)) {
                throw new IllegalArgumentException();
            }
            // 초안의 좌표는 분석이 끝날 때 Google에서 받은 값이라 30일이 지나면 내려주지 않아요 (12-24 STO-05)
            LocalDateTime analyzedAt = link.getUpdatedAt();
            boolean isExpired = analyzedAt == null
                    || analyzedAt.isBefore(com.reeltrip.domain.place.entity.Place.coordinateCutoff(LocalDateTime.now(clock)));
            return drafts.stream().map(draft -> new PlaceDraft(
                    link.getSourceLinkId(), draft.category(), draft.name(), draft.address(),
                    isExpired ? null : draft.latitude(), isExpired ? null : draft.longitude(), draft.googlePlaceId(), draft.city(), draft.imageUrl(), link.getUrl(),
                    draft.sourceTimestampSec(), draft.keyPoints(), draft.priceText(), draft.reviewCount(),
                    draft.openingHours(), draft.accessText(), draft.memo(), draft.subType(), draft.applicableRegion(),
                    draft.cost(), draft.benefit(), draft.method(), draft.placeText(), draft.caution())).toList();
        } catch (JsonProcessingException | IllegalArgumentException error) {
            log.error("카드 초안을 읽지 못했어요. sourceLinkId={}", link.getSourceLinkId());
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }
    }
}
