package com.yris.core.inquiry.dto.interdomain.query;

/**
 * 카테고리 목록 조회 입력.
 *
 * @param visitorPath 비회원 경로 여부 — 회원 전용 창구를 목록에서 뺄지를 가른다. 오늘 시드에는 회원 전용 창구가 없어 두 경로가 같은 여섯을 보지만, 목록의
 *     내용이 경로에 달렸다는 사실 자체는 여기서 계약으로 굳힌다
 */
public record InquiryCategoryListQuery(String lang, boolean visitorPath) {}
