package com.yris.admin.reveal.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import com.yris.admin.reveal.dto.interdomain.result.NameRevealGroupResult;
import java.io.Serial;
import java.util.List;
import java.util.Map;

/**
 * 공개 회차 조회·미리보기·저장·되돌리기가 거절하는 실패 전부.
 *
 * <p>코드마다 클래스를 두지 않는 근거는 형제 도메인과 같다 — 잡는 쪽이 {@code GlobalExceptionHandler} 하나뿐이라 타입으로 갈릴 이유가 없고,
 * 팩토리 메서드가 그 대신 <strong>어떤 거절이 있는지</strong>를 한 자리에 보여 준다.
 *
 * <p><strong>충돌은 지금 줄을 확장 속성에 싣는다.</strong> 화면은 수정 칸을 지킨 채 그 줄로 다시 맞춘다 — {@code detail}은 사람이 읽는
 * 요약이라 화면이 파싱하지 않는다.
 */
public class NameRevealException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  /** 충돌의 확장 속성 이름 — 상세 응답의 {@code rows}와 같은 모양이다. */
  public static final String ROWS = "rows";

  private NameRevealException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  private NameRevealException(ErrorCode errorCode, String detail, Map<String, Object> properties) {
    super(errorCode, detail, properties);
  }

  /** 조회 파라미터·묶음 참조의 형식 위반 — 종류 어휘, 쪽 번호, 검색어 길이, 해독되지 않는 묶음 참조. */
  public static NameRevealException invalidQuery(String detail) {
    return new NameRevealException(ErrorCode.INVALID_QUERY, detail);
  }

  /** 본문·경로 값의 형식 위반 — 줄 수·이름 키·근거 어휘·공개 회차 범위·사유, 계약의 형식 거절도 여기로 접힌다. */
  public static NameRevealException invalidRequest(String detail) {
    return new NameRevealException(ErrorCode.INVALID_REQUEST, detail);
  }

  /** 그 묶음에 줄이 없다 — 목록이 낡았거나 그사이 줄이 지워졌다. */
  public static NameRevealException notFound(String detail) {
    return new NameRevealException(ErrorCode.NOT_FOUND, detail);
  }

  /**
   * 그사이 묶음의 줄 집합이나 값이 바뀌었다.
   *
   * @param rows 다시 읽은 지금 줄 — 상세 순서
   */
  public static NameRevealException conflict(String detail, List<NameRevealGroupResult.Row> rows) {
    return new NameRevealException(
        ErrorCode.REVEAL_CONFLICT, detail, Map.of(ROWS, List.copyOf(rows)));
  }

  /** 바꿀 줄이 공개 회차를 고칠 수 없는 이름이다. */
  public static NameRevealException notEditable(String detail) {
    return new NameRevealException(ErrorCode.REVEAL_NOT_EDITABLE, detail);
  }

  /** 되돌릴 줄이 사람이 고정한 값이 아니다. */
  public static NameRevealException notPinned(String detail) {
    return new NameRevealException(ErrorCode.REVEAL_NOT_PINNED, detail);
  }

  /** 계약 호출이 장애로 실패했다 — 재시도가 복구다. */
  public static NameRevealException contractUnavailable(String detail) {
    return new NameRevealException(ErrorCode.CONTRACT_UNAVAILABLE, detail);
  }
}
