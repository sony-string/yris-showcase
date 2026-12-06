package com.yris.admin.curation.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.ACCOUNT_ID;
import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;

import com.yris.admin.curation.dto.interdomain.command.ApplyPublishedSetCommand;
import com.yris.admin.curation.dto.interdomain.command.CreateSectionCommand;
import com.yris.admin.curation.dto.interdomain.command.CreateSectionCommand.ItemInput;
import com.yris.admin.curation.dto.interdomain.command.DeleteSectionCommand;
import com.yris.admin.curation.dto.interdomain.command.SaveSectionCommand;
import com.yris.admin.curation.dto.interdomain.query.CurationPageQuery;
import com.yris.admin.curation.dto.interdomain.result.CurationPageResult;
import com.yris.admin.curation.dto.interdomain.result.CurationReleasesResult;
import com.yris.admin.curation.exception.CurationException;
import com.yris.admin.curation.service.CurationService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 큐레이션 여섯 엔드포인트의 HTTP 경계 — <strong>계약 필드 이름·형태가 그대로 나가는가</strong>.
 *
 * <p>service를 목으로 세운다. 정렬·조인·트랜잭션은 통합 테스트가 실제 표 위에서 보고, 여기서는 화면 스키마가 붙잡는 것들을 본다: 저작 텍스트가 언제나
 * <strong>객체</strong>로 나가는가(미저작 언어만 null), 게시 여부를 가르는 값이 {@code publishedOrder} 하나인가, 행위자가 본문이 아니라
 * 세션에서 오는가.
 *
 * <p>게시 구성 반영이 저장과 같은 동사·다른 자리라, 리터럴 경로가 변수 경로로 새지 않는지도 여기서만 확인할 수 있다.
 */
@WebMvcTest({CurationController.class, CurationReleaseController.class})
@Import(AdminSessionTestSupport.class)
class CurationControllerTest {

  private static final Instant UPDATED_AT = Instant.parse("2026-08-14T03:00:00Z");

  @Autowired private MockMvcTester mvc;

  @MockitoBean private CurationService curationService;

  @Nested
  @DisplayName("페이지 모수 조회")
  class Page {

    @Test
    @DisplayName("섹션과 항목이 계약 필드 이름으로 한 응답에 실린다")
    void serializesSectionsWithContractFieldNames() {
      given(curationService.page(any()))
          .willReturn(new CurationPageResult(List.of(published(), archived())));

      assertThat(get("/v1/curations"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"sections": [
                {"sectionId": 1, "slug": "beginner-friendly",
                 "title": {"ko": "입문용", "en": "Beginner Friendly"},
                 "subtitle": {"ko": "처음 보는 사람에게", "en": null},
                 "publishedOrder": 1, "updatedAt": "2026-08-14T03:00:00Z",
                 "items": [{"animeId": 21, "displayTitle": "원피스",
                            "coverUrl": "https://cdn.example.com/covers/one-piece.jpg",
                            "genreCode": "adventure", "totalEpisodes": 1100,
                            "isOpened": true, "displayOrder": 1,
                            "recommendationReason": {"ko": "긴 여정의 시작", "en": null}}]},
                {"sectionId": 2, "slug": "autumn-2026",
                 "title": {"ko": "이번 분기", "en": null},
                 "subtitle": {"ko": null, "en": null},
                 "publishedOrder": null, "updatedAt": "2026-08-14T03:00:00Z",
                 "items": []}]}
              """);
    }

    /** 화면 스키마가 객체를 필수로 받는다 — 미저작을 «키 없음»이나 «객체 자체 null»로 접으면 편집기가 입력란을 못 그린다. */
    @Test
    @DisplayName("미저작 언어는 키가 사라지지 않고 객체 안 null로 나간다")
    void keepsUnauthoredLanguagesAsNullInsideTheObject() {
      given(curationService.page(any())).willReturn(new CurationPageResult(List.of(archived())));

      assertThat(get("/v1/curations"))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.sections[0].subtitle")
          .asMap()
          .containsOnlyKeys("ko", "en")
          .containsEntry("ko", null);
    }

    /** 정렬은 서버가 끝낸 값이라 화면은 받은 순서 그대로 그린다 — 직렬화가 순서를 흔들면 게시 순서가 뒤바뀐다. */
    @Test
    @DisplayName("서버가 정렬해 준 순서를 그대로 싣는다")
    void keepsServerOrder() {
      given(curationService.page(any()))
          .willReturn(new CurationPageResult(List.of(published(), archived())));

      assertThat(get("/v1/curations"))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.sections[*].sectionId")
          .asArray()
          .containsExactly(1, 2);
    }

    /** 커버 키나 CDN 설정이 없으면 화면이 대체 표지를 그린다 — 빈 문자열로 접히면 깨진 이미지가 뜬다. */
    @Test
    @DisplayName("커버가 없는 작품은 coverUrl이 null로 나간다")
    void serializesMissingCoverAsNull() {
      given(curationService.page(any()))
          .willReturn(
              new CurationPageResult(
                  List.of(
                      new CurationPageResult.Section(
                          1L,
                          "beginner-friendly",
                          "입문용",
                          null,
                          null,
                          null,
                          null,
                          UPDATED_AT,
                          List.of(
                              new CurationPageResult.Item(
                                  21L, "원피스", null, null, null, false, 1, null, null))))));

      assertThat(get("/v1/curations"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"sections": [{"items": [{"animeId": 21, "coverUrl": null, "genreCode": null,
                                        "totalEpisodes": null, "isOpened": false,
                                        "recommendationReason": {"ko": null, "en": null}}]}]}
              """);
    }

