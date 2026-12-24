package com.reeltrip.domain.source.service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.reeltrip.domain.source.entity.AnalysisStatus;
import com.reeltrip.domain.source.entity.Source;
import com.reeltrip.domain.source.entity.SourceLink;
import com.reeltrip.domain.source.repository.SourceLinkRepository;
import com.reeltrip.domain.source.repository.SourceRepository;
import com.reeltrip.global.exception.BusinessException;
import com.reeltrip.global.exception.ErrorCode;
import com.reeltrip.infra.ai.PlaceDraft;

@Service
public class AnalysisStateService {
    private static final Logger log=LoggerFactory.getLogger(AnalysisStateService.class);
    // 다시 시도할 실패는 30초 → 2분 → 10분 뒤에 다시 집어요. 시도 횟수가 더 많으면 마지막 값을 써요.
    private static final List<Duration> RETRY_DELAYS=List.of(Duration.ofSeconds(30),Duration.ofMinutes(2),Duration.ofMinutes(10));
    private final SourceRepository sources;
    private final SourceLinkRepository links;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final int maxAttempts;
    private final Duration lease;
    private final Duration maxAge;
    public AnalysisStateService(SourceRepository sources,SourceLinkRepository links,ObjectMapper mapper,Clock clock,
            @Value("${app.analysis.max-attempts:3}") int maxAttempts,@Value("${app.analysis.lease:PT2M}") Duration lease,
            @Value("${app.analysis.max-age:PT30M}") Duration maxAge) {
        if(maxAttempts<1) { throw new IllegalArgumentException("최대 시도 횟수는 1 이상이어야 해요."); }
        this.sources=sources; this.links=links; this.mapper=mapper; this.clock=clock;
        this.maxAttempts=maxAttempts; this.lease=lease; this.maxAge=maxAge;
    }

    /**
     * 짧은 트랜잭션에서 링크를 집고 임대·시도 횟수를 저장해 바로 커밋해요. 외부 호출은 이 트랜잭션 밖에서 해요.
     * 링크 행만 잠가요. 부모 source를 같이 잠그면 완료 집계(부모→링크 순서)와 순서가 반대라 교착이 생겨요.
     * READ COMMITTED라 조건에 맞지 않아 훑기만 한 행의 잠금은 바로 풀려요.
     */
    @Transactional(propagation=Propagation.REQUIRES_NEW,isolation=Isolation.READ_COMMITTED)
    public Claimed claim(int limit) {
        if(limit<1) { return new Claimed(List.of(),List.of()); }
        var now=LocalDateTime.now(clock);
        var picked=new ArrayList<>(links.findLeaseExpiredForUpdateSkipLocked(now,now.minus(SourceLink.LEGACY_LEASE),limit));
        if(picked.size()<limit) { picked.addAll(links.findReadyForUpdateSkipLocked(now,limit-picked.size())); }
        var work=new ArrayList<Work>(); var abandoned=new ArrayList<Long>();
        for(var link:picked) {
            if(isAbandoned(link,now)) { abandoned.add(link.getSourceLinkId()); continue; }
            work.add(new Work(link.getSourceLinkId(),link.getUrl(),link.startAttempt(now.plus(lease))));
        }
        return new Claimed(work,abandoned);
    }

    /** 집은 뒤 부모 요청을 분석 중으로 바꿔요. claim과 잠금 순서를 맞추려고 따로 커밋해요. */
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void markStarted(Long linkId) {
        var state=load(linkId);
        if(state!=null && state.source().getStatus()==AnalysisStatus.PENDING) { state.source().markAnalyzing(); }
    }

    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void complete(Long linkId,int attempt,List<PlaceDraft> drafts) {
        var state=loadAttempt(linkId,attempt);
        if(state==null) { return; }
        try {
            String json=mapper.writeValueAsString(drafts);
            int bytes=json.getBytes(StandardCharsets.UTF_8).length;
            if(drafts.isEmpty()) {
                // 카드 0장은 실패 이유를 따로 둬요. 경고 로그는 출처·본문 길이를 아는 SourceAnalysisRunner가 남겨요.
                state.link().markFailed(ErrorCode.AI_NO_PLACE_FOUND);
            } else if(drafts.size()>50 || bytes>60*1024) {
                log.warn("카드 초안이 너무 많아 실패로 둬요: sourceLinkId={}, cards={}, bytes={}",linkId,drafts.size(),bytes);
                state.link().markFailed(ErrorCode.AI_EXTRACTION_FAILED);
            } else { state.link().markDone(json); }
        } catch(Exception e) {
            log.warn("카드 초안을 저장할 모양으로 바꾸지 못했어요: sourceLinkId={}, type={}",linkId,e.getClass().getSimpleName());
            state.link().markFailed(ErrorCode.AI_EXTRACTION_FAILED);
        }
        aggregate(state.source(),state.links());
    }

    /** 다시 해도 결과가 같은 실패예요. 바로 확정해요. */
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public boolean fail(Long linkId,int attempt,ErrorCode code) {
        var state=loadAttempt(linkId,attempt);
        if(state==null) { return false; }
        state.link().markFailed(code);
        aggregate(state.source(),state.links());
        return true;
    }

