package com.reeltrip.support;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import com.reeltrip.domain.place.entity.Category;
import com.reeltrip.domain.place.entity.Place;
import com.reeltrip.domain.place.entity.PlaceContent;
import com.reeltrip.domain.source.entity.SourceLink;
import com.reeltrip.domain.user.entity.User;

/** 테스트에서 같이 쓰는 데이터 만들기. 팀원은 필요하면 자기 테스트 폴더에 따로 만들어 써요. */
public final class TestFixtures {

    private TestFixtures() {
    }

    /**
     * Place.create와 같고, 장소 ID가 있는 카드의 좌표는 방금 받은 것으로 적어요 (12-24 STO-05).
     * 서비스는 저장 때 받은 시각을 적어서, 엔티티를 직접 만드는 테스트도 같은 상태로 맞춰요.
     */
    public static Place place(User user, SourceLink sourceLink, PlaceContent content) {
        Place place = Place.create(user, sourceLink, content);
        if (content.hasGooglePlaceId()) {
            place.recordCoordinates(content.latitude(), content.longitude(), LocalDateTime.now());
        }
        return place;
    }

    public static User user(String email) {
        return User.create(email, "{noop}password1", "여행자", false, LocalDateTime.of(2026, 11, 1, 0, 0));
    }

    public static PlaceContent foodContent(String name, String city) {
        return new PlaceContent(Category.FOOD, name, "福岡市博多区博多駅東3-1-6",
                new BigDecimal("33.5889000"), new BigDecimal("130.4245000"), "ChIJ-test", city,
                "https://storage.googleapis.com/test.jpg", null, null, List.of("돈코츠 라멘"), "¥960~980",
                6500, "11:00-24:00", "하카타역 도보 6분", null,
                null, null, null, null, null, null, null);
    }

    public static LocalDate date(int month, int day) {
        return LocalDate.of(2026, month, day);
    }
}
