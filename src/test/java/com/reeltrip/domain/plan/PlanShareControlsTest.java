package com.reeltrip.domain.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import com.reeltrip.domain.plan.entity.Plan;
import com.reeltrip.domain.plan.entity.PlanRole;
import com.reeltrip.domain.plan.repository.PlanMemberRepository;
import com.reeltrip.domain.plan.repository.PlanRepository;
import com.reeltrip.domain.user.entity.User;
import com.reeltrip.domain.user.repository.UserRepository;
import com.reeltrip.global.security.JwtProvider;
import com.reeltrip.support.TestFixtures;

import jakarta.persistence.EntityManager;

/** 12-21 SHR-01 권한 즉시 반영, SHR-02 공유 끄기·꺼진 링크, SHR-05 공유한 사람 닉네임 */
@SpringBootTest(properties = "app.share.base-url=https://wayvi.test/")
@AutoConfigureMockMvc
@Transactional
class PlanShareControlsTest {

    @Autowired MockMvc mockMvc;
    @Autowired JwtProvider jwtProvider;
    @Autowired UserRepository userRepository;
    @Autowired PlanRepository planRepository;
    @Autowired PlanMemberRepository planMemberRepository;
    @Autowired EntityManager em;

    User owner;
    User friend;
    Plan plan;

    @BeforeEach
    void setUp() {
        owner = userRepository.save(TestFixtures.user("controls-owner@test.com"));
        friend = userRepository.save(TestFixtures.user("controls-friend@test.com"));
        plan = planRepository.save(PlanEditFixtures.plan(owner, 1));
        em.flush();
        em.clear();
    }

    @Test
    @DisplayName("함께 편집으로 들어온 멤버는 주인이 읽기 전용으로 바꾸면 바로 고칠 수 없어 403이 되고, 다시 함께 편집으로 바꾸면 고칠 수 있다.")
    void changeShareType_appliesToExistingMembers() throws Exception {
        // given: 함께 편집 링크로 들어와 EDITOR가 된 친구
        share("EDIT").andExpect(status().isCreated());
        open(friend).andExpect(status().isOk()).andExpect(jsonPath("$.role").value("EDITOR"));
        editDay(friend).andExpect(status().isOk());
        // when: 읽기 전용으로 바꾸면
        share("READ_ONLY").andExpect(status().isCreated());
        flushClear();
        // then
        editDay(friend).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PLAN_FORBIDDEN"));
        open(friend).andExpect(jsonPath("$.role").value("VIEWER"));
        // when / then: 다시 함께 편집
        share("EDIT").andExpect(status().isCreated());
        flushClear();
        editDay(friend).andExpect(status().isOk());
    }

    @Test
    @DisplayName("공유를 끄면 비로그인·기존 멤버 모두 '공유가 꺼진 링크예요'(404)를 받고, 함께하던 멤버는 빠진다. 주인은 그대로 본다.")
    void stopSharing_disabledLinkForEveryoneButOwner() throws Exception {
        // given: 공유 중이고 친구가 멤버
        share("EDIT").andExpect(status().isCreated());
        open(friend).andExpect(status().isOk());
        // when
        mockMvc.perform(delete("/plans/{planId}/share-links", plan.getPlanId()).header("Authorization", bearer(owner)))
                .andExpect(status().isNoContent());
        flushClear();
        // then
        mockMvc.perform(get("/plans/{planId}", plan.getPlanId()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SHARE_LINK_DISABLED"))
                .andExpect(jsonPath("$.message").value("공유가 꺼진 링크예요."));
        open(friend).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SHARE_LINK_DISABLED"));
        editDay(friend).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SHARE_LINK_DISABLED"));
        assertThat(planMemberRepository.findByPlan_PlanIdAndUser_UserId(plan.getPlanId(), friend.getUserId())).isEmpty();
        open(owner).andExpect(status().isOk()).andExpect(jsonPath("$.role").value("OWNER"));
    }

    @Test
    @DisplayName("공유를 껐다가 다시 켜면 공유 끈 시각이 지워지고 같은 /plan/{planId} 링크가 다시 열린다.")
    void reshare_restoresSameLink() throws Exception {
        // given: 공유했다가 끔
        share("READ_ONLY").andExpect(status().isCreated());
        mockMvc.perform(delete("/plans/{planId}/share-links", plan.getPlanId()).header("Authorization", bearer(owner)))
                .andExpect(status().isNoContent());
        flushClear();
        assertThat(planRepository.findById(plan.getPlanId()).orElseThrow().isShareDisabled()).isTrue();
        // when
        share("READ_ONLY").andExpect(status().isCreated())
                .andExpect(jsonPath("$.shareUrl").value("https://wayvi.test/plan/" + plan.getPlanId()));
        flushClear();
        // then
        Plan reloaded = planRepository.findById(plan.getPlanId()).orElseThrow();
        assertThat(reloaded.isShareDisabled()).isFalse();
        assertThat(em.createNativeQuery("SELECT share_disabled_at FROM plan WHERE plan_id = " + plan.getPlanId())
                .getSingleResult()).isNull();
        mockMvc.perform(get("/plans/{planId}", plan.getPlanId())).andExpect(status().isOk());
    }

    @Test
    @DisplayName("한 번도 공유하지 않은 계획은 꺼진 링크가 아니라 지금처럼 PLAN_NOT_FOUND로 있다는 것도 알려주지 않는다.")
    void neverShared_planNotFound() throws Exception {
        mockMvc.perform(get("/plans/{planId}", plan.getPlanId()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PLAN_NOT_FOUND"));
    }

    @Test
    @DisplayName("공유 끄기는 주인만 할 수 있어서 함께 편집 멤버는 403이다.")
    void stopSharing_notOwner_forbidden() throws Exception {
        // given
        share("EDIT").andExpect(status().isCreated());
        open(friend).andExpect(status().isOk());
        // when / then
        mockMvc.perform(delete("/plans/{planId}/share-links", plan.getPlanId()).header("Authorization", bearer(friend)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PLAN_FORBIDDEN"));
    }

    @Test
    @DisplayName("계획 보기 응답에 계획을 공유한 사람의 회원 ID와 닉네임이 들어가고, 비로그인 공유 화면에도 나온다.")
    void planDetail_hasOwnerNickname() throws Exception {
        // given
        share("READ_ONLY").andExpect(status().isCreated());
        // when / then
        mockMvc.perform(get("/plans/{planId}", plan.getPlanId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ownerUserId").value(owner.getUserId()))
                .andExpect(jsonPath("$.ownerNickname").value(owner.getNickname()));
    }

    private ResultActions share(String shareType) throws Exception {
        return mockMvc.perform(post("/plans/{planId}/share-links", plan.getPlanId())
                .header("Authorization", bearer(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"shareType\":\"" + shareType + "\"}"));
    }

    private ResultActions open(User user) throws Exception {
        return mockMvc.perform(get("/plans/{planId}", plan.getPlanId()).header("Authorization", bearer(user)));
    }

    private ResultActions editDay(User user) throws Exception {
        return mockMvc.perform(put("/plans/{planId}/days/1", plan.getPlanId())
                .header("Authorization", bearer(user))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"nodes\":[],\"isCompleted\":false}"));
    }

    private void flushClear() {
        em.flush();
        em.clear();
    }

    private String bearer(User user) {
        return "Bearer " + jwtProvider.createAccessToken(user.getUserId());
    }
}
