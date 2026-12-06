package com.yris.cowatch.room.controller.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.profile.GuestArrivals;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomAnime;
import com.yris.cowatch.common.room.RoomHost;
import com.yris.cowatch.common.room.RoomMe;
import com.yris.cowatch.common.room.RoomMember;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.common.usage.UsageContext;
import com.yris.cowatch.room.dto.interdomain.command.CreateRoomCommand;
import com.yris.cowatch.room.service.GuestJoin;
import com.yris.cowatch.room.service.KickService;
import com.yris.cowatch.room.service.RoomCommandService;
import com.yris.cowatch.room.service.RoomQueryService;
import com.yris.cowatch.testsupport.TestTokens;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 방 REST 경계 — 요청을 명령으로 옮기는 것, 형식 위반 400, 인증 없음 401, 응답 모양. */
@WebMvcTest(controllers = RoomController.class)
class RoomControllerTest {

  private static final String ROOM = "r_0192b3c45d6e7f809a1b2c3d4e5f6a7c";
  private static final UUID USER = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final UUID OTHER = UUID.fromString("00000000-0000-7000-8000-000000000002");
  private static final String RANGE =
      "\"episodeRange\": {\"startCowatchEpisodeId\": 4127, \"endCowatchEpisodeId\": 4138}";

  @Autowired private MockMvcTester mvc;
  @MockitoBean private RoomCommandService commands;
  @MockitoBean private RoomQueryService queries;
  @MockitoBean private KickService kicks;
  @MockitoBean private GuestArrivals guestArrivals;

  private static RoomSnapshot snapshot() {
    return new RoomSnapshot(
        ROOM,
        "3기 정주행",
        RoomStatus.LIVE,
        RoomVisibility.PUBLIC,
        new RoomAnime(17, 9L, new AnimeTitle("진격의 거인", "Attack on Titan"), null, null),
        new EpisodeRange(new EpisodeRef(4127, 2, 1), new EpisodeRef(4138, 2, 12)),
        new RoomHost(USER, "민우", "001233"),
        0,
        0,
        new RoomMe(USER, true),
        Instant.parse("2026-09-30T00:00:00Z"),
        null,
        null,
        null,
        List.of("/topic/rooms/" + ROOM + "/room"),
        null,
        null);
  }

  /** 참여자가 받는 단건 — 참여자 목록(방장 먼저, 둘째는 닉네임을 못 풂)과 목록 버전 5. */
  private static RoomSnapshot memberSnapshot() {
    RoomSnapshot base = snapshot();
    return new RoomSnapshot(
        base.roomId(),
        base.title(),
        base.status(),
        base.visibility(),
        base.anime(),
        base.episodeRange(),
        base.host(),
        base.hostVersion(),
        2,
        base.me(),
        base.createdAt(),
        base.endedAt(),
        null,
        base.sync(),
        base.subscribe(),
        List.of(
            new RoomMember(USER, "민우", "001233", true), new RoomMember(OTHER, null, null, false)),
        5L);
  }

  private MvcTestResult create(String body) {
    return mvc.post()
        .uri("/v1/rooms")
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(USER))
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  @Test
  @DisplayName("생성 요청을 인증 사용자와 함께 명령으로 옮기고, 상태·종류를 문자열로 싣는다")
  void convertsCreateRequest() {
    when(commands.create(any())).thenReturn(snapshot());

    MvcTestResult result =
        create(
            """
            {"title": "3기 정주행", "visibility": "PUBLIC", "cowatchTitleId": 17, %s}
            """
                .formatted(RANGE));

    assertThat(result).hasStatusOk();
    assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("LIVE");
    assertThat(result).bodyJson().extractingPath("$.visibility").isEqualTo("PUBLIC");
    assertThat(result).bodyJson().extractingPath("$.members").isNull();
    verify(commands)
        .create(
            new CreateRoomCommand(
                USER, "3기 정주행", RoomVisibility.PUBLIC, 17, 4127, 4138, null, UsageContext.NONE));
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 29·#66 — provider null이면 NETFLIX 방 명령이고, TVING·COUPANG_PLAY는 그대로 넘기며 응답에 방 OTT를 글자로"
          + " 싣는다")
  void convertsProvider() {
    when(commands.create(any())).thenReturn(snapshot());

    assertThat(
            create(
                """
                {"title": "3기 정주행", "visibility": "PUBLIC", "cowatchTitleId": 17, %s,
                 "provider": null}
                """
                    .formatted(RANGE)))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.provider")
        .isEqualTo("NETFLIX");
    assertThat(
            create(
                """
                {"title": "3기 정주행", "visibility": "PUBLIC", "cowatchTitleId": 17, %s,
                 "provider": "TVING"}
                """
                    .formatted(RANGE)))
        .hasStatusOk();
    assertThat(
            create(
                """
                {"title": "3기 정주행", "visibility": "PUBLIC", "cowatchTitleId": 17, %s,
                 "provider": "COUPANG_PLAY"}
                """
                    .formatted(RANGE)))
        .hasStatusOk();

    ArgumentCaptor<CreateRoomCommand> command = ArgumentCaptor.forClass(CreateRoomCommand.class);
    verify(commands, times(3)).create(command.capture());
    assertThat(command.getAllValues())
        .extracting(CreateRoomCommand::provider)
        .containsExactly(OttProvider.NETFLIX, OttProvider.TVING, OttProvider.COUPANG_PLAY);
  }