    @Test
    @DisplayName("섹션이 없으면 200 빈 목록이다")
    void serializesEmptyList() {
      given(curationService.page(any())).willReturn(new CurationPageResult(List.of()));

      assertThat(get("/v1/curations"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
          {"sections": []}""");
    }

    /** 어휘 판정은 service 몫이라 컨트롤러는 원문을 그대로 넘긴다 — 여기서 접으면 카탈로그 슬러그가 사라진다. */
    @Test
    @DisplayName("거르기 두 축이 검증 전 원문 그대로 질의로 내려간다")
    void passesFiltersThroughUntouched() {
      given(curationService.page(any())).willReturn(new CurationPageResult(List.of()));

      assertThat(
              mvc.get()
                  .uri("/v1/curations")
                  .param("status", "archived")
                  .param("query", " BeGinner ")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatusOk();

      ArgumentCaptor<CurationPageQuery> captor = ArgumentCaptor.forClass(CurationPageQuery.class);
      then(curationService).should().page(captor.capture());
      assertThat(captor.getValue().status()).isEqualTo("archived");
      assertThat(captor.getValue().query()).isEqualTo(" BeGinner ");
    }

    @Test
    @DisplayName("거르기가 없으면 두 축이 null로 내려간다")
    void passesAbsentFiltersAsNull() {
      given(curationService.page(any())).willReturn(new CurationPageResult(List.of()));

      assertThat(get("/v1/curations")).hasStatusOk();

      then(curationService).should().page(new CurationPageQuery(null, null));
    }
  }

  @Nested
  @DisplayName("섹션 생성")
  class Create {

    /** 식별자를 응답에 싣는 규약을 넘어 본문째 내는 것은 화면이 그 응답으로 편집기를 바로 열기 때문이다. */
    @Test
    @DisplayName("생성 응답은 목록과 같은 섹션 한 벌 형태다")
    void answersWithTheWholeSection() {
      given(curationService.create(any())).willReturn(published());

      assertThat(
              post(
                  "/v1/curations",
                  """
              {"slug": "beginner-friendly", "title": {"ko": "입문용"}}"""))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"sectionId": 1, "slug": "beginner-friendly",
               "title": {"ko": "입문용", "en": "Beginner Friendly"},
               "subtitle": {"ko": "처음 보는 사람에게", "en": null},
               "publishedOrder": 1, "updatedAt": "2026-08-14T03:00:00Z",
               "items": [{"animeId": 21, "displayOrder": 1, "isOpened": true}]}
              """);
    }

    @Test
    @DisplayName("본문 항목과 세션 이름이 커맨드로 옮겨진다")
    void mapsRequestAndSessionToCommand() {
      given(curationService.create(any())).willReturn(published());

      assertThat(
              post(
                  "/v1/curations",
                  """
                  {"slug": "beginner-friendly",
                   "title": {"ko": "입문용", "en": "Beginner Friendly"},
                   "subtitle": {"ko": "처음 보는 사람에게", "en": null},
                   "items": [{"animeId": 33, "recommendationReason": {"ko": "두 번째"}},
                             {"animeId": 21, "recommendationReason": null}]}
                  """))
          .hasStatusOk();

      ArgumentCaptor<CreateSectionCommand> captor =
          ArgumentCaptor.forClass(CreateSectionCommand.class);
      then(curationService).should().create(captor.capture());
      CreateSectionCommand command = captor.getValue();
      assertThat(command.slug()).isEqualTo("beginner-friendly");
      assertThat(command.titleKo()).isEqualTo("입문용");
      assertThat(command.titleEn()).isEqualTo("Beginner Friendly");
      assertThat(command.subtitleKo()).isEqualTo("처음 보는 사람에게");
      assertThat(command.subtitleEn()).isNull();
      assertThat(command.items())
          .as("항목 순서는 배열 순서다")
          .containsExactly(new ItemInput(33L, "두 번째", null), new ItemInput(21L, null, null));
      assertThat(command.actorName()).as("행위자는 본문이 아니라 세션에서 온다").isEqualTo(ACCOUNT_ID);
    }

    /** 필수 판정은 service 몫이다 — 빠진 항목이 형식 오류로 새면 카탈로그 슬러그 대신 프레임워크 4xx가 나간다. */
    @Test
    @DisplayName("빠진 항목은 형식 오류가 아니라 null 커맨드로 내려간다")
    void mapsMissingFieldsToNullCommand() {
      given(curationService.create(any())).willReturn(published());

      assertThat(post("/v1/curations", "{}")).hasStatusOk();

      ArgumentCaptor<CreateSectionCommand> captor =
          ArgumentCaptor.forClass(CreateSectionCommand.class);
      then(curationService).should().create(captor.capture());
      assertThat(captor.getValue().slug()).isNull();
      assertThat(captor.getValue().titleKo()).isNull();
      assertThat(captor.getValue().items()).isEmpty();
    }
  }

