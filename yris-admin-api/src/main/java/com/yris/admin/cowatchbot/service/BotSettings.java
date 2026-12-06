package com.yris.admin.cowatchbot.service;

import com.yris.admin.crossdb.cowatch.entity.Provider;

/**
 * 형식 검사를 지난 봇 설정 — 본문·감독 {@code settings} 칸(ARCH §5 ① 공통 조각)을 타입대로 든다.
 *
 * <p>감독 요청 본문에 이 record 를 그대로 직렬화한다 — 칸 이름이 계약이다. 정수 칸은 범위를 보기 전 값이라 {@code long}이다: JSON 정수가
 * {@code long}을 넘으면 부호대로 {@link Long#MIN_VALUE}·{@link Long#MAX_VALUE}로 접어 값 검사에서 범위 밖으로 걸린다(SPEC
 * §3.2 「크기와 관계없이 422」).
 *
 * @param endTrimSec 회차 끝 앞당김 초 — 값 규칙 0~180
 * @param waitNotice 대기 안내 채팅({@code settings.waitNotice})
 * @param provider 방 OTT {@code NETFLIX}·{@code TVING}·{@code COUPANG_PLAY}(SPEC-FDH-409-admin §3.6)
 *     — 요청에서 칸이 없거나 null이면 null로 읽고 흐름이 채운다(만들기 {@code NETFLIX}, 바꾸기 그 봇의 지금 값). 감독 본문에는 늘 싣는다
 */
public record BotSettings(
    long cowatchTitleId,
    long startCowatchEpisodeId,
    long endCowatchEpisodeId,
    String roomTitle,
    boolean reopenAfterFinal,
    long endTrimSec,
    WaitNotice waitNotice,
    Provider provider) {

  /**
   * 대기 안내 채팅 — 빈 글은 보내지 않는다(SD-17).
   *
   * @param leadSec 회차 끝 몇 초 전에 보내나 — 값 규칙 10~600
   * @param nextEpisodeText 다음 화가 있을 때 보내는 글
   * @param finalEpisodeText 마지막 화일 때 보내는 글
   */
  public record WaitNotice(long leadSec, String nextEpisodeText, String finalEpisodeText) {

    /**
     * {@code settings.waitNotice}가 없거나 null 일 때 채우는 값(SPEC §3.3 · SD-16·SD-18). 화면 입력 칸 기본값과 같은 글자다
     * — 여기 한 곳에 둔다.
     */
    public static final WaitNotice DEFAULT =
        new WaitNotice(120, "곧 다음 화가 시작돼요. 잠시만 기다려 주세요!", "마지막 화예요. 곧 방이 닫히고 로비에 처음부터 새 방이 열려요.");
  }

  /** 제목·안내 글만 바꾼 사본 — 검사가 걷은 값을 담는다. */
  public BotSettings withTexts(String title, WaitNotice notice) {
    return new BotSettings(
        cowatchTitleId,
        startCowatchEpisodeId,
        endCowatchEpisodeId,
        title,
        reopenAfterFinal,
        endTrimSec,
        notice,
        provider);
  }

  /** OTT만 바꾼 사본 — 흐름이 빈 칸을 채운다. */
  public BotSettings withProvider(Provider resolved) {
    return new BotSettings(
        cowatchTitleId,
        startCowatchEpisodeId,
        endCowatchEpisodeId,
        roomTitle,
        reopenAfterFinal,
        endTrimSec,
        waitNotice,
        resolved);
  }
}
