package com.yris.admin.animemeta.dto.api.external.request;

/**
 * 회차 제목 한 칸의 교정 요청.
 *
 * <p><strong>한 요청이 한 칸을 확정한다.</strong> 두 언어를 한 번에 받지 않는 것은 EN·KO가 각각 독립으로 저장되기 때문이다 — 한 요청에 묶으면 한
 * 칸이 실패했을 때 다른 칸의 결과가 그 실패에 가려진다.
 *
 * @param field 고칠 칸 — {@code en}·{@code ko} 둘 중 하나다. 계약의 칸 이름으로 옮기는 것은 서버가 한다
 * @param value 넣을 제목. 공백만이면 거절한다
 */
public record EpisodeTitleCorrectionRequest(String field, String value) {}
