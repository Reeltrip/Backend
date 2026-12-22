package com.reeltrip.infra.fetcher;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * videos.list 제목·설명란·태그 → Gemini에 같이 넘길 글. 확실한 것(URL·이메일·멘션)만 지우고
 * 광고·협찬 판단은 프롬프트에 맡겨요. 키워드로 줄을 지우면 "협찬받은 ○○식당" 같은 진짜 장소도 사라져서요.
 * 챕터 시각(0:42 이치란 라멘)과 해시태그는 장소 단서라 남겨요.
 */
public final class YoutubeMetadataText {

    static final int MAX_TITLE_LENGTH = 100;
    static final int MAX_DESCRIPTION_LENGTH = 2_000;
    static final int MAX_TAGS_LENGTH = 300;

    private static final Pattern URL = Pattern.compile("(?i)\\b(?:https?://|www\\.)\\S+");
    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+");
    private static final Pattern MENTION = Pattern.compile("(?<![\\w@])@[\\w.]+");
    private static final Pattern SPACES = Pattern.compile("[\\t\\x0B\\f\\r ]+");
    private static final Pattern BLANK_LINES = Pattern.compile("\\n{3,}");

    private YoutubeMetadataText() {
    }

    /** 남는 내용이 없으면 null(지금처럼 영상만 넘김) */
    public static String build(YoutubeDataClient.Details details) {
        if (details == null) {
            return null;
        }
        String title = cut(clean(details.title()), MAX_TITLE_LENGTH);
        String description = cut(clean(details.description()), MAX_DESCRIPTION_LENGTH);
        String tags = cut(joinTags(details.tags()), MAX_TAGS_LENGTH);
        if (title == null && description == null && tags == null) {
            return null;
        }
        List<String> lines = new ArrayList<>();
        lines.add("제목: " + (title == null ? "" : title));
        lines.add("태그: " + (tags == null ? "" : tags));
        lines.add("설명란:");
        lines.add(description == null ? "" : description);
        return String.join("\n", lines).strip();
    }

    static String clean(String value) {
        if (value == null) {
            return null;
        }
        String text = URL.matcher(value).replaceAll("");
        text = EMAIL.matcher(text).replaceAll("");
        text = MENTION.matcher(text).replaceAll("");
        List<String> lines = new ArrayList<>();
        for (String line : text.split("\n", -1)) {
            lines.add(SPACES.matcher(line).replaceAll(" ").strip());
        }
        text = BLANK_LINES.matcher(String.join("\n", lines)).replaceAll("\n\n").strip();
        return text.isEmpty() ? null : text;
    }

    private static String joinTags(List<String> tags) {
        if (tags == null || tags.isEmpty()) {
            return null;
        }
        List<String> cleaned = new ArrayList<>();
        for (String tag : tags) {
            String value = clean(tag);
            if (value != null) {
                cleaned.add(value.replace('\n', ' '));
            }
        }
        return cleaned.isEmpty() ? null : String.join(", ", cleaned);
    }

    private static String cut(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        return value.substring(0, max).strip();
    }
}
