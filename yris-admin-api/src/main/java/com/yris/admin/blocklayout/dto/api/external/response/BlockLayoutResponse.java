package com.yris.admin.blocklayout.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * 작품 기본 노출 구성 — <strong>지금 사용자에게 나가고 있는 구성 한 벌</strong>이다.
 *
 * <p>편집본도, 편집본과 게시본의 차이도 싣지 않는다. 그 둘은 편집본을 가진 쪽만 만들 수 있고 편집본은 어드민 화면에 있다 — 대조 확인은 화면이 자기 편집 상태와 이
 * 응답을 견줘서 한다.
 *
 * @param publishedAt 마지막 반영 시각. {@code null}이면 한 번도 반영된 적이 없다
 * @param blocks 표준 블록 10종 전량. 길이가 항상 10이다
 */
public record BlockLayoutResponse(Instant publishedAt, List<BlockRowResponse> blocks) {}
