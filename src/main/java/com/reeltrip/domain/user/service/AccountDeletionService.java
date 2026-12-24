package com.reeltrip.domain.user.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.reeltrip.domain.user.entity.User;
import com.reeltrip.domain.user.repository.AccountDeletionRepository;
import com.reeltrip.domain.user.repository.UserRepository;
import com.reeltrip.global.exception.BusinessException;
import com.reeltrip.global.exception.ErrorCode;

import jakarta.persistence.EntityManager;

/**
 * DELETE /users/me 회원 탈퇴 (12-21 STO-06). 보관함 카드(휴지통 포함)·내 계획·분석 기록·계정·로그인 기록·문의를 한 번에 지워요.
 * 내 계획이 지워지니 내가 공유한 링크도 같이 꺼져요. 내 카드가 남의 계획(함께 편집, 복제)에 쓰였으면 그 노드·플랜B·숙소도 빠져요
 * (카드 삭제 decisions #9와 같은 규칙, FE 팝업 "함께하는 계획에서도 빠져요"). 올린 사진(Cloud Storage)은 이번에 지우지 않아요.
 */
@Service
public class AccountDeletionService {

    private final UserRepository users;
    private final AccountDeletionRepository deletion;
    private final EntityManager em;

    public AccountDeletionService(UserRepository users, AccountDeletionRepository deletion, EntityManager em) {
        this.users = users;
        this.deletion = deletion;
        this.em = em;
    }

    @Transactional
    public void withdraw(Long userId) {
        // 회원 행을 먼저 잠가 로그인·재발급·접수처럼 같은 회원을 잠그는 요청과 줄 세워요(회원 → 토큰 순서는 로그인과 같음).
        User user = users.findByIdForUpdate(userId).orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
        String email = user.getEmail();
        // SQL로 지운 행을 JPA가 다시 쓰지 않게 먼저 비워요.
        em.flush();
        em.clear();
        deletion.deleteAllOf(userId, email);
    }
}
