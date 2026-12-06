package com.yris.admin.activity.dto.api.external.response;

import com.fasterxml.jackson.annotation.JsonRawValue;
import com.yris.admin.common.dto.PageResponse;
import java.time.Instant;

/**
 * 명령 기록 응답 — 공용 페이지 봉투 옆에 작품 전체 요약을 둔다(SPEC-FDH-144-commands §3).
 *
 * <p>요약을 페이지 봉투 안에 섞지 않는다. 봉투의 {@code totalCount}는 <strong>필터 결과</strong> 건수이고 요약의 것은 <strong>작품
 * 전체</strong> 건수라, 한 객체에 두면 같은 이름의 두 값이 나란히 서서 어느 쪽이 페이지네이션의 모수인지 흐려진다.
 *
 * @param page 이 페이지의 행과 페이징 메타
 * @param summary 작품 전체 기준 요약 셋 — 필터를 보지 않는다
 */
public record CommandActivityPageResponse(PageResponse<CommandRow> page, Summary summary) {

  /**
   * 명령 한 줄 — 뷰 컬럼 16종을 그대로에 서버가 더한 대상 라벨 하나.
   *
   * <p>{@code jsonb} 세 칸은 JSON 값 그대로 싣는다({@code @JsonRawValue}) — 화면이 문자열을 다시 파싱하지 않게. 유형·상태를 닫힌
   * 타입이 아니라 문자열로 나른다. 어휘의 소유자는 파이프라인이고, 값이 하나 늘어나는 순간 어드민이 정상 데이터를 읽다가 터지는 쪽으로 실패한다 — 표시 매핑은 화면이 하고
   * 미지값은 슬러그 그대로 그린다.
   *
   * @param targetKey 대상 키 — JSON 객체 그대로
   * @param correction 후 값 — JSON 객체 또는 {@code null}
   * @param prior 전 값 — JSON 객체 또는 {@code null}
   * @param targetLabel 사람이 읽는 대상 한 줄 — 서버가 조립하므로 화면은 이름 사전을 따로 읽지 않는다. 비어 있지 않다
   */
  public record CommandRow(
      String commandId,
      long animeId,
      String commandType,
      @JsonRawValue String targetKey,
      @JsonRawValue String correction,
      @JsonRawValue String prior,
      String instruction,
      String reason,
      String actorName,
      Instant createdAt,
      boolean fulfilled,
      Instant fulfilledAt,
      Instant canceledAt,
      String canceledBy,
      String cancelReason,
      String activityState,
      String targetLabel) {}

  /**
   * 작품 전체 요약 셋.
   *
   * @param totalCount 전체 명령 건수 — 서브 탭 이름 옆의 건수다
   * @param openCount 소화 대기 건수
   * @param canceledCount 취소 건수
   */
  public record Summary(long totalCount, long openCount, long canceledCount) {}
}