  @Nested
  @DisplayName("섹션 저장")
  class Save {

    /** 화면이 이 응답 뒤에 페이지 모수를 다시 읽는다 — 여기서 섹션을 또 내리면 두 벌의 진실이 생긴다. */
    @Test
    @DisplayName("저장은 빈 바디 200이다")
    void answersWithEmptyBody() {
      assertThat(
              put(
                  "/v1/curations/12",
                  """
              {"slug": "beginner-friendly", "title": {"ko": "입문용"}}"""))
          .hasStatusOk()
          .bodyText()
          .isEmpty();
    }

    @Test
    @DisplayName("경로 식별자·본문·세션 이름이 커맨드로 옮겨진다")
    void mapsPathBodyAndSessionToCommand() {
      assertThat(
              put(
                  "/v1/curations/12",
                  """
                  {"slug": "beginner-friendly", "title": {"ko": "새 이름"},
                   "items": [{"animeId": 47}]}
                  """))
          .hasStatusOk();

      ArgumentCaptor<SaveSectionCommand> captor = ArgumentCaptor.forClass(SaveSectionCommand.class);
      then(curationService).should().save(captor.capture());
      SaveSectionCommand command = captor.getValue();
      assertThat(command.sectionId()).isEqualTo(12L);
      assertThat(command.slug()).isEqualTo("beginner-friendly");
      assertThat(command.titleKo()).isEqualTo("새 이름");
      assertThat(command.items()).containsExactly(new ItemInput(47L, null, null));
      assertThat(command.actorName()).isEqualTo(ACCOUNT_ID);
    }

