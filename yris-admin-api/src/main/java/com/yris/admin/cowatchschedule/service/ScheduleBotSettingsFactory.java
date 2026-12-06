package com.yris.admin.cowatchschedule.service;

import com.yris.admin.common.config.CowatchScheduleProperties;
import com.yris.admin.cowatchbot.service.BotSettings;
import com.yris.admin.cowatchbot.service.CatalogTitle;
import com.yris.admin.cowatchbot.service.CowatchBotCatalogReader;
import com.yris.admin.cowatchbot.service.CowatchBotSettingsValidator;
import com.yris.admin.cowatchbot.service.ScheduledBotSettings;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * 편성 봇 설정 — 편성 한 칸을 시계 봇 설정으로 바꾸고 어드민 봇 추가와 같은 값 검사({@link CowatchBotSettingsValidator})를 지난다.
 *
 * <p>편성 봇은 그 범위를 한 번만 튼다: 다시 열기 끔 · 앞당김 0초 · 회차 끝 대기 안내 없음(빈 글은 보내지 않는다 — SD-17). 안내 초 {@value
 * #NOTICE_LEAD_SEC}는 글이 비어 쓰이지 않지만 값 규칙(10~600)을 지나는 값이다. 시작 전 안내는 {@code schedule.joinNoticeText}가
 * 맡는다.
 */
@Component
public class ScheduleBotSettingsFactory {

  static final long NOTICE_LEAD_SEC = 60;

  /** 회차 끝 대기 안내 — 다음 화·마지막 화 모두 보내지 않는다. */
  static final BotSettings.WaitNotice NO_WAIT_NOTICE =
      new BotSettings.WaitNotice(NOTICE_LEAD_SEC, "", "");

  private final CowatchBotCatalogReader catalogReader;
  private final CowatchBotSettingsValidator validator;
  private final CowatchScheduleProperties properties;

  public ScheduleBotSettingsFactory(
      CowatchBotCatalogReader catalogReader,
      CowatchBotSettingsValidator validator,
      CowatchScheduleProperties properties) {
    this.catalogReader = catalogReader;
    this.validator = validator;
    this.properties = properties;
  }

  /**
   * 작품 읽기 → 방 제목 → 값 검사 → {@code schedule}.
   *
   * @throws com.yris.admin.common.exception.YrisException 값 검사 실패(작품 비공개·회차 없음·제목 금칙어 등 — 422 와 같은
   *     사유)
   */
  public ScheduledBotSettings build(DispatchSlot slot) {
    Optional<CatalogTitle> catalog = catalogReader.load(slot.cowatchTitleId());
    String roomTitle =
        ScheduleRoomTitle.of(
            slot.startsAt(),
            catalog.orElse(null),
            slot.startCowatchEpisodeId(),
            slot.endCowatchEpisodeId());
    BotSettings settings =
        validator.validate(
            new BotSettings(
                slot.cowatchTitleId(),
                slot.startCowatchEpisodeId(),
                slot.endCowatchEpisodeId(),
                roomTitle,
                false,
                0,
                NO_WAIT_NOTICE,
                slot.provider()),
            catalog);
    return ScheduledBotSettings.of(
        settings,
        new ScheduledBotSettings.Schedule(
            slot.id().toString(),
            slot.startsAt().toString(),
            slot.endsAt().toString(),
            properties.joinNoticeText()));
  }
}
