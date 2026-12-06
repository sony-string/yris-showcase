package com.yris.admin.blocklayout.dto.api.external.response;

/**
 * 반영 결과.
 *
 * <p>수 하나뿐인 것은 화면이 확인 모달에 그 수를 먼저 보여 주기 때문이다. 반영된 구성 전체를 되돌려 주지 않는 것은 그것이 요청 본문과 같기 때문이다 — 전량 교체라
 * 서버가 요청에 손대는 자리가 없다.
 *
 * @param appliedBlockCount 그 층에 실제로 들어간 블록 수
 */
public record BlockLayoutPublishResponse(int appliedBlockCount) {}
