package com.reeltrip.domain.plan.service;

import java.time.LocalDateTime;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reeltrip.domain.plan.dto.ShareLinkCreateRequest;
import com.reeltrip.domain.plan.dto.ShareLinkResponse;
import com.reeltrip.domain.plan.entity.Plan;
import com.reeltrip.domain.plan.entity.PlanRole;
import com.reeltrip.domain.plan.entity.ShareType;
import com.reeltrip.domain.plan.repository.PlanMemberRepository;

/** 공유 링크 발급 (S4-8). 권한 확인은 PlanAccessService. 소유: plan-edit 팀원 */
@Service
public class PlanShareService {

    private final PlanAccessService planAccessService;
    private final PlanMemberRepository planMemberRepository;
    private final String shareBaseUrl;

    public PlanShareService(PlanAccessService planAccessService, PlanMemberRepository planMemberRepository,
                            @Value("${app.share.base-url}") String shareBaseUrl) {
        this.planAccessService = planAccessService;
        this.planMemberRepository = planMemberRepository;
        this.shareBaseUrl = shareBaseUrl.endsWith("/")
                ? shareBaseUrl.substring(0, shareBaseUrl.length() - 1)
                : shareBaseUrl;
    }

    /**
     * 공유를 켜거나 종류를 바꿔요(OWNER만). 공유 주소는 계획마다 하나라 종류만 바뀌어요.
     * 이미 멤버가 된 사람의 역할도 바로 바뀌어요(12-21 SHR-01). 껐던 공유를 다시 켜면 같은 주소가 다시 열려요.
     */
    @Transactional
    public ShareLinkResponse createShareLink(Long planId, Long userId, ShareLinkCreateRequest request) {
        Plan plan = planAccessService.getOwnedPlan(planId, userId).plan();
        plan.share(request.shareType());
        // 멤버는 공유 링크로만 들어오므로(decisions #7) OWNER가 아니면 모두 공유 종류를 따라요.
        // 링크로 들어올 때 INSERT IGNORE로 넣은 행까지 빠짐없이 바꾸려고 DB에서 한 번에 바꿔요.
        planMemberRepository.updateGuestRoles(planId, request.shareType() == ShareType.EDIT ? PlanRole.EDITOR : PlanRole.VIEWER);
        return new ShareLinkResponse(shareBaseUrl + "/plan/" + plan.getPlanId(), plan.getShareType());
    }

    /** DELETE /plans/{planId}/share-links (12-21 SHR-02). OWNER만. 이미 꺼져 있어도 성공이에요. */
    @Transactional
    public void stopSharing(Long planId, Long userId) {
        Plan plan = planAccessService.getOwnedPlan(planId, userId).plan();
        if (plan.isShared()) {
            plan.stopSharing(LocalDateTime.now());
            // 함께하던 사람도 바로 못 보게 멤버에서 빼요. 다시 켜면 링크로 다시 들어와요.
            planMemberRepository.deleteGuests(planId);
        }
    }
}
