package com.yris.admin.cowatchbot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.cowatchbot.exception.CowatchBotException;
import com.yris.admin.cowatchbot.service.moderation.ModerationFixtures;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/** 설정 값 검사(SPEC-FDH-307-admin-be §3.2 값 열) — 처음 어긋난 하나, 표의 위에서 아래 순서. */
class CowatchBotSettingsValidatorTest {

  private static final CatalogTitle T = CatalogFixtures.attackOnTitan();
  private static final CatalogTitle F = CatalogFixtures.frieren();

  private static String forbidden;

  private final CowatchBotSettingsValidator validator =
      new CowatchBotSettingsValidator(
          ModerationFixtures.moderator(), ModerationFixtures.forbiddenWords());

  @BeforeAll
  static void loadForbiddenWord() throws IOException {
    forbidden = firstForbiddenWord();
  }

  /** 설정 S — T S1E1~S4E35, 「진격의 거인 정주행」, 다시 열기 켬, 앞당김 0, 대기 안내 기본값. */
  private static BotSettings s() {
    return new BotSettings(
        CatalogFixtures.T,
        CatalogFixtures.T_S1E1,
        CatalogFixtures.T_S4E35,
        "진격의 거인 정주행",
        true,
        0,
        BotSettings.WaitNotice.DEFAULT,
        Provider.NETFLIX);
  }

  private static BotSettings range(long title, long start, long end) {
    BotSettings base = s();
    return new BotSettings(
        title,
        start,
        end,
        base.roomTitle(),
        true,
        base.endTrimSec(),
        base.waitNotice(),
        Provider.NETFLIX);
  }

  private static BotSettings title(String roomTitle) {
    return s().withTexts(roomTitle, s().waitNotice());
  }

  private static BotSettings trim(long endTrimSec) {
    BotSettings base = s();
    return new BotSettings(
        base.cowatchTitleId(),
        base.startCowatchEpisodeId(),
        base.endCowatchEpisodeId(),
        base.roomTitle(),
        true,
        endTrimSec,
        base.waitNotice(),
        Provider.NETFLIX);
  }

  private static BotSettings notice(long leadSec, String next, String last) {
    return s().withTexts(s().roomTitle(), new BotSettings.WaitNotice(leadSec, next, last));
  }

  private BotSettings validate(BotSettings settings, CatalogTitle catalog) {
    return validator.validate(settings, Optional.ofNullable(catalog));
  }

  @Test
  @DisplayName("정상 — 설정 S 는 통과하고 그대로 돌아온다")
  void passes() {
    assertThat(validate(s(), T)).isEqualTo(s());
  }

  @Test
  @DisplayName("케이스 35·36(값 부분) — 비공개·없는 작품은 TITLE_NOT_PUBLISHED")
  void titleNotPublished() {
    assertInvalid(
        () -> validate(range(CatalogFixtures.H, 90, 90), CatalogFixtures.haikyu()),
        "cowatchTitleId",
        "TITLE_NOT_PUBLISHED");
    assertInvalid(() -> validate(range(999, 1, 1), null), "cowatchTitleId", "TITLE_NOT_PUBLISHED");
  }

  @Test
  @DisplayName("케이스 37 — 시작이 다른 작품 회차(F S1E1)면 startCowatchEpisodeId · EPISODE_NOT_IN_TITLE")
  void startEpisodeOfAnotherTitle() {
    assertInvalid(
        () ->
            validate(range(CatalogFixtures.T, CatalogFixtures.F_S1E1, CatalogFixtures.T_S4E35), T),
        "startCowatchEpisodeId",
        "EPISODE_NOT_IN_TITLE");
    assertInvalid(
        () -> validate(range(CatalogFixtures.T, CatalogFixtures.T_S1E1, 999_999), T),
        "endCowatchEpisodeId",
        "EPISODE_NOT_IN_TITLE");
  }

  @Test
  @DisplayName("케이스 39 — T S2E1~S1E1 은 endCowatchEpisodeId · RANGE_REVERSED")
  void rangeReversed() {
    assertInvalid(
        () -> validate(range(CatalogFixtures.T, CatalogFixtures.T_S2E1, CatalogFixtures.T_S1E1), T),
        "endCowatchEpisodeId",
        "RANGE_REVERSED");
  }

  @Test
  @DisplayName("케이스 40 — F S1E2~S1E3 은 startCowatchEpisodeId · START_EPISODE_UNLINKED")
  void startUnlinked() {
    assertInvalid(
        () -> validate(range(CatalogFixtures.F, CatalogFixtures.F_S1E2, CatalogFixtures.F_S1E3), F),
        "startCowatchEpisodeId",
        "START_EPISODE_UNLINKED");
  }

