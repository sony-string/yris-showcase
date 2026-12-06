package com.yris.admin.cowatchbot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.yris.admin.cowatchbot.dto.interdomain.result.CowatchBotDetailResult;
import com.yris.admin.cowatchbot.dto.interdomain.result.CowatchBotEventsResult;
import com.yris.admin.cowatchbot.dto.interdomain.result.CowatchBotServerResult;
import com.yris.admin.cowatchbot.dto.interdomain.result.CowatchBotSummaryResult;
import com.yris.admin.cowatchbot.service.CowatchBotResponseAssembler.SupervisedBot;
import com.yris.admin.member.dto.interdomain.result.MemberProfileResult;
import com.yris.admin.member.service.MemberReader;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 감독 응답 조립(SPEC-FDH-307-admin-be §3.7) — 모양 검사와 이름 붙이기. */
@ExtendWith(OutputCaptureExtension.class)
class CowatchBotResponseAssemblerTest {

  static final JsonMapper JSON = JsonMapper.builder().build();
  static final UUID A = UUID.fromString("0199a4e7-0000-7000-8000-000000005d07");
  static final UUID X = UUID.fromString("5f0c2b1e-0000-7000-8000-00000000000f");

  private final MemberReader memberReader = mock(MemberReader.class);
  private final CowatchBotCatalogReader catalogReader = mock(CowatchBotCatalogReader.class);
  private final CowatchBotResponseAssembler assembler =
      new CowatchBotResponseAssembler(memberReader, catalogReader);

  /** 감독 봇 X — 계정 A, 설정 S, 실행 칸은 {@code run} JSON 원문. */
  static String botJson(String run) {
    return """
        {"botId":"%s","userUid":"%s",
         "settings":{"cowatchTitleId":3,"startCowatchEpisodeId":49,"endCowatchEpisodeId":2233,
           "roomTitle":"진격의 거인 정주행","reopenAfterFinal":true,"endTrimSec":0,
           "waitNotice":{"leadSec":120,"nextEpisodeText":"곧","finalEpisodeText":"끝"}},
         "configVersion":3,"createdAt":"2026-10-21T08:00:00.000Z","createdBy":"admin-example",
         "updatedAt":"2026-10-21T08:30:00.000Z","updatedBy":"admin-example","run":%s}
        """
        .formatted(X, A, run);
  }

  static final String RUNNING_RUN =
      """
      {"status":"RUNNING","connection":"CONNECTED","endReason":null,
       "startedAt":"2026-10-21T08:38:00.000Z","endedAt":null,"lastReportAt":"2026-10-21T09:00:00.000Z",
       "configVersion":3,"pendingConfigVersion":4,
       "room":{"roomId":"r_01a1","roomTitle":"진격의 거인 정주행","roomOpenedAt":"2026-10-21T08:38:05.000Z"},
       "episode":{"cowatchEpisodeId":55,"seasonNumber":1,"episodeNumber":7},
       "nextEpisode":{"cowatchEpisodeId":56,"seasonNumber":1,"episodeNumber":8},
       "positionMs":750000,"episodeLengthMs":1560000,"viewerCount":3,"roundIndex":7,"roundTotal":94}
      """;

  static JsonNode json(String raw) {
    return JSON.readTree(raw);
  }

  @BeforeEach
  void names() {
    when(memberReader.findProfiles(any()))
        .thenReturn(
            List.of(
                new MemberProfileResult(
                    A, "진격봇", "004213", Instant.parse("2026-09-21T00:00:00Z"), false)));
    when(catalogReader.loadAll(any()))
        .thenReturn(Map.of(CatalogFixtures.T, CatalogFixtures.attackOnTitan()));
  }

  private CowatchBotSummaryResult summaryOf(String run) {
    SupervisedBot bot = assembler.bot(json(botJson(run))).orElseThrow();
    return assembler.summary(bot, assembler.namesForQuery(List.of(bot)));
  }

  @Test
  @DisplayName("케이스 68(조립 부분) — 운영 중 진행 칸 그대로, 회차 둘에 작품 DB 이름을 붙인다")
  void progressRunning() {
    CowatchBotSummaryResult.Progress progress = summaryOf(RUNNING_RUN).run().progress();

    assertThat(progress.roomId().asString()).isEqualTo("r_01a1");
    assertThat(progress.roomOpenedAt().asString()).isEqualTo("2026-10-21T08:38:05.000Z");
    assertThat(progress.episode().cowatchEpisodeId().asLong()).isEqualTo(55);
    assertThat(progress.episode().titleKo()).isEqualTo("S1E7 화");
    assertThat(progress.nextEpisode().titleKo()).isEqualTo("S1E8 화");
    assertThat(progress.positionMs().asLong()).isEqualTo(750_000);
    assertThat(progress.episodeLengthMs().asLong()).isEqualTo(1_560_000);
    assertThat(progress.viewerCount().asInt()).isEqualTo(3);
    assertThat(progress.roundIndex().asInt()).isEqualTo(7);
    assertThat(progress.roundTotal().asInt()).isEqualTo(94);
    assertThat(progress.connection()).isEqualTo("CONNECTED");
  }

