package com.yris.cowatch.room;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.R2;
import static com.yris.cowatch.common.stub.StubFixtures.R2_JOIN_CODE;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

import com.yris.cowatch.common.exception.GlobalExceptionHandler;
import com.yris.cowatch.common.security.JoinCodeHasher;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.service.RoomCommandService;
import com.yris.cowatch.room.service.RoomLifecycle;
import com.yris.cowatch.testsupport.CapturedLogs;
import com.yris.cowatch.testsupport.TestTokens;
import io.lettuce.core.RedisCommandTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 입장 코드 로그 반출 — 생성·입장의 성공·거절·장애 경로마다 콘솔 출력(운영 로그와 같은 구조화 로그) 어디에도 코드와 해시 문자열이 없는지 본다.
 *
 * <p>로그 출력 단에 마스킹 필터를 두지 않으므로, 요청 경로를 하나씩 지나가며 확인하는 것이 방어선이다. 주입하는 Redis 장애는 실제 Lettuce 시간 초과와 같은
 * 모양이다.
 */
@ExtendWith(OutputCaptureExtension.class)
class RoomJoinCodeLogIntegrationTest extends RoomIntegrationTestSupport {

  /** 생성에 쓰는 코드 — 다른 어떤 값과도 겹치지 않게 고른다. */
  private static final String CREATE_CODE = "Zq7Xw9Pk2";

  private static final String WRONG_CODE = "Wr0ngC0de9";

  /** 따옴표 없이 보낸 코드 — 파서가 이 조각을 오류 메시지에 그대로 싣는다. */
  private static final String UNQUOTED_CODE = "x" + R2_JOIN_CODE;

  @MockitoSpyBean JoinCodeHasher hasher;
  @MockitoSpyBean RoomRedisRepository roomRedis;
  @Autowired RoomLifecycle lifecycle;

  private final List<String> secrets = new ArrayList<>();

  @BeforeEach
  void knowSecrets() {
    get(U2, R2);
    secrets.add(R2_JOIN_CODE);
    secrets.add(CREATE_CODE);
    secrets.add(WRONG_CODE);
    secrets.add(UNQUOTED_CODE);
    secrets.add(String.valueOf(redis.opsForHash().get(info(R2), "joinCodeHash")));
  }

  enum Scenario {
    CREATE_SUCCESS(null),
    CREATE_MODERATION_REJECTED(null),
    CREATE_LOCKED(null),
    CREATE_SCRIPT_FAILURE(null),
    CREATE_PUBLIC_WITH_CODE(null),
    CREATE_MALFORMED_CODE("FORMAT_INVALID"),
    JOIN_SUCCESS("NEW"),
    JOIN_WRONG_CODE("WRONG_CODE"),
    JOIN_MALFORMED_CODE("FORMAT_INVALID"),
    JOIN_WITHOUT_CODE("CODE_REQUIRED"),
    JOIN_KICKED_WITH_CODE("kicked"),
    JOIN_ENDED_WITH_CODE("room-ended"),
    JOIN_PUBLIC_WITH_CODE("NEW"),
    JOIN_COUNTER_FAILURE("error"),
    JOIN_END_AFTER_MATCH("room-ended"),
    JOIN_KICK_AFTER_MATCH("kicked"),
    JOIN_MATCH_FAILURE("error"),
    JOIN_RELEASE_FAILURE("error"),
    JOIN_MALFORMED_JSON(null);

    /** 이 경로의 room.join·room.create 결과 — 없으면 결과를 보지 않는다. */
    final String result;

    Scenario(String result) {
      this.result = result;
    }
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(Scenario.class)
  @DisplayName("생성·입장 경로 어디서도 입장 코드와 해시가 로그에 남지 않고, 경로별 결과가 기록된다")
  void keepsCodesOutOfLogs(Scenario scenario, CapturedOutput output) throws Exception {
    try (CapturedLogs logs = CapturedLogs.of(RoomCommandService.class)) {
      run(scenario);

      if (scenario.result != null) {
        assertThat(logs.events())
            .extracting(event -> String.valueOf(event.keyValues().get("result")))
            .contains(scenario.result);
      }
    }

    String all = output.getAll();
    for (String secret : secrets) {
      assertThat(all).as(scenario + " — " + secret).doesNotContain(secret);
    }
  }

