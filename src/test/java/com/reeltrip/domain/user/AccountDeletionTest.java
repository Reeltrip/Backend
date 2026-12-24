package com.reeltrip.domain.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.reeltrip.domain.place.entity.Category;
import com.reeltrip.domain.place.entity.Place;
import com.reeltrip.domain.plan.PlanEditFixtures;
import com.reeltrip.domain.plan.entity.Plan;
import com.reeltrip.domain.plan.entity.PlanNode;
import com.reeltrip.domain.plan.entity.PlanRole;
import com.reeltrip.domain.source.entity.Platform;
import com.reeltrip.domain.source.entity.Source;
import com.reeltrip.domain.source.entity.SourceLink;
import com.reeltrip.domain.user.entity.User;
import com.reeltrip.global.security.JwtProvider;
import com.reeltrip.support.TestFixtures;

import jakarta.persistence.EntityManager;

/** DELETE /users/me 회원 탈퇴 (12-21 STO-06). 외래 키 순서대로 지워지는지와 다른 회원 데이터가 남는지 확인해요. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AccountDeletionTest {

    @Autowired MockMvc mockMvc;
    @Autowired JwtProvider jwtProvider;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;

    User me;
    User friend;
    Long myPlanId;
    Long friendPlanId;
    Long friendCardInFriendPlan;
    Long friendAlternativeCard;

    @BeforeEach
    void setUp() {
        me = persist(TestFixtures.user("leaving@test.com"));
        friend = persist(TestFixtures.user("staying@test.com"));

        // 내 카드: 장소, 숙소, 휴지통 카드, 분석 링크에서 나온 카드
        Place myFood = persist(PlanEditFixtures.place(me, Category.FOOD, "내 라멘"));
        Place myStay = persist(PlanEditFixtures.place(me, Category.STAY, "내 숙소"));
        Place myTrashed = persist(PlanEditFixtures.place(me, Category.CAFE, "휴지통 카페"));
        myTrashed.moveToTrash(LocalDateTime.now());
        Source source = persist(Source.create(me));
        SourceLink link = persist(SourceLink.create(source, "https://youtu.be/abcDEF12345", Platform.YOUTUBE));
        persist(com.reeltrip.support.TestFixtures.place(me, link, TestFixtures.foodContent("분석 카드", "후쿠오카")));

        // 친구 카드
        Place friendFood = persist(PlanEditFixtures.place(friend, Category.FOOD, "친구 우동"));
        Place friendCafe = persist(PlanEditFixtures.place(friend, Category.CAFE, "친구 카페"));
        Place friendInMyPlan = persist(PlanEditFixtures.place(friend, Category.SIGHTSEEING, "친구가 넣은 곳"));

        // 내 계획: 공유 중, 친구가 함께 편집. 내 카드 노드 + 친구 카드 노드(플랜B 내 카드), 숙소, 구역
        Plan myPlan = PlanEditFixtures.plan(me, 1);
        myPlan.addMember(friend, PlanRole.EDITOR);
        persist(myPlan);
        myPlan.getDays().getFirst().addNode(myFood, 0);
        PlanNode friendNode = myPlan.getDays().getFirst().addNode(friendInMyPlan, 1);
        myPlan.getDays().getFirst().addArea("나카스", new BigDecimal("33.59"), new BigDecimal("130.40"));
        myPlan.addStay(myStay);
        em.flush();
        friendNode.addAlternative(myFood);

        // 친구 계획: 내 카드를 쓴 노드(플랜B는 친구 카드) + 친구 카드 노드(플랜B는 내 카드)
        Plan friendPlan = persist(PlanEditFixtures.plan(friend, 1));
        PlanNode usesMyCard = friendPlan.getDays().getFirst().addNode(myFood, 0);
        PlanNode friendOwn = friendPlan.getDays().getFirst().addNode(friendFood, 1);
        friendPlan.addStay(myStay);
        em.flush();
        usesMyCard.addAlternative(friendCafe);
        friendOwn.addAlternative(myFood);
        em.flush();

        // 로그인·인증 기록과 문의
        LocalDateTime now = LocalDateTime.now();
        jdbc.update("INSERT INTO refresh_token (user_id, token, expires_at, created_at) VALUES (?, 'hash-1', ?, ?)",
                me.getUserId(), now.plusDays(14), now);
        jdbc.update("INSERT INTO password_reset_token (user_id, token, expires_at, created_at) VALUES (?, 'hash-2', ?, ?)",
                me.getUserId(), now.plusMinutes(30), now);
        jdbc.update("INSERT INTO inquiry (user_id, type, content, wants_reply_notification, created_at)"
                + " VALUES (?, 'OTHER', '문의', false, ?)", me.getUserId(), now);
        jdbc.update("INSERT INTO email_code (email, code, expires_at, is_verified, attempt_count, created_at)"
                + " VALUES ('leaving@test.com', '123456', ?, true, 0, ?)", now.plusMinutes(5), now);
        jdbc.update("INSERT INTO password_reset_request (email, status, attempts, requested_at)"
                + " VALUES ('leaving@test.com', 'DONE', 1, ?)", now);

        // 공유를 켜는 엔티티 메서드는 공유 브랜치에서 바뀌어서 SQL로 켜요.
        jdbc.update("UPDATE plan SET share_type = 'EDIT' WHERE plan_id = ?", myPlan.getPlanId());
        myPlanId = myPlan.getPlanId();
        friendPlanId = friendPlan.getPlanId();
        friendCardInFriendPlan = friendFood.getPlaceId();
        friendAlternativeCard = friendCafe.getPlaceId();
        em.clear();
    }

    @Test
    @DisplayName("탈퇴하면 내 카드(휴지통 포함)·계획·분석 기록·계정·로그인 기록이 모두 지워지고 204다.")
    void withdraw_deletesEverythingOfMine() throws Exception {
        // when
        mockMvc.perform(delete("/users/me").header("Authorization", bearer(me))).andExpect(status().isNoContent());
        em.flush();
        em.clear();
        // then
        Long id = me.getUserId();
        assertThat(count("SELECT COUNT(*) FROM `user` WHERE user_id = ?", id)).isZero();
        assertThat(count("SELECT COUNT(*) FROM place WHERE user_id = ?", id)).isZero();
        assertThat(count("SELECT COUNT(*) FROM plan WHERE user_id = ?", id)).isZero();
        assertThat(count("SELECT COUNT(*) FROM plan_day WHERE plan_id = ?", myPlanId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM plan_member WHERE user_id = ? OR plan_id = ?", id, myPlanId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM source WHERE user_id = ?", id)).isZero();
        assertThat(count("SELECT COUNT(*) FROM refresh_token WHERE user_id = ?", id)).isZero();
        assertThat(count("SELECT COUNT(*) FROM password_reset_token WHERE user_id = ?", id)).isZero();
        assertThat(count("SELECT COUNT(*) FROM inquiry WHERE user_id = ?", id)).isZero();
        assertThat(count("SELECT COUNT(*) FROM email_code WHERE email = 'leaving@test.com'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM password_reset_request WHERE email = 'leaving@test.com'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM place_key_point k WHERE NOT EXISTS "
                + "(SELECT 1 FROM place p WHERE p.place_id = k.place_id)")).isZero();
        // 같은 토큰으로 다시 부르면 회원이 없어 401
        mockMvc.perform(get("/users/me").header("Authorization", bearer(me)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("친구 계획은 남고, 내 카드를 쓴 노드와 그 노드의 플랜B(친구 카드)·내 카드를 쓴 플랜B·숙소만 빠진다. 친구 카드는 그대로다.")
    void withdraw_keepsFriendsPlanWithoutMyCards() throws Exception {
        // when
        mockMvc.perform(delete("/users/me").header("Authorization", bearer(me))).andExpect(status().isNoContent());
        em.flush();
        em.clear();
        // then
        assertThat(count("SELECT COUNT(*) FROM plan WHERE plan_id = ?", friendPlanId)).isOne();
        assertThat(jdbc.queryForList("SELECT place_id FROM plan_node WHERE plan_id = ?", Long.class, friendPlanId))
                .containsExactly(friendCardInFriendPlan);
        assertThat(count("SELECT COUNT(*) FROM plan_alternative a JOIN plan_node n ON n.plan_node_id = a.plan_node_id"
                + " WHERE n.plan_id = ?", friendPlanId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM plan_stay WHERE plan_id = ?", friendPlanId)).isZero();
        assertThat(count("SELECT COUNT(*) FROM place WHERE user_id = ?", friend.getUserId())).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM place WHERE place_id = ?", friendAlternativeCard)).isOne();
        mockMvc.perform(get("/plans/{planId}", friendPlanId).header("Authorization", bearer(friend)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days[0].nodes.length()").value(1));
        // 내가 공유한 계획은 사라져서 링크도 열리지 않아요
        mockMvc.perform(get("/plans/{planId}", myPlanId)).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("로그인하지 않으면 탈퇴할 수 없다.")
    void withdraw_anonymous_unauthorized() throws Exception {
        mockMvc.perform(delete("/users/me")).andExpect(status().isUnauthorized());
        assertThat(count("SELECT COUNT(*) FROM `user` WHERE user_id = ?", me.getUserId())).isOne();
    }

    private <T> T persist(T entity) {
        em.persist(entity);
        em.flush();
        return entity;
    }

    private long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private String bearer(User user) {
        return "Bearer " + jwtProvider.createAccessToken(user.getUserId());
    }
}
