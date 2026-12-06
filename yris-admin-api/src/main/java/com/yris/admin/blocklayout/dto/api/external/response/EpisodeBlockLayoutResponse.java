package com.yris.admin.blocklayout.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * 회차 노출 구성 — 상속 중인지 아닌지를 함께 싣는다.
 *
 * <p>상속 중이면 실려 오는 값은 <strong>작품 기본 구성</strong>이다. 두 층을 합친 결과가 아니라 작품 층 그대로이며, 화면은 그것을 읽기 전용으로 보여
 * 준다.
 *
 * <p>{@code publishedAt}의 주인도 같이 옮겨 간다 — 상속 중이면 작품 층의 마지막 반영 시각이고, 직접 설정됐으면 그 회차 층의 것이다. 화면에 서 있는
 * 값이 언제 나가기 시작했는지를 말하는 값이라 그 값을 실제로 만든 층을 따른다.
 *
 * @param inherited 그 회차에 구성 행이 없는가 — 참이면 작품 기본을 따르는 중이다
 * @param publishedAt 실려 온 구성의 마지막 반영 시각. 그 층에 구성 행이 없으면 {@code null}이다
 * @param blocks 표준 블록 10종 전량. 길이가 항상 10이다
 */
public record EpisodeBlockLayoutResponse(
    boolean inherited, Instant publishedAt, List<BlockRowResponse> blocks) {}
