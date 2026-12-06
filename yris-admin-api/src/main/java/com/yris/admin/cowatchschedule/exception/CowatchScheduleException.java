package com.yris.admin.cowatchschedule.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;

/**
 * 같이보기 편성표 API(조회·운영 편성 넣기·취소)가 내는 실패 전부(편성표 계약 v2 「admin-api가 따를 것」).
 *
 * <p>{@code detail}은 진단용 영문 고정이고 값(작품 이름 등)을 싣지 않는다 — 어긴 칸 이름이나 사유만 쓴다. 확장 칸은 없다. 화면은 슬러그로만 문구를
 * 고른다.
 */
public class CowatchScheduleException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private CowatchScheduleException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  /** 본문 형식 위반. {@code field}는 처음 어긴 칸 경로다(값은 싣지 않는다). */
  public static CowatchScheduleException invalidRequest(String field) {
    return new CowatchScheduleException(
        ErrorCode.INVALID_REQUEST, "%s is invalid".formatted(field));
  }

  /** 넣기: 시작 시각 규칙 위반(30분 단위·편성 마감·이번 주). */
  public static CowatchScheduleException startInvalid(String reason) {
    return new CowatchScheduleException(ErrorCode.COWATCH_SCHEDULE_START_INVALID, reason);
  }

  /** 넣기: 작품이 없음·지움·비공개. */
  public static CowatchScheduleException animeUnavailable() {
    return new CowatchScheduleException(
        ErrorCode.COWATCH_SCHEDULE_ANIME_UNAVAILABLE, "anime not available");
  }

  /** 넣기: 회차 범위 규칙 위반(작품 밖 회차·역순·링크 없음·러닝타임 모름·3시간 초과). */
  public static CowatchScheduleException episodeInvalid(String reason) {
    return new CowatchScheduleException(ErrorCode.COWATCH_SCHEDULE_EPISODE_INVALID, reason);
  }

  /** 넣기: 취소 안 된 다른 편성과 시간이 겹친다. */
  public static CowatchScheduleException slotOverlap() {
    return new CowatchScheduleException(
        ErrorCode.COWATCH_SCHEDULE_SLOT_OVERLAP, "schedule slot overlaps another slot");
  }

  /** 취소: 없음·이미 취소·UUID 꼴 아님. */
  public static CowatchScheduleException slotNotFound() {
    return new CowatchScheduleException(
        ErrorCode.COWATCH_SCHEDULE_SLOT_NOT_FOUND, "schedule slot not found");
  }

  /** 취소: 회원 편성이다. */
  public static CowatchScheduleException slotNotOperator() {
    return new CowatchScheduleException(
        ErrorCode.COWATCH_SCHEDULE_SLOT_NOT_OPERATOR, "schedule slot is not an operator slot");
  }

  /** 취소: 방이 이어졌거나 취소 마감(시작 − 1시간)이 지났다. */
  public static CowatchScheduleException slotOpened() {
    return new CowatchScheduleException(
        ErrorCode.COWATCH_SCHEDULE_SLOT_OPENED, "schedule slot is already open");
  }

  /** {@code yris_cowatch}·{@code yris_core} 읽기·쓰기 실패. {@code reason}은 예외 클래스 이름만 쓴다. */
  public static CowatchScheduleException upstreamUnavailable(String reason) {
    return new CowatchScheduleException(
        ErrorCode.UPSTREAM_UNAVAILABLE, "upstream unavailable: " + reason);
  }
}
