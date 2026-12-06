package com.yris.admin.anime.dto.interdomain.result;

import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeCandidatesResult.ProviderStatus;

/**
 * 고른 식별자로 불러온 작품 제목 — <strong>공급자별 독립 블록</strong>.
 *
 * <p>후보 조회와 같은 격리 규칙이다. 한쪽 공급자가 죽어도 다른 쪽 제목은 그대로 내려가고, 화면은 실패한 언어 칸만 빈 채로 둔다.
 *
 * @param anilist 영어 제목 블록. 식별자를 안 보냈으면 {@code null}
 * @param tmdb 한국어 이름 블록. 식별자를 안 보냈으면 {@code null}
 */
public record ExternalAnimeTitlesResult(TitleBlock anilist, TitleBlock tmdb) {

  /**
   * 공급자 하나의 제목.
   *
   * <p><strong>«값 없음»과 «조회 실패»는 다른 상태다.</strong> 공급자가 답했는데 그 언어 제목이 없으면 {@code ok} + {@code
   * null}이고, 화면은 사람이 넣으라고 빈 칸을 보인다. 실패면 «다시 불러오기»를 보인다.
   */
  public record TitleBlock(ProviderStatus status, String title) {

    public static TitleBlock ok(String title) {
      return new TitleBlock(ProviderStatus.ok, title);
    }

    public static TitleBlock failed() {
      return new TitleBlock(ProviderStatus.failed, null);
    }
  }
}
