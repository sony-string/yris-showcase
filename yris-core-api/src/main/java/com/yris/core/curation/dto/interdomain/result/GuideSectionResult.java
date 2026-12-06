package com.yris.core.curation.dto.interdomain.result;

/**
 * 게시 섹션 메타 하나. 카드는 담지 않는다 — 카드는 섹션별 조회가 따로 나른다.
 *
 * @param slug 조회 키(응답에 내부 {@code id}는 싣지 않는다)
 * @param title 요청 언어로 해소된 섹션명
 * @param sectionSubtitle 요청 언어로 해소된 부제. {@code null}이면 헤더가 1줄로 줄어든다(오류가 아니다).
 * @param displayOrder 서버 정렬 키. 절대치·최소값에 의미가 없고 렌더 분기에 쓰이지 않는다.
 * @param itemCount 게시 작품만 센 카드 수 — 스켈레톤 높이 예약의 실소비자가 있어 계약에 싣는다.
 */
public record GuideSectionResult(
    String slug, String title, String sectionSubtitle, int displayOrder, int itemCount) {}
