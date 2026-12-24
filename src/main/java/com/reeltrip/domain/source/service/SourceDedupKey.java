package com.reeltrip.domain.source.service;

import java.io.IOException;
import java.net.URI;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.reeltrip.domain.source.entity.Platform;
import com.reeltrip.infra.fetcher.YoutubeVideoId;
import com.reeltrip.infra.fetcher.web.NaverBlogUrl;

/**
 * 같은 링크인지 볼 때 쓰는 키 (12-21 COL-06). 주소 모양(si=, igsh=, 모바일 주소)이 달라도 같은 영상·게시물·글이면 같아요.
 * 유튜브 영상 ID, 인스타 게시물 코드, 네이버 blogId/logNo. naver.me 짧은 주소처럼 따라가 봐야 아는 주소는 키가 없어요.
 * 외부 요청은 하지 않아요.
 */
final class SourceDedupKey {

    // 수집기와 같이 og:url의 /계정명/reel/코드/ 모양도 받아요. /tv/는 예전 IGTV 주소예요.
    private static final Pattern INSTAGRAM_PATH =
            Pattern.compile("(?:/[A-Za-z0-9._]{1,30})?/(?:reels?|p|tv)/([A-Za-z0-9_-]{5,64})/?");

    private SourceDedupKey() {
    }

    static Optional<String> of(String url, Platform platform) {
        if (url == null || platform == null) {
            return Optional.empty();
        }
        try {
            return switch (platform) {
                case YOUTUBE -> YoutubeVideoId.find(url).map(id -> "YOUTUBE:" + id);
                case INSTAGRAM -> instagram(URI.create(url.strip()));
                case NAVER_BLOG -> naverBlog(URI.create(url.strip()));
                case ETC -> Optional.empty();
            };
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static Optional<String> instagram(URI uri) {
        if (uri.getRawPath() == null) {
            return Optional.empty();
        }
        Matcher matcher = INSTAGRAM_PATH.matcher(uri.getRawPath());
        return matcher.matches() ? Optional.of("INSTAGRAM:" + matcher.group(1)) : Optional.empty();
    }

    private static Optional<String> naverBlog(URI uri) {
        if (uri.getHost() == null) {
            return Optional.empty();
        }
        try {
            NaverBlogUrl post = NaverBlogUrl.parse(uri);
            return Optional.of("NAVER_BLOG:" + post.blogId() + "/" + post.logNo());
        } catch (IOException e) {
            return Optional.empty();
        }
    }
}
