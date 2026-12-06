package com.yris.admin.animemeta.dto.interdomain.result;

/**
 * 제목 한 칸과 그 수집 방식.
 *
 * <p>두 값을 묶어 다니는 것은 <strong>수집 방식이 값의 성질</strong>이기 때문이다 — 「수기 교정」은 그 값이 재수집에 덮이지 않는다는 뜻이라, 값만 보고
 * 방식을 잃으면 화면은 그 회차를 다시 손대야 하는지 판단할 수 없다.
 *
 * <p>수집 방식을 갖는 칸은 셋뿐이다(작품 한국어 제목 · 회차 EN·KO). 나머지 제목 축은 계약에 유래 컬럼 자체가 없어 이 묶음을 쓰지 않는다.
 *
 * @param value 제목 값. {@code null}이면 아직 확보되지 않았다
 * @param provenance 수집 방식. 값과 함께 서거나 함께 빈다. 닫힌 열거로 다루지 않는다 — 계약이 어휘를 늘려도 목록이 서야 한다
 */
public record AnimeMetaTitleResult(String value, String provenance) {}
