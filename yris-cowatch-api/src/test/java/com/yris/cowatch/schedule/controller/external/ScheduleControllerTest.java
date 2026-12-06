package com.yris.cowatch.schedule.controller.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.asset.AssetProperties;
import com.yris.cowatch.common.asset.AssetUrlFactory;
import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.Episode;
import com.yris.cowatch.common.catalog.Season;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.common.config.JacksonConfig;
import com.yris.cowatch.common.profile.DisplayName;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.schedule.repository.ScheduleSlotRepository;
import com.yris.cowatch.schedule.repository.ScheduleSlotRow;
import com.yris.cowatch.schedule.repository.SlotInsertOutcome;
import com.yris.cowatch.schedule.repository.WeekSlot;
import com.yris.cowatch.schedule.service.ScheduleProperties;
import com.yris.cowatch.schedule.service.ScheduleService;
import com.yris.cowatch.testsupport.TestTokens;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 편성표 REST 경계 — 실제 서비스에 표·작품 조회·닉네임만 가짜로 둔다. 인증 없음 401 → 형식 400 → 시스템 계정 403 순서, 응답 칸 이름, 오프셋 붙은 시작
 * 시각, 성공 200, 회원 취소의 401 → 403 → 404 순서와 빈 200.
 *
 * <p>서비스 시계만 고정한다 — 시계 빈을 두면 토큰 검증도 그 시계를 써서 지금 발급한 시험 토큰이 만료로 보인다.
 */
@WebMvcTest(controllers = ScheduleController.class)
@Import({JacksonConfig.class, ScheduleControllerTest.FixedService.class})
class ScheduleControllerTest {

  /** 2026-10-28(수) 12:10 KST. */
  private static final Instant NOW = Instant.parse("2026-10-28T03:10:00Z");

  private static final UUID USER = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final UUID SLOT = UUID.fromString("0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a");
  private static final UUID ROOM_UID = UUID.fromString("0192b3c4-5d6e-7f80-9a1b-2c3d4e5f6a7b");

  private static final String BODY =
      """
      {"cowatchTitleId": 3,
       "episodeRange": {"startCowatchEpisodeId": 10, "endCowatchEpisodeId": 11},
       "startsAt": "2026-10-28T21:00:00+09:00"}
      """;

  @Autowired private MockMvcTester mvc;
  @MockitoBean private ScheduleSlotRepository slots;
  @MockitoBean private CatalogClient catalog;
  @MockitoBean private DisplayNameResolver displayNames;

  @TestConfiguration
  static class FixedService {

    @Bean
    ScheduleService scheduleService(
        ScheduleSlotRepository slots, CatalogClient catalog, DisplayNameResolver displayNames) {
      return new ScheduleService(
          slots,
          catalog,
          displayNames,
          new AssetUrlFactory(new AssetProperties("https://asset.test")),
          Clock.fixed(NOW, ZoneOffset.UTC),
          new ScheduleProperties(
              Duration.ofMinutes(5),
              Duration.ofMinutes(65),
              Duration.ofHours(1),
              Duration.ofHours(3)));
    }
  }

  @BeforeEach
  void stubs() {
    when(catalog.findSupportedTitle(3))
        .thenReturn(
            Optional.of(
                new SupportedTitle(
                    3,
                    120L,
                    new AnimeTitle("진격의 거인", "Attack on Titan"),
                    "covers/aot.jpg",
                    null,
                    List.of(
                        new Season(
                            1,
                            List.of(
                                new Episode(10, null, 1, "81000101", "u", "OK", 1500),
                                new Episode(11, null, 2, "81000102", "u", "OK", 1620)))))));
    when(slots.insert(any(), any())).thenReturn(SlotInsertOutcome.INSERTED);
    when(displayNames.resolve(anySet()))
        .thenReturn(Map.of(USER, new DisplayName(USER, "이리스", "001234")));
  }

  private MvcTestResult post(String token, String body) {
    var request = mvc.post().uri("/v1/schedule/slots").contentType(MediaType.APPLICATION_JSON);
    if (token != null) {
      request = request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }
    return request.content(body).exchange();
  }

  private MvcTestResult delete(String token, String slotId) {
    var request = mvc.delete().uri("/v1/schedule/slots/{slotId}", slotId);
    if (token != null) {
      request = request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }
    return request.exchange();
  }

