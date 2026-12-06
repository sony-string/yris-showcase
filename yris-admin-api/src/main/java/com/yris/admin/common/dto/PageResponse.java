package com.yris.admin.common.dto;

import java.util.List;

/**
 * 어드민 목록 API의 페이징 응답 — <strong>평평한 한 형태</strong>로 통일한다.
 *
 * <p>프레임워크의 페이지 타입을 그대로 직렬화하지 않는다. 그것을 내보내면 계약이 프레임워크 내부 형태에 묶여, 버전이 올라 직렬화가 흔들리는 것만으로 화면의 스키마 검증이
 * 깨진다. 변환 한 번이 그 결합을 끊는다.
 *
 * <p>메타를 중첩 객체로 감싸지 않는 것도 같은 결이다 — 지금 규모에서 얻는 것 없이 소비만 한 단 깊어진다.
 *
 * <p>이 슬라이스가 첫 사용자이고 <strong>후속 목록 조회가 그대로 재사용</strong>한다. 그래서 도메인이 아니라 공용 자리에 둔다 — 목록마다 자기 봉투를 만들면
 * 화면이 목록 수만큼 다른 형태를 읽게 된다.
 *
 * @param items 이 페이지의 행. 범위 밖 페이지면 비어 있고 그것도 정상 응답이다
 * @param page 1부터 세는 현재 페이지 번호
 * @param size 한 페이지에 담기는 행 수
 * @param totalCount 페이지와 무관한 전체 건수 — 화면의 번호 페이지네이션이 이 값으로 선다
 * @param <T> 행 타입
 */
public record PageResponse<T>(List<T> items, int page, int size, long totalCount) {

  public PageResponse {
    items = items == null ? List.of() : List.copyOf(items);
  }
}
