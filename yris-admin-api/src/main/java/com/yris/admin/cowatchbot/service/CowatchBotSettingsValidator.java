package com.yris.admin.cowatchbot.service;

import com.yris.admin.cowatchbot.exception.CowatchBotException;
import com.yris.admin.cowatchbot.service.moderation.ForbiddenWordList;
import com.yris.admin.cowatchbot.service.moderation.RoomTitleModerator;
import com.yris.admin.cowatchbot.service.moderation.Verdict;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 봇 설정 값 검사(SPEC-FDH-307-admin-be §3.2 값 열 · FR-3 · LD-17) — 처음 어긋난 하나만 422 {@code
 * cowatch-bot-settings-invalid}로 낸다.
 *
 * <p>순서가 계약이다(§3.2 표의 위에서 아래): 작품 공개 → 시작·끝 회차 소속 → 범위 순서 → 시작 회차 링크 → 제목 길이 → 제목 문자 → 제목 금칙어 → 앞당김
 * 초(0~180) → 안내 초(10~600) → 다음 화 안내(길이 → 문자 → 금칙어) → 마지막 화 안내(같은 순서). 제목 형식과 금칙어는 방 만들기와 같은
 * 규칙이다(FDH-252 SD-5) — 금칙어는 cowatch-api 판정기의 사본을 쓴다. 최종 판정은 봇 서버가 방을 만들 때 cowatch-api 가 한 번 더 한다.
 *
 * <p>대기 안내 글은 앞뒤 공백을 걷은 0~200자(코드 포인트)다. 빈 값은 「보내지 않음」이라 금칙어를 보지 않는다(SD-17). 200자는 cowatch-api 채팅
 * 본문 상한과 같다.
 */
@Component
public class CowatchBotSettingsValidator {

  public static final int TITLE_MAX_LENGTH = 50;
  static final int NOTICE_TEXT_MAX_LENGTH = 200;
  static final long END_TRIM_MIN_SEC = 0;
  static final long END_TRIM_MAX_SEC = 180;
  static final long NOTICE_LEAD_MIN_SEC = 10;
  static final long NOTICE_LEAD_MAX_SEC = 600;

  static final String NEXT_NOTICE_FIELD = "waitNotice.nextEpisodeText";
  static final String FINAL_NOTICE_FIELD = "waitNotice.finalEpisodeText";

  private static final Logger LOG = LoggerFactory.getLogger(CowatchBotSettingsValidator.class);

  private final RoomTitleModerator moderator;

  public CowatchBotSettingsValidator(
      RoomTitleModerator moderator, ForbiddenWordList forbiddenWordList) {
    if (forbiddenWordList.size() == 0) {
      throw new IllegalStateException("방 제목 금칙어 목록이 비었다 — cowatchbot/moderation 리소스를 확인하라");
    }
    this.moderator = moderator;
  }

