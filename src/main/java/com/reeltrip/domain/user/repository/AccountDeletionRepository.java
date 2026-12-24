package com.reeltrip.domain.user.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 회원 탈퇴 때 그 회원의 데이터를 지워요 (12-21 STO-06). 외래 키에 CASCADE가 없어서(docs/schema.sql) 자식부터 순서대로 지워요.
 * 휴지통 카드도 지워야 해서 JPA(@SQLRestriction "deleted_at IS NULL") 대신 SQL로 지워요. 테이블·조건은 코드에 고정해요.
 */
@Repository
public class AccountDeletionRepository {

    // 내 계획, 내 카드(휴지통 포함), 지울 노드(내 계획의 노드 + 남의 계획에서 내 카드를 쓴 노드)
    private static final String MY_PLANS = "SELECT plan_id FROM plan WHERE user_id = ?";
    private static final String MY_PLACES = "SELECT place_id FROM place WHERE user_id = ?";
    private static final String DOOMED_NODES = "SELECT plan_node_id FROM plan_node WHERE plan_id IN (" + MY_PLANS
            + ") OR place_id IN (" + MY_PLACES + ")";

    private final JdbcTemplate jdbc;

    public AccountDeletionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** email은 FK가 없는 인증번호·재설정 요청을 지울 때 써요 */
    public void deleteAllOf(Long userId, String email) {
        // 1. 플랜B: 지울 노드에 달린 것(남의 계획 노드가 내 카드를 쓰고 그 플랜B가 남의 카드인 경우 포함) + 내 카드를 가리키는 것
        jdbc.update("DELETE FROM plan_alternative WHERE plan_node_id IN (SELECT n.plan_node_id FROM (" + DOOMED_NODES
                + ") n) OR place_id IN (" + MY_PLACES + ")", userId, userId, userId);
        // 2~3. 노드·숙소: 내 계획의 것 + 남의 계획에서 내 카드를 쓴 것
        jdbc.update("DELETE FROM plan_node WHERE plan_id IN (" + MY_PLANS + ") OR place_id IN (" + MY_PLACES + ")",
                userId, userId);
        jdbc.update("DELETE FROM plan_stay WHERE plan_id IN (" + MY_PLANS + ") OR place_id IN (" + MY_PLACES + ")",
                userId, userId);
        // 4~7. 내 계획과 그 일자·구역·멤버, 내가 멤버였던 남의 계획의 내 멤버 행
        jdbc.update("DELETE FROM plan_day_area WHERE plan_day_id IN (SELECT plan_day_id FROM plan_day WHERE plan_id IN ("
                + MY_PLANS + "))", userId);
        jdbc.update("DELETE FROM plan_member WHERE plan_id IN (" + MY_PLANS + ") OR user_id = ?", userId, userId);
        jdbc.update("DELETE FROM plan_day WHERE plan_id IN (" + MY_PLANS + ")", userId);
        jdbc.update("DELETE FROM plan WHERE user_id = ?", userId);
        // 8~10. 카드. 다른 회원 카드가 내 분석 링크를 가리키는 일은 정상 흐름에 없지만, 있으면 연결만 끊어요
        jdbc.update("DELETE FROM place_key_point WHERE place_id IN (" + MY_PLACES + ")", userId);
        jdbc.update("UPDATE place SET source_link_id = NULL WHERE user_id <> ? AND source_link_id IN ("
                + "SELECT l.source_link_id FROM source_link l JOIN source s ON s.source_id = l.source_id WHERE s.user_id = ?)",
                userId, userId);
        jdbc.update("DELETE FROM place WHERE user_id = ?", userId);
        // 11~12. 분석 기록
        jdbc.update("DELETE FROM source_link WHERE source_id IN (SELECT source_id FROM source WHERE user_id = ?)", userId);
        jdbc.update("DELETE FROM source WHERE user_id = ?", userId);
        // 13~14. 로그인·인증 기록과 문의
        jdbc.update("DELETE FROM refresh_token WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM password_reset_token WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM inquiry WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM email_code WHERE email = ?", email);
        jdbc.update("DELETE FROM password_reset_request WHERE email = ?", email);
        // 15. 회원
        jdbc.update("DELETE FROM `user` WHERE user_id = ?", userId);
    }
}
