package com.yris.admin.cowatch.service;

import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.crossdb.cowatch.CowatchDatabaseNames;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * OTT 쓰기의 제약 위반 → 409(SPEC-FDH-409-admin §3.4 표) — 쓰는 OTT를 인자로 받는다. 위반은 제약 이름으로 읽는다(큐레이션 선례). 모르는
 * 위반은 그대로 5xx로 둔다.
 *
 * <p>{@code cowatch_episode_link_state_check}는 옛 표·새 표 두 곳에 같은 이름이 있으나 23514는 변환하지 않는다(쓰기 순서 버그라
 * 500).
 */
final class OttWriteConflicts {

  private OttWriteConflicts() {}

  /**
   * @param externalTitleId 붙이기면 그 OTT 작품 ID(넷플릭스 10진 문자열·TVING 코드·쿠팡플레이 UUID), 아니면 null
   */
  static RuntimeException of(
      DataIntegrityViolationException exception, Provider provider, String externalTitleId) {
    if (externalTitleId != null
        && (violates(exception, CowatchDatabaseNames.OTT_TITLE_TITLE_EXTERNAL_KEY)
            || (provider == Provider.NETFLIX
                && violates(exception, CowatchDatabaseNames.NETFLIX_TITLE_TITLE_NETFLIX_KEY)))) {
      return switch (provider) {
        case NETFLIX ->
            CowatchException.netflixTitleAlreadyAttached(Long.parseLong(externalTitleId));
        case TVING -> CowatchException.tvingTitleAlreadyAttached(externalTitleId);
        case COUPANG_PLAY -> CowatchException.coupangPlayTitleAlreadyAttached(externalTitleId);
      };
    }
    if (violates(exception, CowatchDatabaseNames.EPISODE_LINK_VIDEO_ID_KEY)
        || violates(exception, CowatchDatabaseNames.EPISODE_LINK_EPISODE_PROVIDER_KEY)
        || (provider == Provider.NETFLIX
            && violates(exception, CowatchDatabaseNames.EPISODE_NETFLIX_VIDEO_ID_KEY))) {
      String detail =
          "a %s episode was linked by another title meanwhile".formatted(ottName(provider));
      return switch (provider) {
        case NETFLIX -> CowatchException.netflixEpisodeInUse(detail);
        case TVING -> CowatchException.tvingEpisodeInUse(detail);
        case COUPANG_PLAY -> CowatchException.coupangPlayEpisodeInUse(detail);
      };
    }
    return exception;
  }

  /** 오류 문구의 OTT 이름 — 영문 소문자. */
  static String ottName(Provider provider) {
    return switch (provider) {
      case NETFLIX -> "netflix";
      case TVING -> "tving";
      case COUPANG_PLAY -> "coupang play";
    };
  }

  /** 위반은 제약 이름으로 읽는다. */
  static boolean violates(DataIntegrityViolationException exception, String constraintName) {
    return String.valueOf(exception.getMostSpecificCause().getMessage()).contains(constraintName);
  }
}
