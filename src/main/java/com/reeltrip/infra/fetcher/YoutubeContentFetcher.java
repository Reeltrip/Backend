package com.reeltrip.infra.fetcher;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.reeltrip.domain.source.entity.Platform;
import com.reeltrip.global.exception.BusinessException;
import com.reeltrip.global.exception.ErrorCode;

@Component
public class YoutubeContentFetcher implements ContentFetcher {

    private final SourceUrlClassifier urls;
    private final YoutubeOembedClient metadata;
    private final YoutubeDataClient details;

    @Autowired
    public YoutubeContentFetcher(SourceUrlClassifier urls, YoutubeOembedClient metadata, YoutubeDataClient details) {
        this.urls = urls;
        this.metadata = metadata;
        this.details = details;
    }

    @Override
    public Platform platform() {
        return Platform.YOUTUBE;
    }

    @Override
    public FetchedContent fetch(String url) {
        if (urls.classify(url) != Platform.YOUTUBE) {
            throw SourceUrlClassifier.failed();
        }
        String id = YoutubeVideoId.parse(url);
        // 제목·설명란 조회(최대 3초)를 oEmbed와 동시에 시작해 지연을 늘리지 않아요.
        CompletableFuture<Optional<YoutubeDataClient.Details>> pending = details.fetch(id);
        String thumbnail;
        try {
            thumbnail = metadata.fetch(id).map(YoutubeOembedClient.Metadata::thumbnailUrl).orElse(null);
        } catch (RuntimeException e) {
            // 비공개·삭제 영상은 oEmbed가 실패로 판정해요. 제목·설명란 결과는 기다리지 않아요.
            pending.cancel(true);
            throw e;
        }
        var found = await(pending);
        if (found.map(YoutubeDataClient.Details::isUnlisted).orElse(false)) {
            // Gemini는 공개 영상만 읽어요. 부르기 전에 막고 이유를 알려줘요(12-21 COL-03). 키가 없으면 판정하지 않아요.
            throw new BusinessException(ErrorCode.SOURCE_UNLISTED);
        }
        // 자막은 뽑지 않아요. Gemini가 영상 자체를 읽고, 제목·설명란은 장소 이름 단서로만 같이 넘겨요.
        return new FetchedContent(Platform.YOUTUBE, url, found.map(YoutubeMetadataText::build).orElse(null), thumbnail,
                found.map(YoutubeDataClient.Details::durationSec).orElse(null));
    }

    private static Optional<YoutubeDataClient.Details> await(CompletableFuture<Optional<YoutubeDataClient.Details>> pending) {
        try {
            return pending.get();
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw SourceUrlClassifier.failed();
        } catch (ExecutionException | RuntimeException e) {
            return Optional.empty();
        }
    }
}
