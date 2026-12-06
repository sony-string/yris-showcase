package com.yris.admin.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.common.config.WebMvcConfig;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.health.contributor.HealthContributors;
import org.springframework.boot.health.registry.HealthContributorRegistry;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.RequestMappingInfoHandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * 인증 없이 닿을 수 있는 표면이 정확히 얼마나 되는가.
 *
 * <p>매핑된 엔드포인트를 <strong>사람이 적은 목록이 아니라 프레임워크가 아는 목록</strong>으로 순회한다 — 후속 스토리가 엔드포인트를 더해도 이 검사가 자동으로
 * 따라붙고, 빠뜨린 인증은 그 PR에서 드러난다.
 *
 * <p>헬스 프로브가 200을 주게 되면서 "인증이 죽으면 태스크가 healthy가 되지 못한다"는 배포 시점의 안전망이 사라졌다. 그 보증이 여기로 옮겨 왔다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class UnauthenticatedSurfaceIT {

  /** 애플리케이션이 매핑한 엔드포인트 전부. actuator가 등록하는 동명 타입과 구분해 이름으로 집는다. */
  @Autowired
  @Qualifier("requestMappingHandlerMapping")
  private RequestMappingHandlerMapping handlerMapping;

  @Autowired private MockMvcTester mvc;
  @Autowired private ApplicationContext applicationContext;
  @Autowired private Environment environment;
  @Autowired private HealthContributorRegistry healthContributorRegistry;

  @Nested
  @DisplayName("전수 검사")
  class EveryMappedEndpoint {

    @Test
    @DisplayName("화이트리스트 밖 엔드포인트는 세션 없이 전부 401이다")
    void rejectsUnauthenticatedRequests() {
      List<MappedEndpoint> protectedEndpoints =
          mappedEndpoints().stream()
              .filter(endpoint -> !WebMvcConfig.UNAUTHENTICATED_PATHS.contains(endpoint.pattern()))
              .toList();

      assertThat(protectedEndpoints).as("검사 대상이 0건이면 이 테스트는 아무것도 보증하지 않는다").isNotEmpty();

      for (MappedEndpoint endpoint : protectedEndpoints) {
        assertThat(call(endpoint))
            .as("%s %s", endpoint.method(), endpoint.uri())
            .hasStatus(HttpStatus.UNAUTHORIZED)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("unauthenticated");
      }
    }

    /**
     * 같이보기 작품 API 47개(FDH-230 SPEC §3.2, TMDB 배경 목록 #27·그룹 #28·#29·번호 #30~#32·정기 갱신 #33, TVING
     * T1~T8 — SPEC-FDH-409-admin §3.1, 쿠팡플레이 7개 — cowatch-extension#66 포함)가 순회 대상에 실제로 들어 있다 — 위 전수
     * 검사가 그 47개를 401로 확인한다(케이스 5).
     */
    @Test
    @DisplayName("같이보기 작품 매핑 47개(TVING 8개·쿠팡플레이 7개 포함)가 전수 검사 대상에 있고 전부 401이다 (FDH-230 케이스 5)")
    void coversCowatchTitleEndpoints() {
      List<MappedEndpoint> cowatch =
          mappedEndpoints().stream()
              .filter(endpoint -> endpoint.pattern().startsWith("/v1/cowatch-titles"))
              .toList();

      assertThat(cowatch).hasSize(47);
      assertThat(cowatch)
          .extracting(MappedEndpoint::pattern)
          .contains(
              "/v1/cowatch-titles/{cowatchTitleId}/tmdb-backdrops",
              "/v1/cowatch-titles/{cowatchTitleId}/tmdb-episode-groups",
              "/v1/cowatch-titles/{cowatchTitleId}/tmdb-episode-group",
              "/v1/cowatch-titles/{cowatchTitleId}/episodes/{cowatchEpisodeId}/number",
              "/v1/cowatch-titles/{cowatchTitleId}/episodes",
              "/v1/cowatch-titles/{cowatchTitleId}/episodes/{cowatchEpisodeId}",
              "/v1/cowatch-titles/{cowatchTitleId}/auto-refresh",
              "/v1/cowatch-titles/{cowatchTitleId}/coupang-play-previews",
              "/v1/cowatch-titles/{cowatchTitleId}/coupang-play-titles",
              "/v1/cowatch-titles/{cowatchTitleId}/coupang-play-refresh",
              "/v1/cowatch-titles/{cowatchTitleId}/coupang-play-refresh-failures",
              "/v1/cowatch-titles/{cowatchTitleId}/episodes/{cowatchEpisodeId}/coupang-play-link",
              "/v1/cowatch-titles/{cowatchTitleId}/coupang-play-titles/{coupangPlayTitleId}");
      for (MappedEndpoint endpoint : cowatch) {
        assertThat(call(endpoint))
            .as("%s %s", endpoint.method(), endpoint.uri())
            .hasStatus(HttpStatus.UNAUTHORIZED)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("unauthenticated");
      }
    }

    /** 회원 관리 경로 셋(FDH-296 · ARCH-FDH-294 §5)이 순회 대상에 있고 전부 401이다(SPEC-FDH-294-admin-be 케이스 63). */
    @Test
    @DisplayName("회원 관리 매핑 3개가 전수 검사 대상에 있고 전부 401이다 (FDH-296 케이스 63)")
    void coversMemberEndpoints() {
      List<MappedEndpoint> members =
          mappedEndpoints().stream()
              .filter(endpoint -> endpoint.pattern().startsWith("/v1/members"))
              .toList();

      assertThat(members)
          .extracting(endpoint -> endpoint.method() + " " + endpoint.pattern())
          .containsExactlyInAnyOrder(
              "POST /v1/members/search",
              "GET /v1/members/{uid}",
              "POST /v1/members/{uid}/nickname-changes");
      for (MappedEndpoint endpoint : members) {
        assertThat(call(endpoint))
            .as("%s %s", endpoint.method(), endpoint.uri())
            .hasStatus(HttpStatus.UNAUTHORIZED)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("unauthenticated");
      }
    }

    /** 챗봇 기록 경로 넷(ARCH-FDH-356 §5)이 순회 대상에 있고 전부 401이다(SPEC-FDH-356-admin-api 케이스 19). */
    @Test
    @DisplayName("챗봇 기록 매핑 4개가 전수 검사 대상에 있고 전부 401이다 (FDH-356 케이스 19)")
    void coversChatbotEndpoints() {
      List<MappedEndpoint> chatbot =
          mappedEndpoints().stream()
              .filter(endpoint -> endpoint.pattern().startsWith("/v1/chatbot"))
              .toList();

      assertThat(chatbot)
          .extracting(endpoint -> endpoint.method() + " " + endpoint.pattern())
          .containsExactlyInAnyOrder(
              "GET /v1/chatbot/turns",
              "GET /v1/chatbot/turns/{turnId}",
              "GET /v1/chatbot/conversations",
              "GET /v1/chatbot/conversations/{conversationId}");
      for (MappedEndpoint endpoint : chatbot) {
        assertThat(call(endpoint))
            .as("%s %s", endpoint.method(), endpoint.uri())
            .hasStatus(HttpStatus.UNAUTHORIZED)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("unauthenticated");
      }
    }

    /** 등장인물 탭 경로 셋(목록 · 결정 적재 · 결정 취소)이 순회 대상에 있고 전부 401이다(SPEC-FDH-355-identity-api 케이스 17). */
    @Test
    @DisplayName("등장인물 매핑 3개가 전수 검사 대상에 있고 전부 401이다 (FDH-368 케이스 17)")
    void coversCharacterEndpoints() {
      List<MappedEndpoint> character =
          mappedEndpoints().stream()
              .filter(endpoint -> endpoint.pattern().startsWith("/v1/anime/{animeId}/character"))
              .toList();

      assertThat(character)
          .extracting(endpoint -> endpoint.method() + " " + endpoint.pattern())
          .containsExactlyInAnyOrder(
              "GET /v1/anime/{animeId}/characters",
              "POST /v1/anime/{animeId}/character-decisions",
              "POST /v1/anime/{animeId}/character-decisions/{commandId}/cancel");
      for (MappedEndpoint endpoint : character) {
        assertThat(call(endpoint))
            .as("%s %s", endpoint.method(), endpoint.uri())
            .hasStatus(HttpStatus.UNAUTHORIZED)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("unauthenticated");
      }
    }

    /** 티어리스트 설정 경로 15개(ARCH-FDH-392 §5)가 순회 대상에 있고 전부 401이다(SPEC-FDH-392-admin-api 케이스 18). */
    @Test
    @DisplayName("티어리스트 설정 매핑 15개가 전수 검사 대상에 있고 전부 401이다 (FDH-398 케이스 18)")
    void coversTierListEndpoints() {
      List<MappedEndpoint> tierList =
          mappedEndpoints().stream()
              .filter(endpoint -> endpoint.pattern().startsWith("/v1/tier-list"))
              .toList();

      assertThat(tierList)
          .extracting(endpoint -> endpoint.method() + " " + endpoint.pattern())
          .containsExactlyInAnyOrder(
              "GET /v1/tier-list/items",
              "POST /v1/tier-list/items",
              "PATCH /v1/tier-list/items/{itemId}",
              "DELETE /v1/tier-list/items/{itemId}",
              "PUT /v1/tier-list/items/order",
              "PUT /v1/tier-list/items/{itemId}/poster",
              "GET /v1/tier-list/tmdb-posters",
              "GET /v1/tier-list/boards",
              "PATCH /v1/tier-list/boards/{boardId}",
              "DELETE /v1/tier-list/boards/{boardId}",
              "POST /v1/tier-list/boards/{boardId}/default-title",
              "GET /v1/tier-list/comments",
              "POST /v1/tier-list/comments/{commentId}/deletion",
              "GET /v1/tier-list/reports",
              "POST /v1/tier-list/reports/resolve",
              "GET /v1/tier-list/chat-reports",
              "POST /v1/tier-list/chat-reports/resolve");
      for (MappedEndpoint endpoint : tierList) {
        assertThat(call(endpoint))
            .as("%s %s", endpoint.method(), endpoint.uri())
            .hasStatus(HttpStatus.UNAUTHORIZED)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("unauthenticated");
      }
    }

    /**
     * 같이보기 시계 봇 경로 8개(ARCH-FDH-307 §5 ①)와 봇 계정 경로 3개(ARCH-FDH-336 §5 ①)가 순회 대상에 있고 전부 401이다
     * (SPEC-FDH-307-admin-be 케이스 122 · SPEC-FDH-336-admin-be 케이스 69). 접두를 {@code /v1/cowatch-bot}으로
     * 잡아 두 묶음을 함께 센다 — {@code /v1/cowatch-bots}만 보면 {@code /v1/cowatch-bot-accounts}가 빠진다.
     */
    @Test
    @DisplayName("시계 봇 매핑 8개 + 봇 계정 3개가 전수 검사 대상에 있고 전부 401이다 (FDH-320 케이스 122 · FDH-341 케이스 69)")
    void coversCowatchBotEndpoints() {
      List<MappedEndpoint> bots =
          mappedEndpoints().stream()
              .filter(endpoint -> endpoint.pattern().startsWith("/v1/cowatch-bot"))
              .toList();

      assertThat(bots)
          .extracting(endpoint -> endpoint.method() + " " + endpoint.pattern())
          .containsExactlyInAnyOrder(
              "GET /v1/cowatch-bots",
              "GET /v1/cowatch-bots/{botId}",
              "GET /v1/cowatch-bots/{botId}/events",
              "POST /v1/cowatch-bots",
              "POST /v1/cowatch-bots/{botId}/run",
              "POST /v1/cowatch-bots/{botId}/stop",
              "PUT /v1/cowatch-bots/{botId}/settings",
              "DELETE /v1/cowatch-bots/{botId}",
              "GET /v1/cowatch-bot-accounts",
              "POST /v1/cowatch-bot-accounts",
              "DELETE /v1/cowatch-bot-accounts/{uid}");
      for (MappedEndpoint endpoint : bots) {
        assertThat(call(endpoint))
            .as("%s %s", endpoint.method(), endpoint.uri())
            .hasStatus(HttpStatus.UNAUTHORIZED)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("unauthenticated");
      }
    }

    /** 같이보기 편성표 경로 셋(조회·운영 편성 넣기·취소)이 순회 대상에 있고 전부 401이다 — 시계 봇 관리와 같이 로그인 세션 하나로 연다. */
    @Test
    @DisplayName("편성표 매핑 3개가 전수 검사 대상에 있고 전부 401이다")
    void coversCowatchScheduleEndpoints() {
      List<MappedEndpoint> schedule =
          mappedEndpoints().stream()
              .filter(endpoint -> endpoint.pattern().startsWith("/v1/cowatch-schedule"))
              .toList();

      assertThat(schedule)
          .extracting(endpoint -> endpoint.method() + " " + endpoint.pattern())
          .containsExactlyInAnyOrder(
              "GET /v1/cowatch-schedule",
              "POST /v1/cowatch-schedule/slots",
              "DELETE /v1/cowatch-schedule/slots/{slotId}");
      for (MappedEndpoint endpoint : schedule) {
        assertThat(call(endpoint))
            .as("%s %s", endpoint.method(), endpoint.uri())
            .hasStatus(HttpStatus.UNAUTHORIZED)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("unauthenticated");
      }
    }

    /** 닉네임 검토 경로 둘(목록·「문제없음 확인」)이 순회 대상에 있고 전부 401이다. */
    @Test
    @DisplayName("닉네임 검토 매핑 2개가 전수 검사 대상에 있고 전부 401이다 (FDH-329 케이스 56)")
    void coversNicknameReviewEndpoints() {
      List<MappedEndpoint> reviews =
          mappedEndpoints().stream()
              .filter(endpoint -> endpoint.pattern().startsWith("/v1/nickname-reviews"))
              .toList();

      assertThat(reviews)
          .extracting(endpoint -> endpoint.method() + " " + endpoint.pattern())
          .containsExactlyInAnyOrder(
              "GET /v1/nickname-reviews", "POST /v1/nickname-reviews/{uid}/confirm");
      for (MappedEndpoint endpoint : reviews) {
        assertThat(call(endpoint))
            .as("%s %s", endpoint.method(), endpoint.uri())
            .hasStatus(HttpStatus.UNAUTHORIZED)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("unauthenticated");
      }
    }

    /** 닉네임 AI 판정 설정 경로 넷(기준값·거절 시도 한도의 조회·변경)이 순회 대상에 있고 전부 401이다 — 권한 등급 없이 로그인 세션 하나로 연다. */
    @Test
    @DisplayName("닉네임 AI 설정 매핑 4개가 전수 검사 대상에 있고 전부 401이다 (FDH-329 케이스 56)")
    void coversNicknameAiSettingEndpoints() {
      List<MappedEndpoint> settings =
          mappedEndpoints().stream()
              .filter(endpoint -> endpoint.pattern().startsWith("/v1/nickname-ai"))
              .toList();

      assertThat(settings)
          .extracting(endpoint -> endpoint.method() + " " + endpoint.pattern())
          .containsExactlyInAnyOrder(
              "GET /v1/nickname-ai/thresholds",
              "PUT /v1/nickname-ai/thresholds",
              "GET /v1/nickname-ai/attempt-limit",
              "PUT /v1/nickname-ai/attempt-limit");
      for (MappedEndpoint endpoint : settings) {
        assertThat(call(endpoint))
            .as("%s %s", endpoint.method(), endpoint.uri())
            .hasStatus(HttpStatus.UNAUTHORIZED)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("unauthenticated");
      }
    }

    @Test
    @DisplayName("보호 엔드포인트가 실제로 목록에 있다 — 인증 슬라이스가 자기 것을 스스로 검사한다")
    void coversTheSessionEndpoint() {
      assertThat(mappedEndpoints()).extracting(MappedEndpoint::pattern).contains("/auth/session");
    }

    /**
     * 애플리케이션 밖에서 매핑된 경로까지 포함해 미인증 표면을 센다.
     *
     * <p>actuator는 자기 핸들러 매핑을 따로 등록하고 <strong>거기에는 인증 인터셉터가 붙지 않는다</strong>. 그래서 위 전수 검사만으로는 노출 목록을
     * 한 글자 늘리는 변경이 아무 테스트도 건드리지 않고 지나간다 — 그 경로를 여기서 막는다.
     */
    @Test
    @DisplayName("애플리케이션 밖에서 매핑된 경로도 화이트리스트가 아니면 열려 있지 않다")
    void noOpenEndpointsOutsideTheApplicationMapping() {
      List<MappedEndpoint> outside = endpointsOutsideApplicationMapping();

      assertThat(outside).as("actuator가 아무것도 매핑하지 않았다면 헬스 프로브가 죽은 것이다").isNotEmpty();

      for (MappedEndpoint endpoint : outside) {
        if (WebMvcConfig.UNAUTHENTICATED_PATHS.contains(endpoint.pattern())) {
          continue;
        }
        assertThat(call(endpoint))
            .as("%s %s", endpoint.method(), endpoint.uri())
            .hasStatus4xxClientError();
      }
    }

    @Test
    @DisplayName("actuator 노출 목록이 헬스 하나다 — 이 목록이 그 표면을 정하는 실질적인 장치다")
    void actuatorExposesOnlyHealth() {
      assertThat(environment.getProperty("management.endpoints.web.exposure.include"))
          .isEqualTo("health");
    }

    @Test
    @DisplayName("화이트리스트 상수가 정확히 세 경로다")
    void whitelistHasExactlyThreePaths() {
      // 늘리면 이 단언이 깨진다 — 무인증 표면이 느는 변경은 리뷰에 걸려야 한다.
      assertThat(WebMvcConfig.UNAUTHENTICATED_PATHS)
          .containsExactly("/auth/login", "/auth/logout", "/actuator/health");
    }
  }

  @Nested
  @DisplayName("헬스 프로브")
  class HealthProbe {

    @Test
    @DisplayName("세션 없이 200을 주고 상태 한 글자만 담는다")
    void answersWithStatusOnly() {
      assertThat(mvc.get().uri("/actuator/health").exchange())
          .hasStatusOk()
          .bodyText()
          .isEqualTo("{\"status\":\"UP\"}");
    }

    @Test
    @DisplayName("프로브가 세션도 쿠키도 만들지 않는다")
    void createsNoSession() {
      MvcTestResult result = mvc.get().uri("/actuator/health").exchange();

      assertThat(result.getResponse().getHeader(HttpHeaders.SET_COOKIE)).isNull();
      assertThat(result.getRequest().getSession(false)).isNull();
    }

    /**
     * 헬스가 무엇을 보고 상태를 정하는지 등록부에서 직접 센다.
     *
     * <p>DataSource를 핑하는 기여자가 하나라도 붙으면 남의 논리 DB가 죽는 순간 헬스가 503으로 내려가고 ALB가 어드민 태스크를 걷어 간다 — "이미
     * 로그인한 사람은 DB가 죽어도 계속 쓴다"가 배포 환경에서 거짓이 된다. 프로브에 필요한 것은 프로세스가 살아 있다는 사실 하나다.
     */
    @Test
    @DisplayName("헬스가 DB·Redis에 묶이지 않는다 — 남의 논리 DB나 Redis가 죽어도 태스크가 내려가지 않는다")
    void doesNotDependOnDatabases() {
      assertThat(healthContributorRegistry.stream().map(HealthContributors.Entry::name))
          .as("헬스 기여자 목록")
          .doesNotContain("db", "redis");
    }
  }

  @Nested
  @DisplayName("actuator 노출 목록")
  class ActuatorExposure {

    /**
     * 노출 목록 밖의 경로는 actuator가 아예 매핑하지 않는다.
     *
     * <p>매핑이 없으면 요청은 정적 리소스 핸들러로 흘러 인증 인터셉터에 잡히므로 응답은 404가 아니라 401이다. 어느 쪽이든 actuator 데이터는 나가지 않는다
     * — 이 검사가 고정하는 것은 상태코드가 아니라 <strong>2xx가 아님</strong>이다.
     */
    @Test
    @DisplayName("헬스 밖의 엔드포인트는 데이터를 내주지 않는다")
    void exposesNothingElse() {
      for (String endpoint : List.of("env", "beans", "configprops", "heapdump", "mappings")) {
        assertThat(mvc.get().uri("/actuator/" + endpoint).exchange())
            .as("/actuator/%s", endpoint)
            .hasStatus4xxClientError();
      }
    }

    @Test
    @DisplayName("링크 목록 페이지도 열지 않는다 — 미인증 표면은 세 경로뿐이다")
    void hidesTheDiscoveryPage() {
      assertThat(mvc.get().uri("/actuator").exchange()).hasStatus4xxClientError();
    }

    @Test
    @DisplayName("헬스 상세도 컴포넌트도 내려주지 않는다")
    void hidesHealthComponents() {
      assertThat(mvc.get().uri("/actuator/health/db").exchange()).hasStatus4xxClientError();
    }

    @Test
    @DisplayName("liveness·readiness 프로브 경로도 열려 있지 않다")
    void hidesAvailabilityProbes() {
      for (String probe : List.of("liveness", "readiness")) {
        assertThat(mvc.get().uri("/actuator/health/" + probe).exchange())
            .as("/actuator/health/%s", probe)
            .hasStatus4xxClientError();
      }
    }
  }

  /**
   * 프레임워크가 아는 매핑 전부.
   *
   * @param method 호출에 쓸 메서드. 메서드 조건이 없는 매핑은 GET으로 본다
   * @param pattern 화이트리스트와 대조할 원본 패턴
   * @param uri 경로 변수를 채운 실제 호출 대상
   * @param consumes 그 매핑이 받는 미디어 타입. 안 맞으면 415로 끝나 인증 검사에 닿지도 못하므로 매핑에서 그대로 읽어 쓴다
   */
  private record MappedEndpoint(
      HttpMethod method, String pattern, String uri, MediaType consumes) {}

  private List<MappedEndpoint> mappedEndpoints() {
    return endpointsOf(handlerMapping);
  }

  /** actuator처럼 애플리케이션 매핑 밖에서 자기 경로를 등록하는 쪽. */
  private List<MappedEndpoint> endpointsOutsideApplicationMapping() {
    return applicationContext
        .getBeansOfType(RequestMappingInfoHandlerMapping.class)
        .values()
        .stream()
        .filter(mapping -> mapping != handlerMapping)
        .map(this::endpointsOf)
        .flatMap(List::stream)
        .toList();
  }

  private List<MappedEndpoint> endpointsOf(RequestMappingInfoHandlerMapping mapping) {
    List<MappedEndpoint> endpoints = new ArrayList<>();
    for (Map.Entry<RequestMappingInfo, HandlerMethod> entry :
        mapping.getHandlerMethods().entrySet()) {
      RequestMappingInfo info = entry.getKey();
      Set<String> patterns = info.getPathPatternsCondition().getPatternValues();
      Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
      MediaType consumes = consumedMediaType(info);
      for (String pattern : patterns) {
        if (methods.isEmpty()) {
          endpoints.add(
              new MappedEndpoint(HttpMethod.GET, pattern, callableUri(pattern), consumes));
          continue;
        }
        for (RequestMethod method : methods) {
          endpoints.add(
              new MappedEndpoint(
                  HttpMethod.valueOf(method.name()), pattern, callableUri(pattern), consumes));
        }
      }
    }
    return endpoints;
  }

  /** 경로 변수도 와일드카드도 값이 무엇이든 인증 판정에 영향을 주지 않는다. */
  private static String callableUri(String pattern) {
    return pattern.replaceAll("\\{\\*?[^/}]+}", "1").replace("/**", "/1");
  }

  /**
   * 매핑이 선언한 미디어 타입. 선언이 없으면 JSON으로 본다.
   *
   * <p>선언을 읽지 않고 JSON으로 고정하면, 멀티파트를 받는 엔드포인트가 <strong>415로 끝나 인증 검사에 닿지도 못한다</strong> — 그러면 이 전수
   * 검사가 그 엔드포인트에 대해 아무것도 보증하지 않으면서 초록이 된다.
   */
  private static MediaType consumedMediaType(RequestMappingInfo info) {
    return info.getConsumesCondition().getConsumableMediaTypes().stream()
        .findFirst()
        .orElse(MediaType.APPLICATION_JSON);
  }

  private MvcTestResult call(MappedEndpoint endpoint) {
    if (endpoint.method() == HttpMethod.GET || endpoint.method() == HttpMethod.HEAD) {
      return mvc.method(endpoint.method()).uri(endpoint.uri()).exchange();
    }
    if (MediaType.MULTIPART_FORM_DATA.equalsTypeAndSubtype(endpoint.consumes())) {
      return mvc.perform(
          MockMvcRequestBuilders.multipart(endpoint.method(), endpoint.uri())
              .file(new MockMultipartFile("file", new byte[] {1})));
    }
    // 바디를 받는 엔드포인트가 미디어 타입 때문에 415로 끝나면 인증 검사에 닿지도 못한다.
    return mvc.method(endpoint.method())
        .uri(endpoint.uri())
        .contentType(endpoint.consumes())
        .content("{}")
        .exchange();
  }
}
