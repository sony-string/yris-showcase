package com.yris.admin.inquiry.dto.interdomain.command;

/**
 * 상태 전환 입력.
 *
 * @param status 요청 상태 원문 — 어휘 판정은 service 가 한다
 * @param note 종결 메모. 종결이 아닌 전환에 실리면 400 이다
 * @param actorName 수행자 — 세션에서만 온다. 본문으로 받으면 누구든 남의 이름으로 담당자가 된다
 */
public record ChangeInquiryStatusCommand(
    long inquiryId, String status, String note, String actorName) {}