  /** 수 21:00 KST 시작 회원 편성 — 잠금 조회에 나온다. */
  private void memberSlot(UUID scheduledBy) {
    Instant startsAt = Instant.parse("2026-10-28T12:00:00Z");
    when(slots.findForUpdate(SLOT))
        .thenReturn(
            Optional.of(
                new WeekSlot(
                    new ScheduleSlotRow(
                        SLOT,
                        Instant.parse("2026-10-25T15:00:00Z"),
                        startsAt,
                        startsAt.plusSeconds(3120),
                        3,
                        10,
                        11,
                        scheduledBy,
                        null,
                        null),
                    null)));
  }

  @Test
  @org.junit.jupiter.api.DisplayName("조회는 토큰 없이 200 — 주 경계와 편성 칸을 계약 이름으로 싣고, 없는 값도 null로 싣는다")
  void listsWithoutToken() {
    Instant startsAt = Instant.parse("2026-10-28T03:00:00Z");
    when(slots.findWeek(
            Instant.parse("2026-10-25T15:00:00Z"), Instant.parse("2026-11-01T15:00:00Z"), NOW))
        .thenReturn(
            List.of(
                new WeekSlot(
                    new ScheduleSlotRow(
                        UUID.fromString("0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a"),
                        Instant.parse("2026-10-25T15:00:00Z"),
                        startsAt,
                        startsAt.plusSeconds(3120),
                        3,
                        10,
                        11,
                        null,
                        ROOM_UID,
                        null),
                    RoomStatus.LIVE)));

    MvcTestResult result = mvc.get().uri("/v1/schedule").exchange();

    assertThat(result).hasStatusOk();
    assertThat(result).bodyJson().extractingPath("$.weekStart").isEqualTo("2026-10-25T15:00:00Z");
    assertThat(result).bodyJson().extractingPath("$.weekEnd").isEqualTo("2026-11-01T15:00:00Z");
    assertThat(result)
        .bodyJson()
        .extractingPath("$.slots[0].slotId")
        .isEqualTo("0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a");
    assertThat(result).bodyJson().extractingPath("$.slots[0].status").isEqualTo("LIVE");
    assertThat(result)
        .bodyJson()
        .extractingPath("$.slots[0].roomId")
        .isEqualTo("r_0192b3c45d6e7f809a1b2c3d4e5f6a7b");
    assertThat(result)
        .bodyJson()
        .extractingPath("$.slots[0].endsAt")
        .isEqualTo("2026-10-28T03:52:00Z");
    assertThat(result).bodyJson().extractingPath("$.slots[0].scheduledBy").isNull();
    assertThat(result)
        .bodyJson()
        .extractingPath("$.slots[0]")
        .asMap()
        .containsOnlyKeys(
            "slotId",
            "startsAt",
            "endsAt",
            "anime",
            "episodeRange",
            "scheduledBy",
            "status",
            "roomId",
            "discordEventId",
            "provider");
  }

  @Test
  @org.junit.jupiter.api.DisplayName("조회의 편성 칸은 디스코드 이벤트 ID를 그대로 싣고, 없는 편성은 null로 싣는다")
  void listsDiscordEventId() {
    Instant startsAt = Instant.parse("2026-10-28T12:00:00Z");
    when(slots.findWeek(any(), any(), any()))
        .thenReturn(
            List.of(
                new WeekSlot(
                    new ScheduleSlotRow(
                        SLOT,
                        Instant.parse("2026-10-25T15:00:00Z"),
                        startsAt,
                        startsAt.plusSeconds(3120),
                        3,
                        10,
                        11,
                        null,
                        null,
                        "1300000000000000001"),
                    null),
                new WeekSlot(
                    new ScheduleSlotRow(
                        UUID.fromString("0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6b"),
                        Instant.parse("2026-10-25T15:00:00Z"),
                        startsAt.plusSeconds(3600),
                        startsAt.plusSeconds(6720),
                        3,
                        10,
                        11,
                        null,
                        null,
                        null),
                    null)));

    MvcTestResult result = mvc.get().uri("/v1/schedule").exchange();

    assertThat(result).hasStatusOk();
    var body = assertThat(result).bodyJson();
    body.extractingPath("$.slots[0].discordEventId").isEqualTo("1300000000000000001");
    body.extractingPath("$.slots[1].discordEventId").isNull();
  }

