package com.yris.admin.overview.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;

/**
 * 개요 탭 조회·조작이 거절하는 실패 전부.
 *
 * <p>코드마다 클래스를 두지 않는다 — 전부 «슬러그 + {@code detail}»로 끝나고 잡는 쪽도 어드바이스 하나뿐이다. 팩토리 메서드가 그 대신 <strong>어떤
 * 거절이 있는지</strong>를 한 자리에 보여 준다.
 *
 * <p>{@code detail}에 무엇이 어긋났는지를 진단용 영문으로 담는다. 사람이 읽을 한국어는 어드민 웹이 슬러그로 매핑해 그린다.
 */
public class AnimeOverviewException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private AnimeOverviewException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  /** 경로·본문의 형식 위반 — 식별자 형태와 취소 사유가 여기로 접힌다. */
  public static AnimeOverviewException invalidRequest(String detail) {
    return new AnimeOverviewException(ErrorCode.INVALID_REQUEST, detail);
  }

  /** 조회 파라미터 형식 위반 — 대상 뷰 좁히기 값이 여기로 접힌다. */
  public static AnimeOverviewException invalidQuery(String detail) {
    return new AnimeOverviewException(ErrorCode.INVALID_QUERY, detail);
  }

  /**
   * 조작 대상이 없다.
   *
   * <p>화면의 정상 경로에서는 나오지 않는다 — 목록에 실린 실존 행에서만 조작을 부르기 때문이다. 그래서 이 응답은 «목록이 낡았다»는 신호이기도 하다.
   */
  public static AnimeOverviewException notFound(String detail) {
    return new AnimeOverviewException(ErrorCode.NOT_FOUND, detail);
  }

  /** 이미 끝난 잡이라 취소가 늦었다. */
  public static AnimeOverviewException jobTerminal(String detail) {
    return new AnimeOverviewException(ErrorCode.JOB_TERMINAL, detail);
  }

  /** 이미 소화된 명령이라 회수 통로가 닫혔다 — 되돌리려면 반대 방향 명령을 새로 적재해야 한다. */
  public static AnimeOverviewException commandConsumed(String detail) {
    return new AnimeOverviewException(ErrorCode.COMMAND_CONSUMED, detail);
  }
}
