package com.reeltrip.domain.plan.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.reeltrip.domain.plan.entity.PlanMember;
import com.reeltrip.domain.plan.entity.PlanRole;

/** 소유: plan 팀원. PlanAccessService(리드)가 findByPlan_PlanIdAndUser_UserId를 써요. */
public interface PlanMemberRepository extends JpaRepository<PlanMember, Long> {

    Optional<PlanMember> findByPlan_PlanIdAndUser_UserId(Long planId, Long userId);

    long countByUser_UserId(Long userId);

    /** 공유 종류를 바꿀 때 링크로 들어온 멤버(OWNER 아님)의 역할을 한 번에 바꿔요 (12-21 SHR-01) */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update PlanMember m set m.role = :role where m.plan.planId = :planId"
            + " and m.role <> com.reeltrip.domain.plan.entity.PlanRole.OWNER")
    int updateGuestRoles(@Param("planId") Long planId, @Param("role") PlanRole role);

    /** 공유를 끌 때 링크로 들어온 멤버를 빼요 (12-21 SHR-02) */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from PlanMember m where m.plan.planId = :planId"
            + " and m.role <> com.reeltrip.domain.plan.entity.PlanRole.OWNER")
    int deleteGuests(@Param("planId") Long planId);

    @Query("""
            select count(m) from PlanMember m where m.user.userId=:userId and (
            exists (select n.planNodeId from PlanNode n where n.plan=m.plan and n.place.placeId=:placeId)
            or exists (select a.planAlternativeId from PlanAlternative a where a.planNode.plan=m.plan and a.place.placeId=:placeId)
            or exists (select s.planStayId from PlanStay s where s.plan=m.plan and s.place.placeId=:placeId))
            """)
    long readablePlaceReferences(@Param("userId") Long userId,@Param("placeId") Long placeId);
}
