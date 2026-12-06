package com.yris.cowatch.room;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Tag;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 로비 검색·필터 값이 앱 로그와 지표로 새지 않는지 — 성공·400·빈 결과 요청을 모두 섞어 앱 전체 로그와 지표 레지스트리를 훑는다.
 *
 * <p>값은 로그에 우연히 섞일 수 없는 모양으로 고른다. 흔한 숫자·단어는 시각·다른 로그와 겹쳐 단언이 거짓으로 깨진다.
 */
class LobbyNoExportIntegrationTest extends LobbyIntegrationTestSupport {

  private static final String TITLE = "반출금지검색어qz";
  private static final String TOO_LONG_TITLE = "반출금지긴검색어".repeat(7);
  private static final String UNKNOWN_TITLE_ID = "9876543";
  private static final String BAD_CURSOR = "eyJ4IjoicmVqZWN0ZWQtY3Vyc29yLXF6In0";
  private static final List<String> APP_METER_PREFIXES = List.of("yris.", "http.", "spring.");

  /** 앱·요청 계층이 내는 지표 이름만 모은다. {@code jvm.gc.pause}처럼 런타임이 아무 때나 처음 만드는 지표는 요청과 무관하게 생겨 비교에서 뺀다. */
  private Set<String> appMeterNames() {
    return meters.getMeters().stream()
        .map(meter -> meter.getId().getName())
        .filter(name -> APP_METER_PREFIXES.stream().anyMatch(name::startsWith))
        .collect(Collectors.toSet());
  }

  private List<String> meterTagValues() {
    return meters.getMeters().stream()
        .map(Meter::getId)
        .flatMap(id -> id.getTags().stream())
        .map(Tag::getValue)
        .toList();
  }

  @Test
  @DisplayName("검색·필터 요청의 앱 로그와 지표에 검색어·필터 값이 없고, 검색 요청에만 생기는 앱 지표가 없다")
  void keepsSearchValuesOutOfLogsAndMetrics() {
    for (int i = 0; i < 30; i++) {
      seed(a1(TITLE + " " + i).privateRoom());
    }
    assertThat(lobby()).hasStatusOk();
    assertThat(lobby("sort", "bogus")).hasStatus4xxClientError();
    Set<String> plainMeters = appMeterNames();
    String cursor;

    try (CapturedLogs logs = CapturedLogs.root()) {
      MvcTestResult first =
          lobby(
              "title",
              TITLE,
              "visibility",
              "PRIVATE",
              "sort",
              "created_at_desc",
              "cowatchTitleId",
              "17");
      assertThat(roomIds(first)).hasSize(24);
      cursor = nextCursor(first);
      assertThat(
              lobby(
                  "title", TITLE,
                  "visibility", "PRIVATE",
                  "sort", "created_at_desc",
                  "cowatchTitleId", "17",
                  "cursor", cursor))
          .hasStatusOk();
      assertThat(lobby("title", TITLE, "cursor", BAD_CURSOR)).hasStatus4xxClientError();
      assertThat(lobby("title", TOO_LONG_TITLE)).hasStatus4xxClientError();
      assertThat(lobby("cowatchTitleId", UNKNOWN_TITLE_ID, "title", TITLE)).hasStatusOk();

      assertThat(logs.fullTexts())
          .allSatisfy(
              text ->
                  assertThat(text)
                      .doesNotContain(TITLE)
                      .doesNotContain("반출금지")
                      .doesNotContain(cursor)
                      .doesNotContain(BAD_CURSOR)
                      .doesNotContain(UNKNOWN_TITLE_ID)
                      .doesNotContain("created_at_desc"));
    }

    assertThat(appMeterNames()).isSubsetOf(plainMeters);
    assertThat(meterTagValues())
        .noneMatch(
            value ->
                value.contains("반출금지")
                    || value.contains(cursor)
                    || value.contains(BAD_CURSOR)
                    || value.contains(UNKNOWN_TITLE_ID)
                    || value.contains("created_at_desc")
                    || value.contains("PRIVATE"));
  }
}
