package com.yris.admin.job.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;

/**
 * 잡 발주가 거절하는 실패 전부.
 *
 * <p>코드마다 클래스를 두지 않는다 — 전부 «슬러그 + {@code detail}»로 끝나고 잡는 쪽도 어드바이스 하나뿐이다. 팩토리 메서드가 그 대신 <strong>어떤
 * 거절이 있는지</strong>를 한 자리에 보여 준다.
 *
 * <p>{@code detail}에 무엇이 어긋났는지를 진단용 영문으로 담는다. 사람이 읽을 한국어는 어드민 웹이 슬러그로 매핑해 그린다.
 */
public class AnimeJobException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private AnimeJobException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  /** 경로·본문의 형식 위반. 회차 구간 형식은 여기가 아니라 {@link #invalidEpisodeRange}다. */
  public static AnimeJobException invalidRequest(String detail) {
    return new AnimeJobException(ErrorCode.INVALID_REQUEST, detail);
  }

  /** 회차 구간이 형식에 맞지 않거나 시작이 상한을 넘었다. */
  public static AnimeJobException invalidEpisodeRange(String detail) {
    return new AnimeJobException(ErrorCode.INVALID_EPISODE_RANGE, detail);
  }

  /**
   * 등록 목록에 없는 작품이다 — 비실존도 여기로 접힌다.
   *
   * <p>부재 판정이 적격 판정의 전제라 검증 순서상 가장 앞이다. 등록 이력이 아예 없는 작품과 오타로 친 식별자를 구분하지 않는다 — 둘 다 «그 목록에서 고를 수 없는
   * 것»이고, 구분해도 어드민이 할 일이 같다.
   */
  public static AnimeJobException notFound(long animeId) {
    return new AnimeJobException(
        ErrorCode.NOT_FOUND, "anime %d is not registered".formatted(animeId));
  }

  /** 철회됐거나 필수 재료가 결손인 작품이다 — 설정을 고쳐야 태울 수 있다. */
  public static AnimeJobException animeIneligible(String detail) {
    return new AnimeJobException(ErrorCode.ANIME_INELIGIBLE, detail);
  }

  /** 이미 도는 잡이 있다 — 기다리거나 그 잡을 취소해야 한다. */
  public static AnimeJobException activeJobExists(long animeId) {
    return new AnimeJobException(
        ErrorCode.ACTIVE_JOB_EXISTS, "anime %d already has an active job".formatted(animeId));
  }

  /** 「사실만 반영」을 태울 거리가 없다 — 대기 원천 사실 명령이 0건이거나 성공 이력이 없다. */
  public static AnimeJobException noPendingFactCommands(String detail) {
    return new AnimeJobException(ErrorCode.NO_PENDING_FACT_COMMANDS, detail);
  }
}
