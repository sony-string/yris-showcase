package com.yris.admin.publish.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;
import java.util.List;
import java.util.Map;

/**
 * 작품 게시 탭의 조회·메타 게시·블록 게시·공개 토글이 내는 실패 전부.
 *
 * <p>코드마다 클래스를 두지 않는 근거는 형제 도메인과 같다 — 잡는 쪽이 {@code GlobalExceptionHandler} 하나뿐이라 타입으로 갈릴 이유가 없고,
 * 팩토리 메서드가 그 대신 <strong>어떤 실패가 있는지</strong>를 한 자리에 보여 준다. 팩토리 이름은 슬러그와 1:1로 맞춘다.
 *
 * <p><strong>409 네 종을 service에서 이 예외로 던지는 것이 계약의 조건이다.</strong> {@code @Valid}에만 기대면 Spring이 만든
 * 4xx가 되고, 전역 어드바이스가 그 {@code type}을 {@code invalid-request}로 일괄로 덮는다(ARCH-FDH-146 §5.1 경고) — 카탈로그의
 * 슬러그가 응답에 나오지 않으면 화면이 «메타부터 올려라»와 «올릴 게 없다»를 가리지 못한다.
 */
public class PublishException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private PublishException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  private PublishException(ErrorCode errorCode, String detail, Map<String, Object> properties) {
    super(errorCode, detail, properties);
  }

  /** 파라미터·바디가 형식이나 어휘를 어겼다. 어느 항목인지는 {@code detail}이 말한다. */
  public static PublishException invalidRequest(String detail) {
    return new PublishException(ErrorCode.INVALID_REQUEST, detail);
  }

  /** 그 작품이 서빙 축에 없다. */
  public static PublishException animeNotFound(String detail) {
    return new PublishException(ErrorCode.ANIME_NOT_FOUND, detail);
  }

  /** 그 회차가 없거나 요청한 작품에 속하지 않는다 — 둘이 같은 거절이다. */
  public static PublishException episodeNotFound(String detail) {
    return new PublishException(ErrorCode.EPISODE_NOT_FOUND, detail);
  }

  /** 메타 게시 전이라 블록을 올릴 수 없다 — 적재 시각이 비어 있다(FR-8). */
  public static PublishException metaNotPublished(String detail) {
    return new PublishException(ErrorCode.META_NOT_PUBLISHED, detail);
  }

  /** 그 경계의 승격 대기가 0건이다(FR-9). */
  public static PublishException nothingToPublish(String detail) {
    return new PublishException(ErrorCode.NOTHING_TO_PUBLISH, detail);
  }

  /**
   * 시즌 정합 검사가 걸렸다 — 작품 통째로 거부한다(D-3).
   *
   * <p>{@code detail}에 걸린 검사 번호와 그 시즌을 싣는다. 첫 위반에서 멈추므로 그 뒤 검사는 판정하지 않는다 — 순서가 곧 여기 실리는 항목을 정하고,
   * 그래서 순서 자체가 계약이다.
   */
  public static PublishException seasonAxisUnresolved(String detail) {
    return new PublishException(ErrorCode.SEASON_AXIS_UNRESOLVED, detail);
  }

  /** 저장된 통산 번호가 지금 수집분과 어긋난다 — 어느 회차인지를 {@code detail}이 말한다(D-4). */
  public static PublishException absoluteNumberConflict(String detail) {
    return new PublishException(ErrorCode.ABSOLUTE_NUMBER_CONFLICT, detail);
  }

  /** 계약 표면 조회·호출이 장애로 실패했다 — 재시도가 복구다. */
  public static PublishException contractUnavailable(String detail) {
    return new PublishException(ErrorCode.CONTRACT_UNAVAILABLE, detail);
  }

  /**
   * 공개 전환 거부 — 한국어·영어 작품 제목 중 빈 것이 있다. 확장 필드 {@code missingLanguages}가 계약이고, {@code detail}은 진단용이다.
   *
   * @param missingLanguages 빈 언어 코드({@code ko}·{@code en}), 순서는 {@code ko} → {@code en}
   */
  public static PublishException animeTitleMissing(String detail, List<String> missingLanguages) {
    return new PublishException(
        ErrorCode.ANIME_TITLE_MISSING,
        detail,
        Map.of("missingLanguages", List.copyOf(missingLanguages)));
  }
}