  @Test
  @DisplayName("케이스 41(계산 부분) — F S1E1~S1E3 은 통과하고 링크 있는 회차는 2, T 전체는 94")
  void playableCount() {
    validate(range(CatalogFixtures.F, CatalogFixtures.F_S1E1, CatalogFixtures.F_S1E3), F);
    assertThat(F.playableCount(CatalogFixtures.F_S1E1, CatalogFixtures.F_S1E3, Provider.NETFLIX))
        .isEqualTo(2);
    assertThat(T.playableCount(CatalogFixtures.T_S1E1, CatalogFixtures.T_S4E35, Provider.NETFLIX))
        .isEqualTo(94);
    assertThat(T.episodes()).hasSize(94);
  }

  @Test
  @DisplayName("케이스 42 — 제목 길이: 공백만·51자·이모지 51개는 ROOM_TITLE_LENGTH, 50자·이모지 50개는 통과")
  void titleLength() {
    String emoji = "😀";
    assertInvalid(() -> validate(title("   "), T), "roomTitle", "ROOM_TITLE_LENGTH");
    assertThat(validate(title("가".repeat(50)), T).roomTitle()).hasSize(50);
    assertInvalid(() -> validate(title("가".repeat(51)), T), "roomTitle", "ROOM_TITLE_LENGTH");
    assertThat(validate(title(emoji.repeat(50)), T).roomTitle()).isEqualTo(emoji.repeat(50));
    assertInvalid(() -> validate(title(emoji.repeat(51)), T), "roomTitle", "ROOM_TITLE_LENGTH");
  }

  @Test
  @DisplayName("케이스 43 — 제목 앞뒤 공백을 걷은 값이 결과다")
  void titleStripped() {
    assertThat(validate(title("  진격 정주행 "), T).roomTitle()).isEqualTo("진격 정주행");
  }

  @Test
  @DisplayName("케이스 44 — 줄 바꿈·제어 문자·U+2028 은 ROOM_TITLE_CHARS")
  void titleChars() {
    for (String raw : new String[] {"진격\n정주행", "\u0007a", "a b"}) {
      assertInvalid(() -> validate(title(raw), T), "roomTitle", "ROOM_TITLE_CHARS");
    }
  }

  @Test
  @DisplayName("케이스 45 — 금칙어가 든 제목은 ROOM_TITLE_REJECTED, 응답에 그 낱말이 없다")
  void titleForbidden() {
    assertThatThrownBy(() -> validate(title("정주행 " + forbidden), T))
        .isInstanceOf(CowatchBotException.class)
        .satisfies(
            thrown -> {
              CowatchBotException exception = (CowatchBotException) thrown;
              assertThat(exception.getProperties())
                  .isEqualTo(Map.of("field", "roomTitle", "reason", "ROOM_TITLE_REJECTED"));
              assertThat(exception.getMessage()).doesNotContain(forbidden);
            });
  }

  @Test
  @DisplayName("케이스 46 — 숫자가 든 평범한 제목은 통과한다")
  void titleNumbers() {
    validate(title("2018년 정주행"), T);
    validate(title("3기 6화"), T);
  }

  @Test
  @DisplayName("케이스 47 — 앞당김 초 -1·181·10000000000 은 END_TRIM_RANGE, 0·90·180 은 통과")
  void endTrimRange() {
    for (long value : new long[] {-1, 181, 10_000_000_000L, Long.MAX_VALUE, Long.MIN_VALUE}) {
      assertInvalid(() -> validate(trim(value), T), "endTrimSec", "END_TRIM_RANGE");
    }
    for (long value : new long[] {0, 90, 180}) {
      assertThat(validate(trim(value), T).endTrimSec()).isEqualTo(value);
    }
  }

  @Test
  @DisplayName("케이스 49 — 안내 초 9·601 은 NOTICE_LEAD_RANGE, 10·120·600 은 통과")
  void leadRange() {
    for (long value : new long[] {9, 601}) {
      assertInvalid(
          () -> validate(notice(value, "곧", "끝"), T), "waitNotice.leadSec", "NOTICE_LEAD_RANGE");
    }
    for (long value : new long[] {10, 120, 600}) {
      assertThat(validate(notice(value, "곧", "끝"), T).waitNotice().leadSec()).isEqualTo(value);
    }
  }

  @Test
  @DisplayName("케이스 51(검사 부분) — 빈 문구·공백만은 통과하고 빈 값이 된다")
  void emptyNotice() {
    assertThat(validate(notice(120, "", "끝"), T).waitNotice().nextEpisodeText()).isEmpty();
    assertThat(validate(notice(120, "   ", "끝"), T).waitNotice().nextEpisodeText()).isEmpty();
  }

