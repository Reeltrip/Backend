package com.reeltrip.domain.source.service;

import java.net.URI;

import org.springframework.stereotype.Component;

import com.reeltrip.domain.source.entity.Platform;
import com.reeltrip.global.exception.BusinessException;
import com.reeltrip.global.exception.ErrorCode;

/** 접수에 필요한 형식·플랫폼만 판별해요. DNS 조회나 외부 요청은 하지 않아요. */
@Component
public class SourceUrlParser {

    public ParsedUrl parse(String url) {
        try {
            if (url == null || url.isBlank() || url.length() > 2048) {
                throw new IllegalArgumentException();
            }
            URI uri = URI.create(url);
            String scheme = uri.getScheme();
            if (!("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))
                    || uri.getHost() == null || uri.getRawUserInfo() != null
                    || uri.getPort() == 0 || uri.getPort() > 65535) {
                throw new IllegalArgumentException();
            }
            return new ParsedUrl(url, Platform.fromHost(uri.getHost()));
        } catch (IllegalArgumentException error) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }

    public record ParsedUrl(String url, Platform platform) { }
}
