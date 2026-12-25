package com.reeltrip.domain.source.service;

import java.time.LocalDateTime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.reeltrip.domain.source.repository.SourceLinkRepository;

/**
 * 카드 초안(source_link.draft_json)에 남은 Google 좌표를 분석이 끝난 지 30일 뒤에 지워요 (12-24 STO-05, Maps SST §15.3).
 * 장소 ID는 남겨요. 그 초안으로 카드를 저장하면 좌표 없이 저장되고 좌표 갱신 작업이 다시 받아요.
 * 주소·영업시간·리뷰 수는 지우지 않아요. 기존 값 비우기는 주인 결정 대기예요.
 */
@Service
public class SourceDraftCoordinateCleaner {
    private static final Logger log = LoggerFactory.getLogger(SourceDraftCoordinateCleaner.class);

    private final SourceLinkRepository links;
    private final ObjectMapper mapper;

    public SourceDraftCoordinateCleaner(SourceLinkRepository links, ObjectMapper mapper) {
        this.links = links;
        this.mapper = mapper;
    }

    /** cutoff보다 먼저 끝난 링크의 초안에서 latitude·longitude 키를 지워요. 지운 링크 수를 돌려줘요. */
    @Transactional
    public int removeExpiredCoordinates(LocalDateTime cutoff, int limit) {
        int cleaned = 0;
        for (Long id : links.findIdsWithExpiredDraftCoordinates(cutoff, limit)) {
            String json = links.findDraftJson(id).orElse(null);
            if (json == null) {
                continue;
            }
            try {
                var root = mapper.readTree(json);
                if (root == null || !root.isArray()) {
                    continue;
                }
                for (var draft : root) {
                    if (draft instanceof ObjectNode object) {
                        object.remove("latitude");
                        object.remove("longitude");
                    }
                }
                links.replaceDraftJson(id, mapper.writeValueAsString(root));
                cleaned++;
            } catch (JsonProcessingException e) {
                log.warn("카드 초안 좌표를 지우지 못했어요: sourceLinkId={}", id);
            }
        }
        return cleaned;
    }
}