  @Test
  @DisplayName("케이스 52 — 문구 앞뒤 공백을 걷은 값이 결과다")
  void noticeStripped() {
    assertThat(validate(notice(120, "  곧 넘어가요 ", "끝"), T).waitNotice().nextEpisodeText())
        .isEqualTo("곧 넘어가요");
  }

  @Test
  @DisplayName("케이스 53 — 문구 200자·이모지 200개는 통과, 201자는 NOTICE_TEXT_LENGTH")
  void noticeLength() {
    String emoji = "😀";
    validate(notice(120, "가".repeat(200), "끝"), T);
    validate(notice(120, emoji.repeat(200), "끝"), T);
    assertInvalid(
        () -> validate(notice(120, "가".repeat(201), "끝"), T),
        "waitNotice.nextEpisodeText",
        "NOTICE_TEXT_LENGTH");
  }

  @Test
  @DisplayName("케이스 54 — 문구 줄 바꿈·끝의 U+2028·제어 문자는 NOTICE_TEXT_CHARS")
  void noticeChars() {
    for (String raw : new String[] {"곧\n넘어가요", "a ", "\u0007"}) {
      assertInvalid(
          () -> validate(notice(120, raw, "끝"), T),
          "waitNotice.nextEpisodeText",
          "NOTICE_TEXT_CHARS");
    }
  }

  @Test
  @DisplayName("케이스 55 — 금칙어가 든 마지막 화 문구는 waitNotice.finalEpisodeText · NOTICE_TEXT_REJECTED")
  void noticeForbidden() {
    assertInvalid(
        () -> validate(notice(120, "곧", "끝 " + forbidden), T),
        "waitNotice.finalEpisodeText",
        "NOTICE_TEXT_REJECTED");
  }

  @Test
  @DisplayName("케이스 56 — 작품 H + 제목 51자면 TITLE_NOT_PUBLISHED 하나만")
  void titleFirst() {
    BotSettings settings =
        new BotSettings(
            CatalogFixtures.H,
            90,
            90,
            "가".repeat(51),
            true,
            0,
            BotSettings.WaitNotice.DEFAULT,
            Provider.NETFLIX);
    assertInvalid(
        () -> validate(settings, CatalogFixtures.haikyu()),
        "cowatchTitleId",
        "TITLE_NOT_PUBLISHED");
  }

  @Test
  @DisplayName("케이스 57 — 뒤 칸 순서: 제목 → 앞당김 → 안내 초 → 다음 화 → 마지막 화")
  void laterFieldsOrder() {
    BotSettings one = trim(181).withTexts("정주행 " + forbidden, BotSettings.WaitNotice.DEFAULT);
    assertInvalid(() -> validate(one, T), "roomTitle", "ROOM_TITLE_REJECTED");

    BotSettings two = trim(181).withTexts(s().roomTitle(), new BotSettings.WaitNotice(9, "곧", "끝"));
    assertInvalid(() -> validate(two, T), "endTrimSec", "END_TRIM_RANGE");

    assertInvalid(
        () -> validate(notice(9, "가".repeat(201), "끝"), T),
        "waitNotice.leadSec",
        "NOTICE_LEAD_RANGE");

    assertInvalid(
        () -> validate(notice(120, "곧 " + forbidden, "가".repeat(201)), T),
        "waitNotice.nextEpisodeText",
        "NOTICE_TEXT_REJECTED");
  }

  @Test
  @DisplayName("케이스 61 — 금칙어 0개로 만들면 IllegalStateException(기동 실패)")
  void emptyListFailsStartup() {
    assertThatThrownBy(
            () ->
                new CowatchBotSettingsValidator(
                    ModerationFixtures.moderator(), ModerationFixtures.emptyForbiddenWords()))
        .isInstanceOf(IllegalStateException.class);
  }

  private static void assertInvalid(Runnable call, String field, String reason) {
    assertThatThrownBy(call::run)
        .isInstanceOf(CowatchBotException.class)
        .satisfies(
            thrown ->
                assertThat(((CowatchBotException) thrown).getProperties())
                    .isEqualTo(Map.of("field", field, "reason", reason)));
  }

  /** 운영 목록의 첫 금칙어 — 테스트에 낱말을 적어 두지 않는다. */
  private static String firstForbiddenWord() throws IOException {
    try (InputStream in =
        new ClassPathResource("cowatchbot/moderation/forbidden-words.txt").getInputStream()) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8)
          .lines()
          .map(String::strip)
          .filter(line -> !line.isEmpty() && !line.startsWith("#"))
          .findFirst()
          .orElseThrow();
    }
  }
}
