package com.yris.admin.anime.exception;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import java.io.Serial;
import java.util.Map;

/**
 * 작품 등록·갱신·삭제가 내는 실패 전부.
 *
 * <p>코드마다 클래스를 두지 않는다 — 이 도메인의 실패는 열 종에 가깝고 전부 «슬러그 + {@code detail}»로 끝난다. 잡는 쪽도 {@code
 * GlobalExceptionHandler} 하나뿐이라 타입으로 갈릴 이유가 없다. 팩토리 메서드가 그 대신 <strong>어떤 실패가 있는지</strong>를 한 자리에 보여
 * 준다.
 */
public class AnimeException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private AnimeException(ErrorCode errorCode, String detail) {
    super(errorCode, detail);
  }

  private AnimeException(ErrorCode errorCode, String detail, Map<String, Object> properties) {
    super(errorCode, detail, properties);
  }

  /**
   * 필수 항목 누락. {@code detail}이 <strong>항목 이름 그 자체</strong>인 것은 화면이 그 항목 옆에 사유를 붙이기 위해서다(PRD US-1.2).
   */
  public static AnimeException missingRequiredField(String field) {
    return new AnimeException(ErrorCode.MISSING_REQUIRED_FIELD, field);
  }

  public static AnimeException invalidWikiEntrypoint(String detail) {
    return new AnimeException(ErrorCode.INVALID_WIKI_ENTRYPOINT, detail);
  }

  public static AnimeException invalidAnilistMediaIds(String detail) {
    return new AnimeException(ErrorCode.INVALID_ANILIST_MEDIA_IDS, detail);
  }

  public static AnimeException musicSourceBlockConflict(String detail) {
    return new AnimeException(ErrorCode.MUSIC_SOURCE_BLOCK_CONFLICT, detail);
  }

  public static AnimeException subtitleBasisRequiresSubs(String detail) {
    return new AnimeException(ErrorCode.SUBTITLE_BASIS_REQUIRES_SUBS, detail);
  }

  public static AnimeException invalidSubtitleBasis(String detail) {
    return new AnimeException(ErrorCode.INVALID_SUBTITLE_BASIS, detail);
  }

  /** 작품 관리 목록 파라미터 위반. {@code detail}이 어긋난 파라미터를 말한다. */
  public static AnimeException invalidQuery(String detail) {
    return new AnimeException(ErrorCode.INVALID_QUERY, detail);
  }

  public static AnimeException animeNotFound(long animeId) {
    return new AnimeException(ErrorCode.ANIME_NOT_FOUND, "anime %d".formatted(animeId));
  }

  /**
   * {@code detail}에 겹친 식별자와 <strong>그것을 이미 쓰는 작품</strong>을 함께 담는다 — 어느 작품과 부딪혔는지 모르면 사람이 수습할 수 없다.
   */
  public static AnimeException externalIdConflict(String detail) {
    return new AnimeException(ErrorCode.EXTERNAL_ID_CONFLICT, detail);
  }

  public static AnimeException animeDeleteBlocked(String detail) {
    return new AnimeException(ErrorCode.ANIME_DELETE_BLOCKED, detail);
  }

  /**
   * 계약이 <strong>검증 사유로</strong> 거부했다.
   *
   * <p>확장 필드 {@code animeId}가 이 실패의 회수 수단이다 — 최소 레코드는 이미 커밋돼 있고 되돌리지 않으므로, 화면이 그 식별자로 삭제·재시도를 제안한다.
   */
  public static AnimeException registrationContractRejected(long animeId, String detail) {
    return new AnimeException(
        ErrorCode.REGISTRATION_CONTRACT_REJECTED, detail, Map.of("animeId", animeId));
  }

  /** 계약 호출이 장애로 실패했다. 갱신 경로 전용 — 등록은 core가 이미 커밋돼 있어 200으로 간다. */
  public static AnimeException registrationContractUnavailable(String detail) {
    return new AnimeException(ErrorCode.REGISTRATION_CONTRACT_UNAVAILABLE, detail);
  }

  /** 커버 업로드가 저장소 쪽에서 실패했다 — 키를 갱신하지 않으므로 이전 커버가 그대로 살아 있다. */
  public static AnimeException coverUploadFailed(String detail) {
    return new AnimeException(ErrorCode.COVER_UPLOAD_FAILED, detail);
  }

  /** TMDB 포스터 목록을 받지 못했다(404 포함) — 슬러그 정본은 ARCH-FDH-230 카탈로그이고 여기서는 재사용만 한다. */
  public static AnimeException tmdbUnavailable(String detail) {
    return new AnimeException(ErrorCode.TMDB_UNAVAILABLE, detail);
  }

  /** 조회 파라미터·제목 값이 형식을 어겼다. {@code detail}은 항목 이름이다 — 화면이 그 칸 옆에 사유를 붙인다. */
  public static AnimeException invalidRequest(String field) {
    return new AnimeException(ErrorCode.INVALID_REQUEST, field);
  }

  /**
   * 작품 제목의 운영 DB 쓰기가 장애로 실패했다. {@code detail}은 못 쓴 항목 이름이다 — 앞서 쓴 언어는 되돌리지 않으므로 화면이 표시 정보를 다시 읽어
   * 무엇이 저장됐는지 그린다.
   */
  public static AnimeException titleWriteUnavailable(String field) {
    return new AnimeException(ErrorCode.UPSTREAM_UNAVAILABLE, field);
  }
}