  @ParameterizedTest(name = "provider {0}")
  @ValueSource(strings = {"\"tving\"", "\"WAVVE\"", "\"coupang_play\"", "\"COUPANG\"", "\"\"", "1"})
  @DisplayName(
      "FDH-409 케이스 30·#66 — provider가 NETFLIX·TVING·COUPANG_PLAY 글자가 아니면 서비스를 부르지 않고 400 invalid-request다")
  void rejectsMalformedProvider(String provider) {
    MvcTestResult result =
        create(
            """
            {"title": "3기 정주행", "visibility": "PUBLIC", "cowatchTitleId": 17, %s,
             "provider": %s}
            """
                .formatted(RANGE, provider));

    assertProblem(result, HttpStatus.BAD_REQUEST, "invalid-request");
    verifyNoInteractions(commands);
  }

  @Test
  @DisplayName("생성 요청의 방문자 번호·Origin을 기록 문맥으로 넘긴다 — 대문자 번호는 소문자로 접는다")
  void passesUsageContext() {
    when(commands.create(any())).thenReturn(snapshot());
    UUID visitor = UUID.fromString("0f8c2b1e-4a5d-4c3b-9e7f-112233445566");

    assertThat(
            mvc.post()
                .uri("/v1/rooms")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(USER))
                .header("X-Yris-Visitor-Id", visitor.toString().toUpperCase())
                .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"title": "3기 정주행", "visibility": "PUBLIC", "cowatchTitleId": 17, %s}
                    """
                        .formatted(RANGE))
                .exchange())
        .hasStatusOk();
    ArgumentCaptor<CreateRoomCommand> command = ArgumentCaptor.forClass(CreateRoomCommand.class);
    verify(commands).create(command.capture());
    assertThat(command.getValue().usage())
        .isEqualTo(new UsageContext(visitor, false, "web", false));
  }

  @ParameterizedTest(name = "시스템 토큰={0}")
  @ValueSource(booleans = {true, false})
  @DisplayName(
      "FDH-336 케이스 6 — 시스템 계정 토큰이면 명령 기록 문맥의 시스템 표시가 참, 회원 토큰이면 거짓이고 사용자는 둘 다 sub다"
          + " (yris-docs/story/fdh-336-봇-시스템-계정/fdh-343-봇-구분-cowatch-api/spec.md §4)")
  void passesSystemAccountFlag(boolean system) {
    when(commands.create(any())).thenReturn(snapshot());
    String token = system ? TestTokens.systemAccess(USER) : TestTokens.access(USER);

    assertThat(
            mvc.post()
                .uri("/v1/rooms")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"title": "3기 정주행", "visibility": "PUBLIC", "cowatchTitleId": 17, %s}
                    """
                        .formatted(RANGE))
                .exchange())
        .hasStatusOk();
    ArgumentCaptor<CreateRoomCommand> command = ArgumentCaptor.forClass(CreateRoomCommand.class);
    verify(commands).create(command.capture());
    assertThat(command.getValue().userId()).isEqualTo(USER);
    assertThat(command.getValue().usage().systemAccount()).isEqualTo(system);
  }

  @Test
  @DisplayName("기록 문맥은 쿼리 문자열로 묶이지 않는다 — 헤더·Origin이 없으면 번호·출처 모두 없음")
  void ignoresUsageQueryString() {
    when(commands.create(any())).thenReturn(snapshot());

    assertThat(
            mvc.post()
                .uri("/v1/rooms?visitorId=0f8c2b1e-4a5d-4c3b-9e7f-112233445566&client=web")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(USER))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"title": "3기 정주행", "visibility": "PUBLIC", "cowatchTitleId": 17, %s}
                    """
                        .formatted(RANGE))
                .exchange())
        .hasStatusOk();
    ArgumentCaptor<CreateRoomCommand> command = ArgumentCaptor.forClass(CreateRoomCommand.class);
    verify(commands).create(command.capture());
    assertThat(command.getValue().usage().visitorId()).isNull();
    assertThat(command.getValue().usage().client()).isNull();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "{\"title\": \"t\", \"cowatchTitleId\": 17, " + RANGE + "}",
        "{\"title\": \"t\", \"visibility\": \"public\", \"cowatchTitleId\": 17, " + RANGE + "}",
        "{\"title\": \"t\", \"visibility\": \"PUBLIC\", \"cowatchTitleId\": 0, " + RANGE + "}",
        "{\"title\": \"t\", \"visibility\": \"PUBLIC\", \"cowatchTitleId\": 17}",
        "{\"visibility\": \"PUBLIC\", \"cowatchTitleId\": 17, " + RANGE + "}",
        "{\"title\": \"t\", \"visibility\": \"PUBLIC\", \"cowatchTitleId\": \"abc\", "
            + RANGE
            + "}",
        "{not json"
      })
  @DisplayName("형식이 틀린 생성 요청은 서비스를 부르지 않고 400 invalid-request다")
  void rejectsMalformedCreate(String body) {
    MvcTestResult result = create(body);

    assertProblem(result, HttpStatus.BAD_REQUEST, "invalid-request");
    verifyNoInteractions(commands);
  }

  @Test
  @DisplayName("강퇴는 경로의 방·인증 사용자·본문의 대상으로 부르고 200 빈 바디다")
  void kicksTarget() {
    UUID target = UUID.fromString("00000000-0000-7000-8000-000000000002");

    MvcTestResult result = kick("{\"userId\": \"" + target + "\"}");

    assertThat(result).hasStatusOk();
    assertThat(result.getResponse().getContentLength()).isZero();
    verify(kicks).kick(ROOM, USER, target);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"{}", "{\"userId\": null}", "{\"userId\": \"U2\"}", "{not json", ""})
  @DisplayName("대상 누락·UUID 아님·잘못된 JSON은 서비스를 부르지 않고 400 invalid-request다")
  void rejectsMalformedKick(String body) {
    assertProblem(kick(body), HttpStatus.BAD_REQUEST, "invalid-request");
    verifyNoInteractions(kicks);
  }

  private MvcTestResult kick(String body) {
    return mvc.post()
        .uri("/v1/rooms/{roomId}/kick", ROOM)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(USER))
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  @Test
  @DisplayName("토큰이 없으면 생성·입장·강퇴·단건·내 참여 모두 서비스를 부르지 않고 401 unauthenticated다")
  void rejectsAnonymous() {
    for (MvcTestResult result :
        List.of(
            mvc.post()
                .uri("/v1/rooms")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}")
                .exchange(),
            mvc.post().uri("/v1/rooms/{roomId}/join", ROOM).exchange(),
            mvc.post()
                .uri("/v1/rooms/{roomId}/kick", ROOM)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\": \"" + USER + "\"}")
                .exchange(),
            mvc.get().uri("/v1/rooms/{roomId}", ROOM).exchange(),
            mvc.get().uri("/v1/participations").exchange())) {
      assertProblem(result, HttpStatus.UNAUTHORIZED, "unauthenticated");
    }
    verifyNoInteractions(commands, queries, kicks);
  }

  @Test
  @DisplayName("입장은 본문 없이도 경로의 방과 인증 사용자로 부른다")
  void joinsWithoutBody() {
    when(commands.join(ROOM, USER, null, UsageContext.NONE, null)).thenReturn(snapshot());

    assertThat(
            mvc.post()
                .uri("/v1/rooms/{roomId}/join", ROOM)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(USER))
                .exchange())
        .hasStatusOk();
    verify(commands).join(ROOM, USER, null, UsageContext.NONE, null);
  }

  @ParameterizedTest(name = "[{0}]")
  @ValueSource(strings = {"482913", ""})
  @DisplayName("입장 본문의 코드를 그대로 넘긴다 — 빈 문자열도 빈 문자열로 넘겨 코드 없음과 가른다")
  void passesJoinCode(String code) {
    when(commands.join(any(), any(), any(), any(), any())).thenReturn(snapshot());

    assertThat(
            mvc.post()
                .uri("/v1/rooms/{roomId}/join", ROOM)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(USER))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"joinCode\": \"" + code + "\"}")
                .exchange())
        .hasStatusOk();
    verify(commands).join(ROOM, USER, code, UsageContext.NONE, null);
  }

  @Test
  @DisplayName("입장 요청의 거부 표시는 번호 헤더보다 앞선다 — 번호 없이 거부로 넘긴다")
  void passesOptOutOnJoin() {
    when(commands.join(any(), any(), any(), any(), any())).thenReturn(snapshot());

    assertThat(
            mvc.post()
                .uri("/v1/rooms/{roomId}/join", ROOM)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(USER))
                .header("X-Yris-Visitor-Id", "0f8c2b1e-4a5d-4c3b-9e7f-112233445566")
                .header("X-Yris-No-Track", "1")
                .exchange())
        .hasStatusOk();
    verify(commands)
        .join(
            eq(ROOM), eq(USER), eq(null), eq(new UsageContext(null, true, null, false)), eq(null));
  }

  @Nested
  @DisplayName("비회원 토큰")
  class Guest {

    private static final String GUEST_TOKEN = TestTokens.guestAccess(USER, "졸린고양이", "004213");

    @Test
    @DisplayName("방 만들기는 403 member-required이고 명령을 부르지 않는다")
    void cannotCreate() {
      MvcTestResult result =
          mvc.post()
              .uri("/v1/rooms")
              .header(HttpHeaders.AUTHORIZATION, "Bearer " + GUEST_TOKEN)
              .contentType(MediaType.APPLICATION_JSON)
              .content(
                  "{\"title\": \"3기 정주행\", \"visibility\": \"PUBLIC\", \"cowatchTitleId\": 17, "
                      + RANGE
                      + "}")
              .exchange();

      assertProblem(result, HttpStatus.FORBIDDEN, "member-required");
      verifyNoInteractions(commands);
    }

    @Test
    @DisplayName("입장은 판정 전에 이름·접속 IP·User-Agent를 남기고, 비회원 표시와 이름·IP·Accept-Language를 명령에 넘긴다")
    void joinsWithGuestRecord() {
      when(commands.join(any(), any(), any(), any(), any())).thenReturn(snapshot());

      assertThat(
              mvc.post()
                  .uri("/v1/rooms/{roomId}/join", ROOM)
                  .header(HttpHeaders.AUTHORIZATION, "Bearer " + GUEST_TOKEN)
                  .header("X-Forwarded-For", "203.0.113.7")
                  .header(HttpHeaders.USER_AGENT, "Mozilla/5.0 (guest-test)")
                  .header(HttpHeaders.ACCEPT_LANGUAGE, "ko-KR,ko;q=0.9")
                  .exchange())
          .hasStatusOk();

      InOrder order = inOrder(guestArrivals, commands);
      order
          .verify(guestArrivals)
          .joining(
              new com.yris.cowatch.common.profile.DisplayName(USER, "졸린고양이", "004213"),
              ROOM,
              "203.0.113.7",
              "Mozilla/5.0 (guest-test)");
      order
          .verify(commands)
          .join(
              ROOM,
              USER,
              null,
              new UsageContext(null, false, null, false, true),
              new GuestJoin(
                  new com.yris.cowatch.common.profile.DisplayName(USER, "졸린고양이", "004213"),
                  "203.0.113.7",
                  "ko-KR,ko;q=0.9"));
    }

    @Test
    @DisplayName("X-Forwarded-For가 두 줄이면 첫 줄이 아니라 모든 줄을 이은 값의 오른쪽 공인 주소를 쓴다")
    void readsEveryForwardedForLine() {
      when(commands.join(any(), any(), any(), any(), any())).thenReturn(snapshot());

      assertThat(
              mvc.post()
                  .uri("/v1/rooms/{roomId}/join", ROOM)
                  .header(HttpHeaders.AUTHORIZATION, "Bearer " + GUEST_TOKEN)
                  .header("X-Forwarded-For", "6.6.6.6")
                  .header("X-Forwarded-For", "203.0.113.7"))
          .hasStatusOk();

      verify(guestArrivals).joining(any(), eq(ROOM), eq("203.0.113.7"), any());
      verify(commands)
          .join(
              eq(ROOM),
              eq(USER),
              eq(null),
              any(),
              argThat(guest -> "203.0.113.7".equals(guest.clientIp())));
    }

    @Test
    @DisplayName("회원 입장에는 비회원 기록을 남기지 않는다")
    void memberJoinLeavesNoGuestRecord() {
      when(commands.join(any(), any(), any(), any(), any())).thenReturn(snapshot());

      mvc.post()
          .uri("/v1/rooms/{roomId}/join", ROOM)
          .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(USER))
          .exchange();

      verifyNoInteractions(guestArrivals);
    }

    @Test
    @DisplayName("방 단건·내 참여는 비회원도 조회한다")
    void queriesAsGuest() {
      when(queries.get(ROOM, USER)).thenReturn(snapshot());
      when(queries.participations(USER)).thenReturn(List.of());

      assertThat(
              mvc.get()
                  .uri("/v1/rooms/{roomId}", ROOM)
                  .header(HttpHeaders.AUTHORIZATION, "Bearer " + GUEST_TOKEN))
          .hasStatusOk();
      assertThat(
              mvc.get()
                  .uri("/v1/participations")
                  .header(HttpHeaders.AUTHORIZATION, "Bearer " + GUEST_TOKEN))
          .hasStatusOk();
    }
  }

  @Test
  @DisplayName("단건은 경로의 방과 인증 사용자로, 내 참여는 인증 사용자로 조회하고 items로 싼다")
  void queriesByUser() {
    when(queries.get(ROOM, USER)).thenReturn(snapshot());
    when(queries.participations(USER)).thenReturn(List.of(snapshot()));

    assertThat(
            mvc.get()
                .uri("/v1/rooms/{roomId}", ROOM)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(USER))
                .exchange())
        .hasStatusOk();
    assertThat(
            mvc.get()
                .uri("/v1/participations")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(USER))
                .exchange())
        .bodyJson()
        .extractingPath("$.items[0].roomId")
        .isEqualTo(ROOM);
    verify(queries).get(ROOM, USER);
  }

  @Test
  @DisplayName("참여자 단건은 참여자 목록을 userId·nickname·nicknameCode·isHost로, 목록 버전을 숫자로 싣는다")
  void serializesMembers() {
    when(queries.get(ROOM, USER)).thenReturn(memberSnapshot());

    MvcTestResult result =
        mvc.get()
            .uri("/v1/rooms/{roomId}", ROOM)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(USER))
            .exchange();

    assertThat(result).hasStatusOk();
    assertThat(result).bodyJson().extractingPath("$.viewerCount").isEqualTo(2);
    assertThat(result).bodyJson().extractingPath("$.memberVersion").isEqualTo(5);
    assertThat(result).bodyJson().extractingPath("$.members[0].userId").isEqualTo(USER.toString());
    assertThat(result).bodyJson().extractingPath("$.members[0].nickname").isEqualTo("민우");
    assertThat(result).bodyJson().extractingPath("$.members[0].nicknameCode").isEqualTo("001233");
    assertThat(result).bodyJson().extractingPath("$.members[0].isHost").isEqualTo(true);
    assertThat(result).bodyJson().extractingPath("$.members[1].nickname").isNull();
    assertThat(result).bodyJson().extractingPath("$.members[1].isHost").isEqualTo(false);
  }

  @Test
  @DisplayName("참여자가 아닌 단건은 참여자 목록·목록 버전이 null이다")
  void serializesMissingMembersAsNull() {
    when(queries.get(ROOM, USER)).thenReturn(snapshot());

    MvcTestResult result =
        mvc.get()
            .uri("/v1/rooms/{roomId}", ROOM)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(USER))
            .exchange();

    assertThat(result).bodyJson().extractingPath("$.members").isNull();
    assertThat(result).bodyJson().extractingPath("$.memberVersion").isNull();
  }

  private static void assertProblem(MvcTestResult result, HttpStatus status, String type) {
    assertThat(result).hasStatus(status).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
    assertThat(result).bodyJson().extractingPath("$.type").asString().endsWith(type);
    assertThat(result).bodyJson().extractingPath("$.status").isEqualTo(status.value());
  }
}