    /** 잠깐의 실패예요. 시도가 남았으면 뒤로 미뤄 대기로 돌리고, 다 썼으면 그 이유로 확정해요. */
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public boolean retry(Long linkId,int attempt,ErrorCode code) {
        var state=loadAttempt(linkId,attempt);
        if(state==null) { return false; }
        var link=state.link();
        if(link.getAttempts()>=maxAttempts) {
            link.markFailed(code);
            aggregate(state.source(),state.links());
        } else {
            var delay=RETRY_DELAYS.get(Math.min(link.getAttempts(),RETRY_DELAYS.size())-1);
            link.returnToQueue(LocalDateTime.now(clock).plus(delay));
        }
        return true;
    }

    /** 서버 종료로 내려놓아요. 실패가 아니라서 바로 다른 작업자가 집을 수 있게 하고 시도 횟수는 그대로 둬요. */
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public boolean release(Long linkId,int attempt) {
        var state=loadAttempt(linkId,attempt);
        if(state==null) { return false; }
        state.link().returnToQueue(LocalDateTime.now(clock));
        return true;
    }

    /** 시도를 다 쓴 채 작업자가 사라졌거나 너무 오래된 링크예요. 시도 번호와 관계없이 끝내요. */
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public boolean fail(Long linkId,ErrorCode code) {
        var state=load(linkId);
        if(state==null || terminal(state.link().getStatus()) || terminal(state.source().getStatus())) { return false; }
        state.link().markFailed(code);
        aggregate(state.source(),state.links());
        return true;
    }

    /** 상세 조회 때 작업자가 더는 집지 않을 링크만 끝내요. 실패 판정은 작업자(임대·시도 횟수)가 맡아요. */
    @Transactional
    public void recover(Long sourceId,Long userId) {
        var source=sources.findOwnedForUpdate(sourceId,userId).orElseThrow(()->new BusinessException(ErrorCode.SOURCE_NOT_FOUND));
        if(terminal(source.getStatus())) { return; }
        var children=links.findAllForUpdate(sourceId);
        var now=LocalDateTime.now(clock);
        for(var link:children) {
            if(!terminal(link.getStatus()) && isAbandoned(link,now)) { link.markFailed(ErrorCode.SOURCE_ANALYSIS_TIMEOUT); }
        }
        aggregate(source,children);
    }

    private boolean isAbandoned(SourceLink link,LocalDateTime now) {
        if(link.getCreatedAt()!=null && !link.getCreatedAt().isAfter(now.minus(maxAge))) { return true; }
        return link.getStatus()==AnalysisStatus.ANALYZING && link.isLeaseExpired(now) && link.getAttempts()>=maxAttempts;
    }

    // 임대가 끝나 다른 작업자가 다시 집었으면 시도 번호가 달라요. 늦게 끝난 이전 시도는 아무것도 바꾸지 못해요.
    private Locked loadAttempt(Long linkId,int attempt) {
        var state=load(linkId);
        if(state==null || state.link().getStatus()!=AnalysisStatus.ANALYZING || state.link().getAttempts()!=attempt
                || terminal(state.source().getStatus())) { return null; }
        return state;
    }

    private Locked load(Long linkId) {
        Long parent=links.parentId(linkId).orElse(null);
        if(parent==null) { return null; }
        var source=sources.findForUpdate(parent).orElse(null);
        if(source==null) { return null; }
        // 부모→모든 링크 순서로 현재 값을 잠가 동시 완료 집계가 유실되지 않게 해요.
        var children=links.findAllForUpdate(parent);
        var link=children.stream().filter(child->child.getSourceLinkId().equals(linkId)).findFirst().orElse(null);
        return link==null?null:new Locked(source,link,children);
    }

    private void aggregate(Source source,List<SourceLink> children) {
        if(terminal(source.getStatus()) || children.isEmpty() || children.stream().anyMatch(link->!terminal(link.getStatus()))) { return; }
        String title=source.getCreatedAt().toLocalDate()+" 수집";
        var cities=new LinkedHashMap<String,Integer>();
        for(var link:children) {
            if(link.getStatus()==AnalysisStatus.DONE) {
                try {
                    for(var card:mapper.readTree(link.getDraftJson())) {
                        String city=card.path("city").asText("").strip();
                        if(!city.isEmpty()) { cities.merge(city,1,Integer::sum); }
                    }
                } catch(Exception ignored) { }
            }
        }
        String city=null; int highest=0;
        for(var entry:cities.entrySet()) { if(entry.getValue()>highest) { city=entry.getKey(); highest=entry.getValue(); } }
        if(city!=null) {
            int end=Math.min(city.length(),47);
            if(Character.isHighSurrogate(city.charAt(end-1))) { end--; }
            title=city.substring(0,end)+" 여행";
        }
        if(children.stream().anyMatch(link->link.getStatus()==AnalysisStatus.DONE)) {
            if(source.getStatus()==AnalysisStatus.PENDING) { source.markAnalyzing(); }
            source.markDone(title);
        } else { source.markFailed(title); }
    }

    private static boolean terminal(AnalysisStatus status) { return status==AnalysisStatus.DONE || status==AnalysisStatus.FAILED; }
    private record Locked(Source source,SourceLink link,List<SourceLink> links) { }
    public record Work(Long linkId,String url,int attempt) { }
    public record Claimed(List<Work> work,List<Long> abandoned) { }
}
