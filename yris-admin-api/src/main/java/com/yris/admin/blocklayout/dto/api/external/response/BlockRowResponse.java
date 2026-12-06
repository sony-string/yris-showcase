package com.yris.admin.blocklayout.dto.api.external.response;

/**
 * 노출 구성 응답의 한 줄 — 표준 블록 10종이 <strong>항상</strong> 열 줄로 온다.
 *
 * <p>고르지 않은 블록도 줄을 갖는다. 화면이 「무엇을 고를 수 있는가」를 서버에 다시 묻지 않고 이 열 줄만으로 목록을 세우기 때문이다.
 *
 * <p>검수 상태와 위험 신호가 없는 것이 계약이다 — 이 화면은 검수 축을 들이지 않는다.
 *
 * @param blockType 표준 블록 10종의 계약 문자열
 * @param generated 파이프라인이 이 블록을 만들었나. 거짓이면 화면이 잠그고 서버도 반영을 거절한다
 * @param selected 지금 사용자에게 나가고 있나
 * @param displayOrder 나가고 있는 자리 번호. {@code selected}가 거짓이면 {@code null}이다
 */
public record BlockRowResponse(
    String blockType, boolean generated, boolean selected, Integer displayOrder) {}
