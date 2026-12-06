package com.yris.core.inquiry.dto.interdomain.result;

/**
 * 접수 본문을 어떤 변형으로 읽을지 — 웹 경계가 역직렬화 직전에 묻는 값이다.
 *
 * @param visitorEmailRequired 비회원 경로에서 회신 이메일이 필수인지. 회원 경로에서는 쓰이지 않는다
 */
public record InquiryFormTypeResult(String formType, boolean visitorEmailRequired) {}
