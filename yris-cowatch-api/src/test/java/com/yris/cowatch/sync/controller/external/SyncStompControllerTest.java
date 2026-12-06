package com.yris.cowatch.sync.controller.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.sync.dto.interdomain.command.SyncOperationCommand;
import com.yris.cowatch.sync.service.SyncCommandService;
import java.security.Principal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.converter.MessageConversionException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 보고 SEND 형식 검사(SPEC §3.1). 위반은 모두 오류 프레임 없이 버린다 — 이 컨트롤러는 오류 큐로 보내는 길을 갖지 않는다. 표시 이름의 {@code #n}은
 * SPEC §4 케이스 번호다.
 */
class SyncStompControllerTest {

  static final JsonMapper JSON = JsonMapper.builder().build();
  static final String ROOM = "r_00000000000070008000000000000101";
  static final UUID U1 = UUID.fromString("00000000-0000-7000-8000-000000000001");
  static final String VALID =
      "{\"type\":\"report\",\"seq\":11,\"hostVersion\":0,\"cowatchEpisodeId\":4131,"
          + "\"netflixVideoId\":\"81004131\",\"positionMs\":724000,\"status\":\"PAUSED\","
          + "\"cause\":\"pause\"}";

  SyncCommandService commands;
  SyncStompController controller;

  @BeforeEach
  void setUp() {
    commands = mock(SyncCommandService.class);
    controller = new SyncStompController(commands);
  }

  /** SEND 하나를 핸들러에 흘린다. */
  void send(String body) {
    controller.report(ROOM, principal(), body == null ? null : JSON.readTree(body));
  }

  /** 맞는 보고에서 칸 하나를 바꾼 본문 — {@code value}가 null이면 칸을 뺀다. */
  static String with(String field, String value) {
    ObjectNode object = (ObjectNode) JSON.readTree(VALID);
    if (value == null) {
      object.remove(field);
    } else {
      object.set(field, JSON.readTree(value));
    }
    return object.toString();
  }

  static Principal principal() {
    return U1::toString;
  }

  void assertDropped() {
    verify(commands, never()).report(any());
    verify(commands).invalid(eq(ROOM), eq(U1));
    verifyNoMoreInteractions(commands);
  }

  SyncOperationCommand accepted() {
    ArgumentCaptor<SyncOperationCommand> command =
        ArgumentCaptor.forClass(SyncOperationCommand.class);
    verify(commands).report(command.capture());
    verify(commands, never()).invalid(any(), any());
    return command.getValue();
  }

  @Test
  @DisplayName("#39 요청 ID — 헤더를 받지 않는다: 헤더가 없어도·c9f2·37자·공백이 있어도 같은 보고로 처리한다")
  void requestIdIgnored() throws Exception {
    assertThat(
            SyncStompController.class
                .getMethod("report", String.class, Principal.class, JsonNode.class)
                .getParameterCount())
        .isEqualTo(3);

    send(VALID);

    assertThat(accepted())
        .isEqualTo(
            new SyncOperationCommand(
                ROOM,
                U1,
                11,
                0,
                4131,
                OttProvider.NETFLIX,
                "81004131",
                724_000,
                "PAUSED",
                "pause",
                null));
  }

  @ParameterizedTest(name = "#40 본문 {0}")
  @ValueSource(strings = {"{\"type\":\"stop\"}", "{\"type\":\"play\"}", "[]", "{}", "{\"type\":1}"})
  @DisplayName("#40 본문 위반 — 버림, sync-op 0, 오류 프레임 0")
  void malformedBody(String body) {
    send(body);

    assertDropped();
  }

  @Test
  @DisplayName("#40 본문 없음·옛 조작 type 칸만 바꾼 보고 — 버림")
  void typeMustBeReport() {
    send(null);
    send(with("type", "\"play\""));

    verify(commands, never()).report(any());
  }

  @Test
  @DisplayName("#40 JSON 아닌 본문(변환 실패) — 버림, 형식 위반으로 센다")
  void unreadableBody() {
    controller.failed(new MessageConversionException("bad"), ROOM, principal());

    assertDropped();
  }

  @ParameterizedTest(name = "#41 위치 {0}")
  @ValueSource(strings = {"-1", "1.5", "\"870000\"", "86400001", "99999999999999999999"})
  @DisplayName("#41 위치 위반 — 버림")
  void malformedPosition(String value) {
    send(with("positionMs", value));

    assertDropped();
  }

  @Test
  @DisplayName("#41 위치 칸 없음 — 버림")
  void missingPosition() {
    send(with("positionMs", null));

    assertDropped();
  }

  @ParameterizedTest(name = "#42 {0}")
  @ValueSource(
      strings = {
        "seq=0",
        "seq=\"5\"",
        "seq=",
        "hostVersion=-1",
        "hostVersion=",
        "cowatchEpisodeId=0",
        "cowatchEpisodeId=\"4131\"",
        "netflixVideoId=81004131",
        "netflixVideoId=\"8100a\"",
        "netflixVideoId=null",
        "netflixVideoId=",
        "status=\"PREPARING\"",
        "status=\"playing\"",
        "status=",
        "cause=\"interval\"",
        "cause=\"resend\"",
        "cause="
      })
  @DisplayName("#42 그 밖 칸 위반(값 또는 칸 없음) — 각각 버림")
  void malformedFields(String change) {
    String[] parts = change.split("=", 2);
    send(with(parts[0], parts[1].isEmpty() ? null : parts[1]));

    assertDropped();
  }

  @Test
  @DisplayName("#42 (리뷰 회귀) seq·hostVersion 상한은 2^53 − 1 — 넘으면 버림(스크립트가 수를 double로 다룬다)")
  void safeIntegerBound() {
    for (String field : List.of("seq", "hostVersion")) {
      assertThat(
              SyncStompController.parse(ROOM, U1, JSON.readTree(with(field, "9007199254740991"))))
          .as(field)
          .get()
          .satisfies(
              c ->
                  assertThat(field.equals("seq") ? c.seq() : c.hostVersion())
                      .isEqualTo(9_007_199_254_740_991L));
      assertThat(
              SyncStompController.parse(ROOM, U1, JSON.readTree(with(field, "9007199254740992"))))
          .as(field)
          .isEmpty();
    }

    send(with("hostVersion", "9223372036854775807"));

    assertDropped();
  }

  @Test
  @DisplayName("#43 남는 칸 — 맞는 보고 + requestId·at은 처리한다")
  void extraFieldsIgnored() {
    send(with("requestId", "\"x\"").replace("}", ",\"at\":1}"));

    assertThat(accepted().cause()).isEqualTo("pause");
  }

  @Test
  @DisplayName("상태 다섯·원인 여덟과 경계값(seq 1·hostVersion 0·위치 0·86,400,000)은 통과한다")
  void boundaries() {
    for (String status : List.of("PLAYING", "PAUSED", "BUFFERING", "AD", "ENDED")) {
      assertThat(
              SyncStompController.parse(
                  ROOM, U1, JSON.readTree(with("status", "\"" + status + "\""))))
          .as(status)
          .isPresent();
    }
    for (String cause :
        List.of("tick", "play", "pause", "seek", "buffer", "ad", "episode", "newhost")) {
      assertThat(
              SyncStompController.parse(
                  ROOM, U1, JSON.readTree(with("cause", "\"" + cause + "\""))))
          .as(cause)
          .isPresent();
    }
    String edge = with("seq", "1").replace("\"positionMs\":724000", "\"positionMs\":86400000");
    assertThat(SyncStompController.parse(ROOM, U1, JSON.readTree(edge)))
        .get()
        .satisfies(
            c -> {
              assertThat(c.seq()).isEqualTo(1);
              assertThat(c.positionMs()).isEqualTo(86_400_000L);
            });
    assertThat(SyncStompController.parse(ROOM, U1, JSON.readTree(with("positionMs", "0"))))
        .isPresent();
  }

  @Test
  @DisplayName("예상 못 한 예외는 로그만 남기고 형식 위반으로 세지 않는다")
  void unexpectedFailure() {
    controller.failed(new IllegalStateException("boom"), ROOM, principal());

    verifyNoMoreInteractions(commands);
  }

  /** 보고 하나에서 칸 여럿을 바꾼 본문(FDH-376). */
  static String report(String cause, String skip) {
    ObjectNode object = (ObjectNode) JSON.readTree(VALID);
    object.put("cause", cause);
    if (skip != null) {
      object.set("skip", JSON.readTree(skip));
    }
    return object.toString();
  }

  @ParameterizedTest(name = "FDH-376 #7 seek · skip {0}")
  @ValueSource(strings = {"intro", "recap"})
  @DisplayName("FDH-376 #7 seek 보고의 skip intro·recap — 그대로 싣는다")
  void skipOnSeek(String skip) {
    send(report("seek", "\"" + skip + "\""));

    assertThat(accepted().skip()).isEqualTo(skip);
  }

  @Test
  @DisplayName("FDH-376 #8 skip 틀린 값·seek 아닌 보고·문자열 아님·칸 없음 — 보고는 받고 skip만 null")
  void skipIgnored() {
    for (String body :
        List.of(
            report("seek", "\"credits\""),
            report("pause", "\"intro\""),
            report("seek", "1"),
            report("seek", null))) {
      commands = mock(SyncCommandService.class);
      controller = new SyncStompController(commands);

      send(body);

      assertThat(accepted().skip()).isNull();
    }
  }

  /** 맞는 보고에서 영상 칸을 바꾼 본문 — 값이 null인 칸은 뺀다. 값은 JSON 글자 그대로다. */
  static String video(String provider, String videoId, String netflixVideoId) {
    ObjectNode object = (ObjectNode) JSON.readTree(VALID);
    object.remove("netflixVideoId");
    if (provider != null) {
      object.set("provider", JSON.readTree(provider));
    }
    if (videoId != null) {
      object.set("videoId", JSON.readTree(videoId));
    }
    if (netflixVideoId != null) {
      object.set("netflixVideoId", JSON.readTree(netflixVideoId));
    }
    return object.toString();
  }

  static List<String> malformedVideos() {
    return List.of(
        video("\"TVING\"", "\"E12345\"", null),
        video("\"TVING\"", "\"E0032783060\"", null),
        video("\"TVING\"", "\"e003278306\"", null),
        video("\"WAVVE\"", "\"E003278306\"", null),
        video("\"TVING\"", null, "\"81000201\""),
        video("1", "\"81000201\"", "\"81000201\""),
        video("\"NETFLIX\"", "\"E003278306\"", null),
        video("\"tving\"", "\"E003278306\"", null),
        video("\"NETFLIX\"", null, "\"81000201\""));
  }

  static List<String> malformedCoupangPlayVideos() {
    return List.of(
        video("\"COUPANG_PLAY\"", "\"21D1EC6A-7C50-402E-ACDA-8BF722BF65AF\"", null),
        video("\"COUPANG_PLAY\"", "\"21d1ec6a7c50402eacda8bf722bf65af\"", null),
        video("\"COUPANG_PLAY\"", "\"E003278306\"", null),
        video("\"COUPANG_PLAY\"", null, "\"81000201\""),
        video("\"TVING\"", "\"21d1ec6a-7c50-402e-acda-8bf722bf65af\"", null),
        video("\"coupang_play\"", "\"21d1ec6a-7c50-402e-acda-8bf722bf65af\"", null));
  }

  @ParameterizedTest(name = "#66 {0}")
  @MethodSource("malformedCoupangPlayVideos")
  @DisplayName(
      "#66 — COUPANG_PLAY에 대문자·하이픈 없는 UUID·TVING 코드·netflixVideoId만, TVING에 UUID, 소문자 coupang_play는 형식 위반으로"
          + " 버린다")
  void malformedCoupangPlayVideo(String body) {
    send(body);

    assertDropped();
  }

  @Test
  @DisplayName("#66 — provider COUPANG_PLAY·videoId 소문자 UUID는 쿠팡플레이 보고로 받는다")
  void coupangPlayShape() {
    send(video("\"COUPANG_PLAY\"", "\"21d1ec6a-7c50-402e-acda-8bf722bf65af\"", null));

    SyncOperationCommand command = accepted();
    assertThat(command.provider()).isEqualTo(OttProvider.COUPANG_PLAY);
    assertThat(command.videoId()).isEqualTo("21d1ec6a-7c50-402e-acda-8bf722bf65af");
  }

  @ParameterizedTest(name = "FDH-409 케이스 50 {0}")
  @MethodSource("malformedVideos")
  @DisplayName(
      "FDH-409 케이스 50 — TVING E12345·E0032783060·e003278306, provider WAVVE, TVING에 netflixVideoId만, provider 1,"
          + " NETFLIX에 E003278306(그리고 소문자 tving·NETFLIX에 videoId 없음)은 모두 형식 위반으로 버린다")
  void malformedVideo(String body) {
    send(body);

    assertDropped();
  }

  @Test
  @DisplayName("FDH-409 케이스 51 — provider null과 netflixVideoId 81000201은 옛 모양 NETFLIX 보고로 받는다")
  void nullProviderIsLegacyNetflix() {
    send(video("null", null, "\"81000201\""));

    SyncOperationCommand command = accepted();
    assertThat(command.provider()).isEqualTo(OttProvider.NETFLIX);
    assertThat(command.videoId()).isEqualTo("81000201");
  }

  @Test
  @DisplayName(
      "FDH-409 — provider TVING·videoId E003278306은 TVING 보고, provider NETFLIX면 videoId를 보고 netflixVideoId는 읽지 않는다")
  void newShapes() {
    send(video("\"TVING\"", "\"E003278306\"", null));
    SyncOperationCommand tving = accepted();
    assertThat(tving.provider()).isEqualTo(OttProvider.TVING);
    assertThat(tving.videoId()).isEqualTo("E003278306");

    commands = mock(SyncCommandService.class);
    controller = new SyncStompController(commands);
    send(video("\"NETFLIX\"", "\"81000201\"", "\"not-a-number\""));
    SyncOperationCommand netflix = accepted();
    assertThat(netflix.provider()).isEqualTo(OttProvider.NETFLIX);
    assertThat(netflix.videoId()).isEqualTo("81000201");
  }

  @ParameterizedTest(name = "FDH-409 케이스 79 {0}")
  @ValueSource(strings = {"M000369589", "M38433", "M1"})
  @DisplayName(
      "FDH-409 케이스 79 — provider TVING·videoId M000369589·M38433·M1(영화 코드 1~9자리)은 TVING 보고로 받는다")
  void tvingMovieReport(String videoId) {
    send(video("\"TVING\"", "\"" + videoId + "\"", null));

    SyncOperationCommand command = accepted();
    assertThat(command.provider()).isEqualTo(OttProvider.TVING);
    assertThat(command.videoId()).isEqualTo(videoId);
  }

  @ParameterizedTest(name = "FDH-409 케이스 79 {0}")
  @ValueSource(strings = {"M", "M0003695890", "m000369589", "P000000001", "X000369589", "E12345"})
  @DisplayName(
      "FDH-409 케이스 79 — TVING M·M0003695890(10자리)·m000369589·P000000001·X000369589·E12345는 형식 위반으로 버린다")
  void malformedTvingMovieCode(String videoId) {
    send(video("\"TVING\"", "\"" + videoId + "\"", null));

    assertDropped();
  }

  @Test
  @DisplayName("FDH-409 케이스 79 — 넷플릭스 보고에 M000369589는 형식 위반으로 버린다(넷플릭스 식은 그대로)")
  void movieCodeIsNotNetflix() {
    send(video("\"NETFLIX\"", "\"M000369589\"", null));

    assertDropped();
  }
}
