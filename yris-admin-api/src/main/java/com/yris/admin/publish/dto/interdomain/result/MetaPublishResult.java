package com.yris.admin.publish.dto.interdomain.result;

import java.time.Instant;

/**
 * 메타 게시 결과 — 시각 하나와 증가분 셋.
 *
 * <p>«무엇이 들어갔나»가 아니라 «몇 건이 늘었나»를 낸다. 재실행이 더하기만 하는 연산이라(ARCH-FDH-146 §4.3 불변식 6) 어드민이 확인할 것은 그
 * 증가분이고, 목록을 내려도 화면이 쓰지 않는다 — 적재된 회차는 회차 목록 엔드포인트가 이미 소유한다.
 *
 * @param metaPublishedAt 이번 실행으로 찍힌 시각. 증가분이 0이어도 갱신된다 — 이 값이 답하는 질문이 «언제 기준의 수집분까지 맞춰 봤나»이기 때문이다
 * @param addedSeasonCount 새로 세운 시즌 수
 * @param addedEpisodeCount 새로 세운 회차 수
 * @param addedTranslationCount 새로 세운 번역 행 수 — 제목이 하나도 없는 회차에도 행을 세우므로 회차 수와 함께 움직인다
 */
public record MetaPublishResult(
    Instant metaPublishedAt,
    int addedSeasonCount,
    int addedEpisodeCount,
    int addedTranslationCount) {}