  /**
   * 검사하고 제목·대기 안내 글을 걷은 설정을 돌려준다 — 감독과 감사에는 이 값을 넘긴다.
   *
   * @param title 작품({@link CowatchBotCatalogReader#load}) — 없거나 지웠으면 비어 있다
   */
  public BotSettings validate(BotSettings settings, Optional<CatalogTitle> title) {
    if (title.isEmpty() || !title.get().published()) {
      throw CowatchBotException.settingsInvalid("cowatchTitleId", "TITLE_NOT_PUBLISHED");
    }
    CatalogTitle catalog = title.get();
    int start = catalog.indexOf(settings.startCowatchEpisodeId());
    if (start < 0) {
      throw CowatchBotException.settingsInvalid("startCowatchEpisodeId", "EPISODE_NOT_IN_TITLE");
    }
    int end = catalog.indexOf(settings.endCowatchEpisodeId());
    if (end < 0) {
      throw CowatchBotException.settingsInvalid("endCowatchEpisodeId", "EPISODE_NOT_IN_TITLE");
    }
    if (start > end) {
      throw CowatchBotException.settingsInvalid("endCowatchEpisodeId", "RANGE_REVERSED");
    }
    // OTT가 비었으면(바꾸기 본문에 칸 없음) 시작 회차 링크는 보지 않는다 — 흐름이 감독에서 지금 OTT를 읽은 뒤 다시 부른다(SPEC-FDH-409-admin
    // §3.6).
    if (settings.provider() != null
        && !catalog.episodes().get(start).hasLink(settings.provider())) {
      throw CowatchBotException.settingsInvalid("startCowatchEpisodeId", "START_EPISODE_UNLINKED");
    }
    String roomTitle = checkTitle(settings.roomTitle());
    if (settings.endTrimSec() < END_TRIM_MIN_SEC || settings.endTrimSec() > END_TRIM_MAX_SEC) {
      throw CowatchBotException.settingsInvalid("endTrimSec", "END_TRIM_RANGE");
    }
    BotSettings.WaitNotice notice = settings.waitNotice();
    if (notice.leadSec() < NOTICE_LEAD_MIN_SEC || notice.leadSec() > NOTICE_LEAD_MAX_SEC) {
      throw CowatchBotException.settingsInvalid("waitNotice.leadSec", "NOTICE_LEAD_RANGE");
    }
    return settings.withTexts(
        roomTitle,
        new BotSettings.WaitNotice(
            notice.leadSec(),
            checkNoticeText(notice.nextEpisodeText(), NEXT_NOTICE_FIELD),
            checkNoticeText(notice.finalEpisodeText(), FINAL_NOTICE_FIELD)));
  }

  /** 제목 — 걷은 값. 길이 → 문자 → 금칙어 순서다. */
  String checkTitle(String raw) {
    String title = raw.strip();
    int length = title.codePointCount(0, title.length());
    if (length < 1 || length > TITLE_MAX_LENGTH) {
      throw CowatchBotException.settingsInvalid("roomTitle", "ROOM_TITLE_LENGTH");
    }
    if (hasForbiddenChars(raw)) {
      throw CowatchBotException.settingsInvalid("roomTitle", "ROOM_TITLE_CHARS");
    }
    Verdict verdict = moderator.check(title);
    if (verdict.rejected()) {
      // 걸린 낱말은 로그에만 — 응답에 실으면 우회 표기를 찾는 탐침이 된다(cowatch-api 와 같은 판단).
      LOG.info("봇 방 제목 금칙어 거절 — matched={}", verdict.matchedWord());
      throw CowatchBotException.settingsInvalid("roomTitle", "ROOM_TITLE_REJECTED");
    }
    return title;
  }

  /** 대기 안내 글 — 걷은 값. 빈 값은 그대로 통과한다(보내지 않음). 길이 → 문자 → 금칙어 순서다. */
  String checkNoticeText(String raw, String field) {
    String text = raw.strip();
    if (text.codePointCount(0, text.length()) > NOTICE_TEXT_MAX_LENGTH) {
      throw CowatchBotException.settingsInvalid(field, "NOTICE_TEXT_LENGTH");
    }
    if (hasForbiddenChars(raw)) {
      throw CowatchBotException.settingsInvalid(field, "NOTICE_TEXT_CHARS");
    }
    if (text.isEmpty()) {
      return text;
    }
    Verdict verdict = moderator.check(text);
    if (verdict.rejected()) {
      LOG.info("봇 대기 안내 금칙어 거절 — field={} matched={}", field, verdict.matchedWord());
      throw CowatchBotException.settingsInvalid(field, "NOTICE_TEXT_REJECTED");
    }
    return text;
  }

  /**
   * 제어 문자(Cc)·줄 구분자(Zl)·문단 구분자(Zp). 앞뒤 공백을 걷기 <strong>전</strong> 원문에서 본다 — {@link String#strip()}은
   * 끝의 U+2028 을 공백으로 걷어 버려 {@code "a\u2028"}이 통과한다(케이스 54). 길이는 걷은 뒤 센다.
   */
  private static boolean hasForbiddenChars(String text) {
    return text.codePoints()
        .anyMatch(
            c -> {
              int type = Character.getType(c);
              return type == Character.CONTROL
                  || type == Character.LINE_SEPARATOR
                  || type == Character.PARAGRAPH_SEPARATOR;
            });
  }
}
