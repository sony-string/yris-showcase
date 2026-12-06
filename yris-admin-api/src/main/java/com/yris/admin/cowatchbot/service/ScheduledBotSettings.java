package com.yris.admin.cowatchbot.service;

import com.yris.admin.crossdb.cowatch.entity.Provider;

/**
 * 편성 봇의 감독 {@code settings} — {@link BotSettings} 7칸에 {@code schedule} 하나를 더한다(편성표 ④ —
 * cowatch-bot#6).
 *
 * <p><strong>감독에 보내기만 하는 타입이다.</strong> 어드민 응답(목록·상세·기록)은 {@link BotSettings}로 조립하고, 어드민 웹이 그 응답을
 * {@code z.strictObject}로 읽으므로 칸이 하나라도 늘면 화면이 깨진다. 그래서 {@link BotSettings}에 칸을 더하지 않고 이 타입을 따로 둔다.
 * 감독이 돌려준 봇 {@code settings.schedule}은 모양 검사({@code CowatchBotRequestValidator#storedSettings})가 읽지
 * 않는다.
 *
 * <p>칸 이름과 순서가 계약이다 — 이 record 를 그대로 직렬화한다. 어드민의 설정 바꾸기({@code PUT settings})는 7칸만 보내고, 감독은 그때
 * {@code schedule}을 그대로 둔다.
 *
 * @param schedule 편성 — 봇이 시작 시각까지 기다리고 입장 안내를 보내는 재료
 * @param provider 방 OTT — 편성 칸의 {@code provider}(SPEC-FDH-409-admin §3.6)
 */
public record ScheduledBotSettings(
    long cowatchTitleId,
    long startCowatchEpisodeId,
    long endCowatchEpisodeId,
    String roomTitle,
    boolean reopenAfterFinal,
    long endTrimSec,
    BotSettings.WaitNotice waitNotice,
    Schedule schedule,
    Provider provider) {

  /** 검사를 지난 7칸과 편성. */
  public static ScheduledBotSettings of(BotSettings settings, Schedule schedule) {
    return new ScheduledBotSettings(
        settings.cowatchTitleId(),
        settings.startCowatchEpisodeId(),
        settings.endCowatchEpisodeId(),
        settings.roomTitle(),
        settings.reopenAfterFinal(),
        settings.endTrimSec(),
        settings.waitNotice(),
        schedule,
        settings.provider());
  }

  /**
   * 감독 {@code settings.schedule}(고정 계약).
   *
   * @param slotId 편성 ID — 봇이 방 만들기 {@code scheduleSlotId}로 싣는다
   * @param startsAt 시작 시각 — ISO-8601 UTC({@code Z}) 문자열
   * @param endsAt 끝 시각 — 같은 꼴
   * @param joinNoticeText 입장 안내 글 — {@code {time}}·{@code {remaining}}·{@code {minutes}}는 봇이 채운다
   */
  public record Schedule(String slotId, String startsAt, String endsAt, String joinNoticeText) {}
}