  private void run(Scenario scenario) throws Exception {
    switch (scenario) {
      case CREATE_SUCCESS -> {
        MvcTestResult result = create(U3, privateRoom("비번방 정주행", CREATE_CODE));
        assertThat(result).hasStatusOk();
        secrets.add(
            jdbc.sql("SELECT join_code_hash FROM room WHERE room_uid = :uid")
                .param("uid", uidOf(json(result).get("roomId").asString()))
                .query(String.class)
                .single());
      }
      case CREATE_MODERATION_REJECTED -> create(U3, privateRoom("바보 방", CREATE_CODE));
      case CREATE_LOCKED -> {
        redis.opsForValue().set("cowatch:room:create-lock:" + U3, "someone-else");
        create(U3, privateRoom("잠금 중", CREATE_CODE));
      }
      case CREATE_SCRIPT_FAILURE -> {
        doThrow(redisTimeout()).when(roomRedis).create(any(), any(), any());
        create(U3, privateRoom("스크립트 실패", CREATE_CODE));
      }
      case CREATE_PUBLIC_WITH_CODE ->
          create(
              U3,
              """
              {"title": "공개방", "visibility": "PUBLIC", "cowatchTitleId": 17, "joinCode": "%s",
               "episodeRange": {"startCowatchEpisodeId": 4127, "endCowatchEpisodeId": 4138}}
              """
                  .formatted(CREATE_CODE));
      case CREATE_MALFORMED_CODE -> create(U3, privateRoom("형식 위반", CREATE_CODE + "!"));
      case JOIN_SUCCESS -> joinCode(U3, R2, R2_JOIN_CODE);
      case JOIN_WRONG_CODE -> joinCode(U3, R2, WRONG_CODE);
      case JOIN_MALFORMED_CODE -> joinCode(U3, R2, WRONG_CODE + " !");
      case JOIN_WITHOUT_CODE -> joinWithoutCode(U3, R2);
      case JOIN_KICKED_WITH_CODE -> {
        joinCode(U3, R2, R2_JOIN_CODE);
        mvc.post()
            .uri("/v1/rooms/{roomId}/kick", R2)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(U2))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"userId\": \"" + U3 + "\"}")
            .exchange();
        joinCode(U3, R2, R2_JOIN_CODE);
      }
      case JOIN_ENDED_WITH_CODE -> {
        lifecycle.end(R2, "EMPTY_TIMEOUT");
        joinCode(U3, R2, R2_JOIN_CODE);
      }
      case JOIN_PUBLIC_WITH_CODE -> joinCode(U5, R1, R2_JOIN_CODE);
      case JOIN_COUNTER_FAILURE -> {
        doThrow(redisTimeout()).when(roomRedis).reserveJoinAttempt(eq(U3), any(), anyInt(), any());
        joinCode(U3, R2, R2_JOIN_CODE);
      }
      case JOIN_END_AFTER_MATCH -> {
        doAnswer(
                invocation -> {
                  Object released = invocation.callRealMethod();
                  lifecycle.end(R2, "EMPTY_TIMEOUT");
                  return released;
                })
            .when(roomRedis)
            .releaseJoinAttempt(U3, null);
        joinCode(U3, R2, R2_JOIN_CODE);
      }
      case JOIN_KICK_AFTER_MATCH -> {
        doAnswer(
                invocation -> {
                  Object released = invocation.callRealMethod();
                  redis.opsForSet().add(kicked(R2), U3.toString());
                  return released;
                })
            .when(roomRedis)
            .releaseJoinAttempt(U3, null);
        joinCode(U3, R2, R2_JOIN_CODE);
      }
      case JOIN_MATCH_FAILURE -> {
        doThrow(new IllegalStateException("bcrypt failure"))
            .when(hasher)
            .matches(anyString(), anyString());
        joinCode(U3, R2, R2_JOIN_CODE);
      }
      case JOIN_RELEASE_FAILURE -> {
        doThrow(redisTimeout()).when(roomRedis).releaseJoinAttempt(U3, null);
        joinCode(U3, R2, R2_JOIN_CODE);
      }
      case JOIN_MALFORMED_JSON ->
          mvc.post()
              .uri("/v1/rooms/{roomId}/join", R2)
              .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(U3))
              .contentType(MediaType.APPLICATION_JSON)
              .content("{\"joinCode\": " + UNQUOTED_CODE + "}")
              .exchange();
    }
  }

  @Test
  @DisplayName("본문 검증 실패는 틀린 필드 이름만 WARN으로 남기고 함께 온 입장 코드는 남기지 않는다")
  void logsOnlyFieldNamesOnValidationFailure(CapturedOutput output) {
    try (CapturedLogs logs = CapturedLogs.of(GlobalExceptionHandler.class)) {
      MvcTestResult result =
          create(
              U3,
              """
              {"title": null, "visibility": "PRIVATE", "cowatchTitleId": 17, "joinCode": "%s",
               "episodeRange": {"startCowatchEpisodeId": 4127, "endCowatchEpisodeId": 4138}}
              """
                  .formatted(CREATE_CODE));

      assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
      assertThat(logs.warnings()).containsExactly("request validation failed fields=[title]");
    }
    assertThat(output.getAll()).doesNotContain(CREATE_CODE);
  }

  private static QueryTimeoutException redisTimeout() {
    return new QueryTimeoutException(
        "Redis command timed out",
        new RedisCommandTimeoutException("Command timed out after 500 millisecond(s)"));
  }

  private static String privateRoom(String title, String code) {
    return """
        {"title": %s, "visibility": "PRIVATE", "cowatchTitleId": 17, "joinCode": %s,
         "episodeRange": {"startCowatchEpisodeId": 4127, "endCowatchEpisodeId": 4138}}
        """
        .formatted(JSON.writeValueAsString(title), JSON.writeValueAsString(code));
  }

  private MvcTestResult joinCode(UUID user, String roomId, String code) {
    return mvc.post()
        .uri("/v1/rooms/{roomId}/join", roomId)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(user))
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"joinCode\": " + JSON.writeValueAsString(code) + "}")
        .exchange();
  }

  private MvcTestResult joinWithoutCode(UUID user, String roomId) {
    return mvc.post()
        .uri("/v1/rooms/{roomId}/join", roomId)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(user))
        .exchange();
  }
}