    /** 항목 목록의 부재와 빈 배열이 같은 뜻(구성 없음)이라 컨트롤러가 여기서 접는다. */
    @Test
    @DisplayName("항목 목록이 없으면 빈 구성으로 내려간다")
    void mapsMissingItemsToEmptyComposition() {
      assertThat(
              put(
                  "/v1/curations/12",
                  """
              {"slug": "beginner-friendly", "title": {"ko": "입문용"}}"""))
          .hasStatusOk();

      ArgumentCaptor<SaveSectionCommand> captor = ArgumentCaptor.forClass(SaveSectionCommand.class);
      then(curationService).should().save(captor.capture());
      assertThat(captor.getValue().items()).isEmpty();
    }
  }

  @Nested
  @DisplayName("섹션 삭제")
  class Delete {

    @Test
    @DisplayName("삭제는 빈 바디 200이고 경로 식별자·세션 이름이 커맨드로 옮겨진다")
    void answersWithEmptyBodyAndMapsCommand() {
      assertThat(mvc.delete().uri("/v1/curations/12").session(authenticatedSession()).exchange())
          .hasStatusOk()
          .bodyText()
          .isEmpty();

      then(curationService).should().delete(new DeleteSectionCommand(12L, ACCOUNT_ID));
    }
  }

  @Nested
  @DisplayName("게시 구성 반영")
  class ApplyPublishedSet {

    /** 리터럴 경로가 변수 경로로 새면 «published-set»이 섹션 식별자로 읽혀 반영이 통째로 사라진다. */
    @Test
    @DisplayName("반영은 저장 경로로 새지 않고 배열 순서 그대로 커맨드가 된다")
    void routesToApplyAndKeepsOrder() {
      assertThat(
              put(
                  "/v1/curations/published-set",
                  """
              {"sectionIds": [9, 2, 5]}"""))
          .hasStatusOk()
          .bodyText()
          .isEmpty();

      then(curationService).should(never()).save(any());
      then(curationService)
          .should()
          .applyPublishedSet(new ApplyPublishedSetCommand(List.of(9L, 2L, 5L), ACCOUNT_ID));
    }

    /** 빈 배열은 전량 비우기라 정상 요청이다 — 확인 게이트는 화면 몫이고 서버는 그대로 받는다. */
    @Test
    @DisplayName("빈 배열도 그대로 내려간다")
    void passesEmptyArrayThrough() {
      assertThat(
              put(
                  "/v1/curations/published-set",
                  """
              {"sectionIds": []}"""))
          .hasStatusOk();

      then(curationService)
          .should()
          .applyPublishedSet(new ApplyPublishedSetCommand(List.of(), ACCOUNT_ID));
    }

    @Test
    @DisplayName("목록 자체가 없으면 형식 오류가 아니라 null 커맨드로 내려간다")
    void mapsMissingListToNullCommand() {
      assertThat(put("/v1/curations/published-set", "{}")).hasStatusOk();

      ArgumentCaptor<ApplyPublishedSetCommand> captor =
          ArgumentCaptor.forClass(ApplyPublishedSetCommand.class);
      then(curationService).should().applyPublishedSet(captor.capture());
      assertThat(captor.getValue().sectionIds()).isNull();
    }
  }

  @Nested
  @DisplayName("게시 이력 조회")
  class Releases {

    /** 구성의 {@code sectionId}가 「이 구성 불러오기」의 유일한 재료다 — 제목만 남으면 되살릴 수 없다. */
    @Test
    @DisplayName("이벤트와 적용 시점 구성이 계약 필드 이름으로 실린다")
    void serializesEventsWithContractFieldNames() {
      given(curationService.releases())
          .willReturn(
              new CurationReleasesResult(
                  List.of(
                      new CurationReleasesResult.Event(
                          7L,
                          Instant.parse("2026-08-14T05:30:00Z"),
                          "admin-example",
                          List.of(
                              new CurationReleasesResult.Entry(1L, "입문용", 1),
                              new CurationReleasesResult.Entry(2L, "이번 분기", 2))))));

      assertThat(get("/v1/curation-releases"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"items": [{"eventId": 7, "appliedAt": "2026-08-14T05:30:00Z",
                          "actorName": "admin-example",
                          "composition": [{"sectionId": 1, "titleKo": "입문용", "displayOrder": 1},
                                          {"sectionId": 2, "titleKo": "이번 분기",
                                           "displayOrder": 2}]}]}
              """);
    }

    @Test
    @DisplayName("이력이 없으면 200 빈 목록이다")
    void serializesEmptyList() {
      given(curationService.releases()).willReturn(new CurationReleasesResult(List.of()));

      assertThat(get("/v1/curation-releases"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"items": []}""");
    }
  }