  @Test
  @DisplayName("케이스 69 — OPENING·room null / RUNNING·room null / OFF 는 셋 다 progress null")
  void progressAbsent() {
    String opening =
        "{\"status\":\"OPENING\",\"room\":null,\"episode\":null,\"startedAt\":\"2026-10-21T08:38:00Z\"}";
    String runningNoRoom =
        "{\"status\":\"RUNNING\",\"room\":null,\"episode\":{\"cowatchEpisodeId\":55,"
            + "\"seasonNumber\":1,\"episodeNumber\":7}}";
    String off =
        "{\"status\":\"OFF\",\"endReason\":\"ADMIN\",\"endedAt\":\"2026-10-21T09:00:00Z\"}";

    for (String run : new String[] {opening, runningNoRoom, off}) {
      assertThat(summaryOf(run).run().progress()).as(run).isNull();
    }
  }

  @Test
  @DisplayName("케이스 74 — run 의 사유·시각·버전 칸은 감독 값 그대로")
  void runFieldsVerbatim() {
    String run =
        """
        {"status":"OFF","endReason":"ADMIN","startedAt":"2026-10-21T08:38:00.000Z",
         "endedAt":"2026-10-21T09:10:00.000Z","lastReportAt":"2026-10-21T09:09:40.000Z",
         "configVersion":3,"pendingConfigVersion":4}
        """;

    CowatchBotSummaryResult.Run result = summaryOf(run).run();

    assertThat(result.status()).isEqualTo("OFF");
    assertThat(result.endReason()).isEqualTo("ADMIN");
    assertThat(result.startedAt().asString()).isEqualTo("2026-10-21T08:38:00.000Z");
    assertThat(result.endedAt().asString()).isEqualTo("2026-10-21T09:10:00.000Z");
    assertThat(result.lastReportAt().asString()).isEqualTo("2026-10-21T09:09:40.000Z");
    assertThat(result.configVersion().asInt()).isEqualTo(3);
    assertThat(result.pendingConfigVersion().asInt()).isEqualTo(4);
  }

  @Test
  @DisplayName("케이스 75 — 감독 시각은 UTC ISO 문자열 그대로, 닉네임 코드는 6자리 \"004213\"")
  void timesAndCode() {
    String run = "{\"status\":\"OPENING\",\"startedAt\":\"2026-10-21T08:38:00Z\"}";

    CowatchBotSummaryResult summary = summaryOf(run);

    assertThat(summary.run().startedAt().asString()).isEqualTo("2026-10-21T08:38:00Z");
    assertThat(summary.account().nicknameCode()).isEqualTo("004213");
    assertThat(summary.account().nickname()).isEqualTo("진격봇");
    assertThat(summary.title().titleKo()).isEqualTo("진격의 거인");
    assertThat(summary.playableCount()).isEqualTo(94);
    assertThat(summary.range().start().seasonNumber().asInt()).isEqualTo(1);
    assertThat(summary.range().end().episodeNumber().asInt()).isEqualTo(35);
  }

  @Test
  @DisplayName("케이스 76(조립 부분) — 상세 추가 칸은 감독 Bot 의 설정·버전·만든/바꾼 시각과 어드민")
  void detailFields() {
    SupervisedBot bot = assembler.bot(json(botJson(RUNNING_RUN))).orElseThrow();
    CowatchBotDetailResult detail =
        assembler.detail(
            new CowatchBotServerResult(true, "i-1", "2026-10-21T08:00:00.000Z"),
            bot,
            assembler.namesForQuery(List.of(bot)));

    assertThat(detail.settings().roomTitle()).isEqualTo("진격의 거인 정주행");
    assertThat(detail.settings().waitNotice().leadSec()).isEqualTo(120);
    assertThat(detail.configVersion()).isEqualTo(3);
    assertThat(detail.createdBy().asString()).isEqualTo("admin-example");
    assertThat(detail.updatedAt().asString()).isEqualTo("2026-10-21T08:30:00.000Z");
    assertThat(bot.settingsRaw()).isEqualTo(json(botJson(RUNNING_RUN)).get("settings"));
  }

  @Test
  @DisplayName(
      "편성 봇 — 감독 settings 의 schedule 은 모양 검사가 읽지 않고 어드민 응답 settings 에도 싣지 않는다(화면 strictObject)")
  void scheduleNotExposed() {
    ObjectNode raw = (ObjectNode) json(botJson(RUNNING_RUN));
    ((ObjectNode) raw.get("settings"))
        .set(
            "schedule",
            json(
                """
                {"slotId":"0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a","startsAt":"2026-10-28T12:00:00Z",
                 "endsAt":"2026-10-28T12:52:00Z","joinNoticeText":"{time}에 시작해요."}
                """));

    SupervisedBot bot = assembler.bot(raw).orElseThrow();
    CowatchBotDetailResult detail =
        assembler.detail(
            new CowatchBotServerResult(true, "i-1", "2026-10-21T08:00:00.000Z"),
            bot,
            assembler.namesForQuery(List.of(bot)));

    assertThat(JSON.writeValueAsString(detail.settings())).doesNotContain("schedule");
    assertThat(JSON.writeValueAsString(detail.summary())).doesNotContain("schedule");
  }

