package com.yris.admin.inquiry.dto.api.external.response;

/**
 * 제출자 표시 — 회원·비회원이 채우는 칸이 다르고, 값이 없어도 키는 남는다.
 *
 * <p>탈퇴 대기(계정 soft-delete)와 계정 파기(연결 끊김)는 모두 «회원이었다»만 남기고 나머지를 비운다. 화면이 그 구분을 요구하지 않고, 남겨 두면 파기 뒤에도
 * 이름·주소가 어드민 화면에 계속 보인다.
 *
 * @param type {@code member}·{@code visitor}
 * @param emailStatus 비회원만 값이 있다 — {@code present}·{@code purged}·{@code not-provided}
 */
public record InquirySubmitterResponse(
    String type,
    String uid,
    String name,
    String email,
    Boolean emailVerified,
    String emailStatus) {}
