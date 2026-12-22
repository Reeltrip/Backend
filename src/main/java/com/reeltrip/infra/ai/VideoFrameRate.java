package com.reeltrip.infra.ai;

/**
 * 유튜브 영상을 Gemini가 초당 몇 장으로 볼지. 짧은 영상은 기본 1장, 기준보다 긴 영상만 줄여 토큰을 아껴요.
 * 길이를 모르면(YOUTUBE_API_KEY 없음·조회 실패) 짧은 영상 값을 써요. Gemini 허용 범위는 0 초과 24 이하예요.
 */
public record VideoFrameRate(double shortVideoFps, double longVideoFps, int longVideoMinSec) {

    /** Gemini 기본값. 이 값이면 요청에 fps를 넣지 않아 지금 요청과 똑같아요. */
    static final double GEMINI_DEFAULT_FPS = 1.0;
    static final VideoFrameRate DEFAULT = new VideoFrameRate(1.0, 0.5, 180);

    public VideoFrameRate {
        if (!isAllowed(shortVideoFps) || !isAllowed(longVideoFps)) {
            throw new IllegalArgumentException("영상 fps는 0 초과 24 이하여야 해요.");
        }
        if (longVideoMinSec <= 0) {
            throw new IllegalArgumentException("긴 영상 기준 길이는 1초 이상이어야 해요.");
        }
    }

    public double fpsFor(Integer durationSec) {
        return durationSec != null && durationSec > longVideoMinSec ? longVideoFps : shortVideoFps;
    }

    private static boolean isAllowed(double fps) {
        return fps > 0 && fps <= 24 && !Double.isNaN(fps);
    }
}