  @Test
  @org.junit.jupiter.api.DisplayName(
      "조회의 회원 편성은 scheduledBy 첫 칸에 userId를 싣고, 닉네임을 못 풀어도 userId는 늘 값이다(로비 host와 같은 꼴)")
  void listsScheduledByUserId() throws Exception {
    UUID other = UUID.fromString("00000000-0000-7000-8000-000000000002");
    Instant startsAt = Instant.parse("2026-10-28T12:00:00Z");
    when(slots.findWeek(any(), any(), any()))
        .thenReturn(
            List.of(
                new WeekSlot(
                    new ScheduleSlotRow(
                        SLOT,
                        Instant.parse("2026-10-25T15:00:00Z"),
                        startsAt,
                        startsAt.plusSeconds(3120),
                        3,
                        10,
                        11,
                        USER,
                        null,
                        null),
                    null),
                new WeekSlot(
                    new ScheduleSlotRow(
                        UUID.fromString("0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6b"),
                        Instant.parse("2026-10-25T15:00:00Z"),
                        startsAt.plusSeconds(3600),
                        startsAt.plusSeconds(6720),
                        3,
                        10,
                        11,
                        other,
                        null,
                        null),
                    null)));

    MvcTestResult result = mvc.get().uri("/v1/schedule").exchange();

    assertThat(result).hasStatusOk();
    var body = assertThat(result).bodyJson();
    body.extractingPath("$.slots[0].scheduledBy.userId").isEqualTo(USER.toString());
    body.extractingPath("$.slots[0].scheduledBy.nickname").isEqualTo("이리스");
    body.extractingPath("$.slots[1].scheduledBy.userId").isEqualTo(other.toString());
    body.extractingPath("$.slots[1].scheduledBy.nickname").isNull();
    body.extractingPath("$.slots[1].scheduledBy.nicknameCode").isNull();
    assertThat(result.getResponse().getContentAsString())
        .as("userId가 첫 칸")
        .contains("\"scheduledBy\":{\"userId\":\"" + USER + "\",\"nickname\"");
  }

  @Test
  @org.junit.jupiter.api.DisplayName("조회는 토큰이 깨져 있어도 보지 않고 200")
  void ignoresBrokenTokenOnList() {
    assertThat(
            mvc.get()
                .uri("/v1/schedule")
                .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-token")
                .exchange())
        .hasStatusOk();
  }

  @Test
  @org.junit.jupiter.api.DisplayName("넣기는 토큰이 없으면 401 unauthenticated — 몸통이 틀려도 401이 먼저다")
  void requiresToken() {
    assertProblem(post(null, BODY), HttpStatus.UNAUTHORIZED, "unauthenticated");
    assertProblem(post(null, "{}"), HttpStatus.UNAUTHORIZED, "unauthenticated");
    verifyNoInteractions(slots, catalog);
  }

  @Test
  @org.junit.jupiter.api.DisplayName(
      "칸이 빠지거나 시각이 시각 문자열이 아니면 400 invalid-request — 시스템 계정이어도 400이 먼저다")
  void rejectsMalformedBody() {
    assertProblem(
        post(TestTokens.access(USER), "{\"cowatchTitleId\": 3}"),
        HttpStatus.BAD_REQUEST,
        "invalid-request");
    assertProblem(
        post(TestTokens.access(USER), BODY.replace("2026-10-28T21:00:00+09:00", "내일 저녁")),
        HttpStatus.BAD_REQUEST,
        "invalid-request");
    assertProblem(
        post(TestTokens.systemAccess(USER), "{\"cowatchTitleId\": 3}"),
        HttpStatus.BAD_REQUEST,
        "invalid-request");
    verifyNoInteractions(slots, catalog);
  }

  @ParameterizedTest(name = "provider {0}")
  @ValueSource(strings = {"\"tving\"", "\"WAVVE\"", "\"coupang_play\"", "\"COUPANG\"", "\"\"", "1"})
  @org.junit.jupiter.api.DisplayName(
      "FDH-409 케이스 66·#66 — 편성 요청 provider가 NETFLIX·TVING·COUPANG_PLAY 글자가 아니면(소문자·모르는 OTT·빈 글자·숫자) 400"
          + " invalid-request이고 서비스를 부르지 않는다")
  void rejectsMalformedProvider(String provider) {
    assertProblem(
        post(TestTokens.access(USER), BODY.replace("}\n", ", \"provider\": " + provider + "}\n")),
        HttpStatus.BAD_REQUEST,
        "invalid-request");
    verifyNoInteractions(slots, catalog);
  }

