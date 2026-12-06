package com.yris.cowatch.room;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.exception.GlobalExceptionHandler;
import com.yris.cowatch.testsupport.CapturedLogs;
import com.yris.cowatch.testsupport.TestTokens;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 요청 본문 JSON 타입 엄격 — 타입이 어긋난 칸은 바꿔 받지 않고 400이며, 응답·로그에 값을 싣지 않고 아무것도 쓰지 않는다. */
class RequestBodyTypeIntegrationTest extends RoomIntegrationTestSupport {

  private static final String SUMMARY = "cowatch:room:lobby:summary";

  private static String createBody(String title, String cowatchTitleId, String start) {
    return """
        {"title": %s, "visibility": "PUBLIC", "cowatchTitleId": %s,
         "episodeRange": {"startCowatchEpisodeId": %s, "endCowatchEpisodeId": 4138}}
        """
        .formatted(title, cowatchTitleId, start);
  }

  static Stream<Arguments> mistypedCreates() {
    return Stream.of(
        Arguments.of(
            "cowatchTitleId 17.5", createBody("\"t\"", "17.5", "4127"), "cowatchTitleId", "17.5"),
        Arguments.of(
            "cowatchTitleId 1.7e1",
            createBody("\"t\"", "1.7e1", "4127"),
            "cowatchTitleId",
            "1.7e1"),
        Arguments.of(
            "cowatchTitleId \"17\"",
            createBody("\"t\"", "\"17\"", "4127"),
            "cowatchTitleId",
            "\"17\""),
        Arguments.of(
            "startCowatchEpisodeId 4127.5",
            createBody("\"t\"", "17", "4127.5"),
            "episodeRange.startCowatchEpisodeId",
            "4127.5"),
        Arguments.of("title 123", createBody("123", "17", "4127"), "title", "123"),
        Arguments.of("title true", createBody("true", "17", "4127"), "title", "true"));
  }

  private long roomsCreatedBy(UUID user) {
    return jdbc.sql("SELECT count(*) FROM room WHERE created_by = :u")
        .param("u", user)
        .query(Long.class)
        .single();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("mistypedCreates")
  @DisplayName("생성 본문의 칸 타입이 어긋나면 400 invalid-request이고 detail에 칸 이름만 있으며 RDS·Redis에 아무것도 쓰지 않는다")
  void rejectsMistypedCreate(String label, String body, String field, String value)
      throws Exception {
    long summariesBefore = redis.opsForHash().size(SUMMARY);

    try (CapturedLogs logs = CapturedLogs.of(GlobalExceptionHandler.class)) {
      MvcTestResult result = create(U3, body);

      assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
      assertThat(problemType(result)).isEqualTo("invalid-request");
      assertThat(json(result).get("detail").asString()).isEqualTo(field + " 값의 타입이 올바르지 않습니다");
      assertThat(result.getResponse().getContentAsString()).doesNotContain(value);
      assertThat(logs.warnings())
          .singleElement()
          .asString()
          .endsWith("field=" + field)
          .doesNotContain(value);
    }
    assertThat(roomsCreatedBy(U3)).isZero();
    assertThat(redis.opsForHash().size(SUMMARY)).isEqualTo(summariesBefore);
  }

  @Test
  @DisplayName("모든 칸의 타입이 맞는 생성은 200이다")
  void acceptsExactTypes() {
    assertThat(create(U3, createBody("\"t\"", "17", "4127"))).hasStatusOk();
  }

  @Test
  @DisplayName("공개방 입장 본문의 입장 코드가 숫자면 400 invalid-request이고 참여하지 않는다")
  void rejectsNumericJoinCode() throws Exception {
    assertThat(get(U1, R1)).hasStatusOk();

    MvcTestResult result =
        mvc.post()
            .uri("/v1/rooms/{roomId}/join", R1)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(U5))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"joinCode\": 123456}")
            .exchange();

    assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
    assertThat(problemType(result)).isEqualTo("invalid-request");
    assertThat(json(result).get("detail").asString()).isEqualTo("joinCode 값의 타입이 올바르지 않습니다");
    assertThat(result.getResponse().getContentAsString()).doesNotContain("123456");
    assertThat(redis.opsForSet().isMember(members(R1), U5.toString())).isFalse();
  }

  @Test
  @DisplayName("문법이 깨진 본문은 칸 이름 없이 고정 문구로 400 invalid-request다")
  void rejectsBrokenJson() {
    MvcTestResult result = create(U3, "{\"title\": ");

    assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
    assertThat(problemType(result)).isEqualTo("invalid-request");
    assertThat(json(result).get("detail").asString()).isEqualTo("요청 본문을 읽을 수 없습니다");
  }
}