  @Nested
  @DisplayName("거절 응답")
  class Failures {

    /** 슬러그가 곧 화면의 분기 기준이다 — {@code about:blank}로 덮이면 사유 표시가 통째로 사라진다. */
    @Test
    @DisplayName("부재는 슬러그를 type에 실은 404 RFC 9457 형태다")
    void reportsNotFoundAsProblemDetail() {
      willThrow(CurationException.notFound("curation section not found: 12"))
          .given(curationService)
          .delete(any());

      assertThat(mvc.delete().uri("/v1/curations/12").session(authenticatedSession()).exchange())
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"type": "not-found", "title": "Not Found", "status": 404,
               "detail": "curation section not found: 12"}
              """);
    }

    @Test
    @DisplayName("슬러그 중복은 409 slug-conflict다")
    void reportsSlugConflict() {
      willThrow(CurationException.slugConflict("slug already in use"))
          .given(curationService)
          .create(any());

      assertThat(
              post(
                  "/v1/curations",
                  """
              {"slug": "beginner-friendly", "title": {"ko": "입문용"}}"""))
          .hasStatus(HttpStatus.CONFLICT)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("slug-conflict");
    }

    /** 두 409를 한 슬러그로 뭉치면 화면이 «다른 값을 골라라»와 «보관으로 돌려라»를 구별해 안내하지 못한다. */
    @Test
    @DisplayName("게시 중 조작은 409 section-published다")
    void reportsSectionPublished() {
      willThrow(CurationException.sectionPublished("cannot change slug of a published section: 12"))
          .given(curationService)
          .save(any());

      assertThat(
              put(
                  "/v1/curations/12",
                  """
              {"slug": "renamed", "title": {"ko": "입문용"}}"""))
          .hasStatus(HttpStatus.CONFLICT)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("section-published");
    }

    @Test
    @DisplayName("검증 위반은 400 invalid-request다")
    void reportsInvalidRequest() {
      willThrow(CurationException.invalidRequest("sectionIds holds a duplicate: 3"))
          .given(curationService)
          .applyPublishedSet(any());

      assertThat(
              put(
                  "/v1/curations/published-set",
                  """
              {"sectionIds": [3, 3]}"""))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }

    @Test
    @DisplayName("세션이 없으면 인터셉터가 401로 막고 service를 부르지 않는다")
    void rejectsUnauthenticatedRequest() {
      assertThat(mvc.get().uri("/v1/curations").exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
      assertThat(mvc.get().uri("/v1/curation-releases").exchange())
          .hasStatus(HttpStatus.UNAUTHORIZED);

      then(curationService).shouldHaveNoInteractions();
    }
  }

  private static CurationPageResult.Section published() {
    return new CurationPageResult.Section(
        1L,
        "beginner-friendly",
        "입문용",
        "Beginner Friendly",
        "처음 보는 사람에게",
        null,
        1,
        UPDATED_AT,
        List.of(
            new CurationPageResult.Item(
                21L,
                "원피스",
                "https://cdn.example.com/covers/one-piece.jpg",
                "adventure",
                1100,
                true,
                1,
                "긴 여정의 시작",
                null)));
  }

  private static CurationPageResult.Section archived() {
    return new CurationPageResult.Section(
        2L, "autumn-2026", "이번 분기", null, null, null, null, UPDATED_AT, List.of());
  }

  private MvcTestResult get(String uri) {
    return mvc.get().uri(uri).session(authenticatedSession()).exchange();
  }

  private MvcTestResult post(String uri, String body) {
    return mvc.post()
        .uri(uri)
        .session(authenticatedSession())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private MvcTestResult put(String uri, String body) {
    return mvc.put()
        .uri(uri)
        .session(authenticatedSession())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }
}