  @Test
  @org.junit.jupiter.api.DisplayName(
      "FDH-409 — 편성 요청 provider null은 NETFLIX 편성이고 응답 provider도 NETFLIX다")
  void nullProviderIsNetflix() {
    MvcTestResult result =
        post(TestTokens.access(USER), BODY.replace("+09:00\"}", "+09:00\", \"provider\": null}"));

    assertThat(result).hasStatusOk();
    assertThat(result).bodyJson().extractingPath("$.provider").isEqualTo("NETFLIX");
  }

  @Test
  @org.junit.jupiter.api.DisplayName("시스템 계정 토큰이면 403 system-account-forbidden")
  void rejectsSystemAccount() {
    assertProblem(
        post(TestTokens.systemAccess(USER), BODY),
        HttpStatus.FORBIDDEN,
        "system-account-forbidden");
    verifyNoInteractions(slots, catalog);
  }

  @Test
  @org.junit.jupiter.api.DisplayName("비회원 토큰이면 편성하기는 403 member-required이고 서비스를 부르지 않는다")
  void rejectsGuest() {
    assertProblem(
        post(TestTokens.guestAccess(USER, "졸린고양이", "004213"), BODY),
        HttpStatus.FORBIDDEN,
        "member-required");
    verifyNoInteractions(slots, catalog);
  }

  @Test
  @org.junit.jupiter.api.DisplayName("비회원 토큰이면 취소는 403 member-required이고 서비스를 부르지 않는다")
  void cancelRejectsGuest() {
    assertProblem(
        delete(TestTokens.guestAccess(USER, "졸린고양이", "004213"), SLOT.toString()),
        HttpStatus.FORBIDDEN,
        "member-required");
    verifyNoInteractions(slots);
  }

  @Test
  @org.junit.jupiter.api.DisplayName("+09:00 오프셋 시작 시각을 받아 200과 편성 하나를 계약 칸 이름 그대로, 시각은 UTC로 싣는다")
  void createsSlot() {
    MvcTestResult result = post(TestTokens.access(USER), BODY);

    assertThat(result).hasStatus(HttpStatus.OK);
    var body = assertThat(result).bodyJson();
    body.extractingPath("$.startsAt").isEqualTo("2026-10-28T12:00:00Z");
    body.extractingPath("$.endsAt").isEqualTo("2026-10-28T12:52:00Z");
    body.extractingPath("$.status").isEqualTo("SCHEDULED");
    body.extractingPath("$.roomId").isNull();
    body.extractingPath("$.anime.cowatchTitleId").isEqualTo(3);
    body.extractingPath("$.anime.animeId").isEqualTo(120);
    body.extractingPath("$.anime.title.ko").isEqualTo("진격의 거인");
    body.extractingPath("$.anime.title.en").isEqualTo("Attack on Titan");
    body.extractingPath("$.anime.coverAssetUrl").isEqualTo("https://asset.test/covers/aot.jpg");
    body.extractingPath("$.anime.bannerAssetUrl").isEqualTo("https://asset.test/covers/aot.jpg");
    body.extractingPath("$.episodeRange.start.cowatchEpisodeId").isEqualTo(10);
    body.extractingPath("$.episodeRange.start.season").isEqualTo(1);
    body.extractingPath("$.episodeRange.start.episode").isEqualTo(1);
    body.extractingPath("$.episodeRange.end.cowatchEpisodeId").isEqualTo(11);
    body.extractingPath("$.episodeRange.end.episode").isEqualTo(2);
    body.extractingPath("$.scheduledBy.userId").isEqualTo(USER.toString());
    body.extractingPath("$.scheduledBy.nickname").isEqualTo("이리스");
    body.extractingPath("$.scheduledBy.nicknameCode").isEqualTo("001234");
    body.extractingPath("$.scheduledBy")
        .asMap()
        .containsOnlyKeys("userId", "nickname", "nicknameCode");
    body.extractingPath("$")
        .asMap()
        .containsOnlyKeys(
            "slotId",
            "startsAt",
            "endsAt",
            "anime",
            "episodeRange",
            "scheduledBy",
            "status",
            "roomId",
            "discordEventId",
            "provider");
  }

  @Test
  @org.junit.jupiter.api.DisplayName("UTC Z 시작 시각도 같은 시각으로 받는다")
  void acceptsUtcStart() {
    MvcTestResult result =
        post(
            TestTokens.access(USER),
            BODY.replace("2026-10-28T21:00:00+09:00", "2026-10-28T12:00:00Z"));

    assertThat(result).hasStatus(HttpStatus.OK);
    assertThat(result).bodyJson().extractingPath("$.startsAt").isEqualTo("2026-10-28T12:00:00Z");
  }