  @Test
  @DisplayName("케이스 87 — BOT_ENDED 기록의 detail 은 그대로")
  void endedRecordVerbatim() {
    JsonNode record =
        json(
            """
            {"seq":37,"type":"BOT_ENDED","occurredAt":"2026-10-21T09:10:00.000Z",
             "detail":{"reason":"CRASHED","cause":null,"exitCode":null,"signal":"SIGKILL"}}
            """);

    CowatchBotEventsResult.Event event = assembler.event(X, record).orElseThrow();

    assertThat(event.seq()).isEqualTo(37);
    assertThat(event.type()).isEqualTo("BOT_ENDED");
    assertThat(event.occurredAt()).isEqualTo("2026-10-21T09:10:00.000Z");
    assertThat(event.detail())
        .isEqualTo(
            json(
                "{\"reason\":\"CRASHED\",\"cause\":null,\"exitCode\":null,\"signal\":\"SIGKILL\"}"));
  }

  @Test
  @DisplayName("모양 검사(봇) — 어긋난 칸 이름만 ERROR 로그에 남기고 뺀다")
  void botShape(CapturedOutput output) {
    Map<String, String> broken =
        Map.of(
            "run.endReason", "{\"status\":\"OFF\",\"endReason\":\"NETWORK_LOST\"}",
            "run.status", "{\"status\":\"PAUSED\"}",
            "run.connection", "{\"status\":\"RUNNING\",\"connection\":\"FLAKY\"}");
    broken.forEach(
        (field, run) -> {
          int before = output.getAll().length();
          assertThat(assembler.bot(json(botJson(run)))).as(field).isEmpty();
          assertThat(output.getAll().substring(before))
              .contains("ERROR")
              .contains("botId=" + X)
              .contains("field=" + field)
              .doesNotContain("진격의 거인 정주행");
        });

    assertThat(assembler.bot(json(botJson("{\"status\":\"OFF\"}")))).isEmpty();
    ObjectNode noTrim = (ObjectNode) json(botJson(RUNNING_RUN));
    ((ObjectNode) noTrim.get("settings")).remove("endTrimSec");
    assertThat(assembler.bot(noTrim)).isEmpty();
    assertThat(output.getAll()).contains("field=settings.endTrimSec");
    ObjectNode version = (ObjectNode) json(botJson(RUNNING_RUN));
    version.put("configVersion", 0);
    assertThat(assembler.bot(version)).isEmpty();
    ObjectNode badUid = (ObjectNode) json(botJson(RUNNING_RUN));
    badUid.put("userUid", "x");
    assertThat(assembler.bot(badUid)).isEmpty();
  }

  @Test
  @DisplayName("모양 검사(기록) — seq·type·occurredAt·detail(null 포함)이 어긋나면 뺀다")
  void recordShape(CapturedOutput output) {
    String[] broken = {
      "{\"seq\":0,\"type\":\"ROOM_OPENED\",\"occurredAt\":\"2026-10-21T09:10:00Z\",\"detail\":{}}",
      "{\"seq\":1,\"type\":\"X\",\"occurredAt\":\"2026-10-21T09:10:00Z\",\"detail\":{}}",
      "{\"seq\":1,\"type\":\"ROOM_OPENED\",\"occurredAt\":\"어제\",\"detail\":{}}",
      "{\"seq\":1,\"type\":\"ROOM_OPENED\",\"occurredAt\":\"2026-10-21T09:10:00Z\",\"detail\":null}"
    };
    for (String record : broken) {
      assertThat(assembler.event(X, json(record))).as(record).isEmpty();
    }
    assertThat(output.getAll()).contains("field=detail").contains("botId=" + X);
  }

  @Test
  @DisplayName("케이스 31·70(조립 부분) — 작품이 없으면 이름·회차 번호 null, id 그대로, playableCount 0")
  void missingCatalog() {
    when(catalogReader.loadAll(any())).thenReturn(Map.of());
    when(memberReader.findProfiles(any())).thenReturn(List.of());

    CowatchBotSummaryResult summary = summaryOf(RUNNING_RUN);

    assertThat(summary.title().titleKo()).isNull();
    assertThat(summary.range().start().cowatchEpisodeId().asLong()).isEqualTo(49);
    assertThat(summary.range().start().seasonNumber().isNull()).isTrue();
    assertThat(summary.range().end().episodeNumber().isNull()).isTrue();
    assertThat(summary.range().end().titleKo()).isNull();
    assertThat(summary.playableCount()).isZero();
    assertThat(summary.account().uid()).isEqualTo(A);
    assertThat(summary.account().nickname()).isNull();
    assertThat(summary.run().progress().episode().titleKo()).isNull();
  }
}
