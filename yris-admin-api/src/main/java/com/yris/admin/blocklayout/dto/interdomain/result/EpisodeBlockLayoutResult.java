package com.yris.admin.blocklayout.dto.interdomain.result;

/**
 * 회차 노출 구성 — 어느 층의 값인지를 함께 든다.
 *
 * <p>{@link BlockLayoutResult}를 감싸는 것은 두 층이 같은 형태를 쓰기 때문이다. 상속 여부는 값의 모양이 아니라 <strong>그 값이 어디서
 * 왔는가</strong>라 구성 자체가 아니라 그 바깥에 붙는다.
 *
 * @param inherited 그 회차에 구성 행이 없는가 — 참이면 실려 있는 것이 작품 기본 구성이다
 * @param layout 실제로 적용되고 있는 구성
 */
public record EpisodeBlockLayoutResult(boolean inherited, BlockLayoutResult layout) {}