  @Test
  @org.junit.jupiter.api.DisplayName("시작 시각·작품 오류는 422 — 작품 오류는 방 만들기와 같은 슬러그·제목이다")
  void reportsUnprocessable() {
    assertProblem(
        post(TestTokens.access(USER), BODY.replace("21:00:00", "21:15:00")),
        HttpStatus.UNPROCESSABLE_CONTENT,
        "slot-start-invalid");

    MvcTestResult unsupported =
        post(
            TestTokens.access(USER),
            BODY.replace("\"cowatchTitleId\": 3", "\"cowatchTitleId\": 99"));
    assertProblem(unsupported, HttpStatus.UNPROCESSABLE_CONTENT, "anime-not-supported");
    assertThat(unsupported).bodyJson().extractingPath("$.title").isEqualTo("같이보기를 지원하지 않는 작품입니다");
  }

  @Test
  @org.junit.jupiter.api.DisplayName("한도·겹침은 409")
  void reportsConflicts() {
    when(slots.insert(any(), any()))
        .thenReturn(SlotInsertOutcome.MEMBER_WEEK_TAKEN, SlotInsertOutcome.OVERLAP);

    assertProblem(post(TestTokens.access(USER), BODY), HttpStatus.CONFLICT, "slot-limit");
    assertProblem(post(TestTokens.access(USER), BODY), HttpStatus.CONFLICT, "slot-overlap");
  }

  @Test
  @org.junit.jupiter.api.DisplayName("취소는 토큰이 없으면 401 unauthenticated — 편성 ID 꼴이 틀려도 401이 먼저다")
  void cancelRequiresToken() {
    assertProblem(delete(null, SLOT.toString()), HttpStatus.UNAUTHORIZED, "unauthenticated");
    assertProblem(delete(null, "not-a-uuid"), HttpStatus.UNAUTHORIZED, "unauthenticated");
    verifyNoInteractions(slots);
  }

  @Test
  @org.junit.jupiter.api.DisplayName(
      "취소는 시스템 계정 토큰이면 403 system-account-forbidden — 편성 ID 꼴이 틀려도 이것이 먼저다")
  void cancelRejectsSystemAccount() {
    assertProblem(
        delete(TestTokens.systemAccess(USER), SLOT.toString()),
        HttpStatus.FORBIDDEN,
        "system-account-forbidden");
    assertProblem(
        delete(TestTokens.systemAccess(USER), "not-a-uuid"),
        HttpStatus.FORBIDDEN,
        "system-account-forbidden");
    verifyNoInteractions(slots);
  }

  @Test
  @org.junit.jupiter.api.DisplayName("편성 ID가 UUID 꼴이 아니면 400이 아니라 404 schedule-slot-not-found")
  void cancelRejectsMalformedIdAsNotFound() {
    assertProblem(
        delete(TestTokens.access(USER), "not-a-uuid"),
        HttpStatus.NOT_FOUND,
        "schedule-slot-not-found");
    verifyNoInteractions(slots);
  }

  @Test
  @org.junit.jupiter.api.DisplayName("내 편성을 취소하면 200·빈 본문이고 취소 시각을 지금으로 채운다")
  void cancelsOwnSlot() {
    memberSlot(USER);

    MvcTestResult result = delete(TestTokens.access(USER), SLOT.toString());

    assertThat(result).hasStatusOk();
    assertThat(result).body().isEmpty();
    verify(slots).cancel(SLOT, NOW);
  }

  @Test
  @org.junit.jupiter.api.DisplayName("남의 편성은 403 slot-not-owner로 취소하지 않는다")
  void cancelRejectsOthersSlot() {
    memberSlot(UUID.fromString("00000000-0000-7000-8000-000000000002"));

    assertProblem(
        delete(TestTokens.access(USER), SLOT.toString()), HttpStatus.FORBIDDEN, "slot-not-owner");
    verify(slots, never()).cancel(any(), any());
  }

  private static void assertProblem(MvcTestResult result, HttpStatus status, String type) {
    assertThat(result).hasStatus(status).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
    assertThat(result).bodyJson().extractingPath("$.type").isEqualTo(type);
    assertThat(result).bodyJson().extractingPath("$.status").isEqualTo(status.value());
  }
}
