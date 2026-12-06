package com.yris.admin.reveal.dto.interdomain.result;

import java.util.List;

/**
 * 미리보기·저장·되돌리기의 결과 — 세 경로가 같은 모양이다.
 *
 * @param rows 바꾼(바꿀) 줄마다 방향과 가림이 바뀌는 회차 구간
 * @param views 다시 만들어질 뷰 수 — 되돌리기는 전부 0이다
 * @param changeIds 남긴 변경 기록 번호. 미리보기는 빈 목록이다
 */
public record NameRevealResult(List<RowChange> rows, Views views, List<Long> changeIds) {

  public NameRevealResult {
    rows = rows == null ? List.of() : List.copyOf(rows);
    changeIds = changeIds == null ? List.of() : List.copyOf(changeIds);
  }

  /**
   * 줄 하나의 변화.
   *
   * @param nameKey 이름 키
   * @param before 지금 공개 회차. {@code null}은 끝까지 가림이다
   * @param after 새 공개 회차
   * @param direction {@code unmask}(앞당김) · {@code mask}(늦춤) · {@code none}(그대로)
   * @param rangeFrom 가림이 바뀌는 첫 회차. 바뀌는 회차가 없으면 {@code null}
   * @param rangeTo 가림이 바뀌는 마지막 회차(마지막 경계로 자른다)
   */
  public record RowChange(
      String nameKey,
      Integer before,
      Integer after,
      String direction,
      Integer rangeFrom,
      Integer rangeTo) {}

  /**
   * 다시 만들어질 뷰 수 — 표기가 실제로 실린 뷰만, 언어별로 따로 센다. 상태 넷의 합이 전체다.
   *
   * @param total 전체
   * @param approved 승인
   * @param published 게시 중
   * @param hidden 숨김
   * @param other 그 밖(초안·검증)
   * @param adminEdited 사람이 고친 판 — 저장 안내의 «다시 볼 뷰» 수다. 상태와 겹친다
   * @param mask 가림이 새로 생기는 뷰
   * @param unmask 가림이 풀리는 뷰
   */
  public record Views(
      long total,
      long approved,
      long published,
      long hidden,
      long other,
      long adminEdited,
      long mask,
      long unmask) {}
}
