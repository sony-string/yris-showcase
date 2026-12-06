package com.yris.admin.glossary.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.ACCOUNT_ID;
import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import com.yris.admin.glossary.dto.interdomain.command.CancelGlossaryCorrectionCommand;
import com.yris.admin.glossary.dto.interdomain.command.CorrectGlossaryDisplayCommand;
import com.yris.admin.glossary.dto.interdomain.command.RegisterManualTermCommand;
import com.yris.admin.glossary.dto.interdomain.command.WithdrawGlossaryEntryCommand;
import com.yris.admin.glossary.dto.interdomain.command.WithdrawManualTermCommand;
import com.yris.admin.glossary.dto.interdomain.result.GlossaryListResult;
import com.yris.admin.glossary.dto.interdomain.result.ManualTermListResult;
import com.yris.admin.glossary.service.GlossaryService;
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

/**
 * 글로서리 탭의 HTTP 경계 — <strong>계약 필드 이름이 그대로 나가는가</strong>와 <strong>수행자가 어디서 오는가</strong>.
 *
 * <p>service를 목으로 세운다. 여기서 보는 것은 판정이 아니라 그 판정이 나른 값이 계약이 정한 이름·형태로 직렬화되는가이고, 판정 자체는 통합 테스트가 실제 계약 뷰
 * 위에서 본다.
 *
 * <p>엔티티 식별자가 콜론을 품는다 — 경로 세그먼트가 그 값을 온전히 나르는지 확인할 수 있는 자리가 여기뿐이다.
 */
@WebMvcTest(GlossaryController.class)
@Import(AdminSessionTestSupport.class)
class GlossaryControllerTest {

  private static final String MARINES = "21:term:marines";

  @Autowired private MockMvcTester mvc;

  @MockitoBean private GlossaryService glossaryService;

  @Nested
  @DisplayName("등재 목록 조회")
  class Glossaries {

    @Test
    @DisplayName("뷰 컬럼과 명령 축 2값이 계약 필드 이름으로 실린다")
    void serializesEntryFields() {
      given(glossaryService.glossaries(21L))
          .willReturn(new GlossaryListResult(List.of(entry("마린즈", true, "해군"))));

      assertThat(
              mvc.get().uri("/v1/anime/21/glossaries").session(authenticatedSession()).exchange())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"items": [{"entityId": "21:term:marines", "animeId": 21,
                          "surfaceEn": "Marines", "displayKo": "마린즈", "isPerson": false,
                          "provenance": "llm-generated", "matchStage": "transliteration",
                          "exposureCount": 12, "firstAppearanceOrdinal": 3,
                          "canonConflict": "해군", "needsReview": true, "isWithdrawn": false,
                          "supersededDisplayKo": ["해병대"],
                          "correctionPending": true, "pendingDisplayKo": "해군"}]}
              """);
    }

    /** 표기를 확보하지 못한 행은 비어 있는 것이 사실이라 임의 값으로 채우지 않는다. */
    @Test
    @DisplayName("표기 미확보와 대기 없음은 null로 나간다")
    void serializesAbsentValuesAsNull() {
      given(glossaryService.glossaries(21L))
          .willReturn(new GlossaryListResult(List.of(entry(null, false, null))));

      assertThat(
              mvc.get().uri("/v1/anime/21/glossaries").session(authenticatedSession()).exchange())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"items": [{"displayKo": null, "correctionPending": false,
                          "pendingDisplayKo": null}]}
              """);
    }

    /** 어휘의 소유자는 파이프라인이다 — 값이 하나 늘었다고 어드민이 정상 데이터를 읽다가 터지면 안 된다. */
    @Test
    @DisplayName("화면이 모르는 유래·매칭 단계도 원값 그대로 통과한다")
    void passesUnknownEnumValuesThrough() {
      GlossaryListResult.Entry unknown =
          new GlossaryListResult.Entry(
              MARINES,
              21L,
              "Marines",
              "마린즈",
              false,
              "future-provenance",
              "future-stage",
              12,
              null,
              null,
              false,
              false,
              null,
              null,
              null,
              List.of(),
              false,
              null);
      given(glossaryService.glossaries(21L)).willReturn(new GlossaryListResult(List.of(unknown)));

      assertThat(
              mvc.get().uri("/v1/anime/21/glossaries").session(authenticatedSession()).exchange())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"items": [{"provenance": "future-provenance", "matchStage": "future-stage"}]}
              """);
    }

    @Test
    @DisplayName("등재가 없으면 빈 배열이다")
    void serializesEmptyList() {
      given(glossaryService.glossaries(21L)).willReturn(new GlossaryListResult(List.of()));

      assertThat(
              mvc.get().uri("/v1/anime/21/glossaries").session(authenticatedSession()).exchange())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"items": []}""");
    }
  }

  @Nested
  @DisplayName("쓰기 표면")
  class Writes {

    /** 본문에 행위자를 실어도 계약에 가는 것은 세션 이름이어야 한다 — 아니면 누구든 남의 이름으로 감사 열을 채운다. */
    @Test
    @DisplayName("교정의 수행자는 본문이 아니라 세션에서 온다")
    void correctionTakesActorFromSession() {
      assertThat(
              mvc.post()
                  .uri("/v1/anime/21/glossaries/{entityId}/corrections", MARINES)
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      {"displayKo": "해군", "actorName": "남의 이름"}""")
                  .exchange())
          .hasStatusOk();

      ArgumentCaptor<CorrectGlossaryDisplayCommand> captor =
          ArgumentCaptor.forClass(CorrectGlossaryDisplayCommand.class);
      then(glossaryService).should().correct(captor.capture());
      assertThat(captor.getValue().entityId()).isEqualTo(MARINES);
      assertThat(captor.getValue().displayKo()).isEqualTo("해군");
      assertThat(captor.getValue().actorName()).as("교정자 이름은 세션에서 온다").isEqualTo(ACCOUNT_ID);
    }

    @Test
    @DisplayName("회수는 바디 없이 등재를 지목한다")
    void cancelTargetsEntryWithoutBody() {
      assertThat(
              mvc.delete()
                  .uri("/v1/anime/21/glossaries/{entityId}/corrections", MARINES)
                  .session(authenticatedSession())
                  .exchange())
          .hasStatusOk();

      ArgumentCaptor<CancelGlossaryCorrectionCommand> captor =
          ArgumentCaptor.forClass(CancelGlossaryCorrectionCommand.class);
      then(glossaryService).should().cancelCorrection(captor.capture());
      assertThat(captor.getValue().entityId()).isEqualTo(MARINES);
      assertThat(captor.getValue().actorName()).isEqualTo(ACCOUNT_ID);
    }

    @Test
    @DisplayName("등재 철회는 사유와 세션 이름을 나른다")
    void withdrawCarriesReasonAndActor() {
      assertThat(
              mvc.post()
                  .uri("/v1/anime/21/glossaries/{entityId}/withdraw", MARINES)
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      {"reason": "이름이 아닌 서술구"}""")
                  .exchange())
          .hasStatusOk();

      ArgumentCaptor<WithdrawGlossaryEntryCommand> captor =
          ArgumentCaptor.forClass(WithdrawGlossaryEntryCommand.class);
      then(glossaryService).should().withdrawEntry(captor.capture());
      assertThat(captor.getValue().reason()).isEqualTo("이름이 아닌 서술구");
      assertThat(captor.getValue().actorName()).isEqualTo(ACCOUNT_ID);
    }

    @Test
    @DisplayName("수기 사전 등재는 표면과 표기를 본문으로 받는다")
    void registerTakesSurfaceAndDisplayFromBody() {
      assertThat(
              mvc.put()
                  .uri("/v1/anime/21/manual-terms")
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      {"surfaceEn": "Grand Line", "displayKo": "위대한 항로"}""")
                  .exchange())
          .hasStatusOk();

      ArgumentCaptor<RegisterManualTermCommand> captor =
          ArgumentCaptor.forClass(RegisterManualTermCommand.class);
      then(glossaryService).should().registerManualTerm(captor.capture());
      assertThat(captor.getValue().surfaceEn()).isEqualTo("Grand Line");
      assertThat(captor.getValue().displayKo()).isEqualTo("위대한 항로");
      assertThat(captor.getValue().actorName()).isEqualTo(ACCOUNT_ID);
    }

    /** 사유가 선택이라 없는 요청도 정상이다 — 등재 철회와 갈리는 지점이다. */
    @Test
    @DisplayName("수기 사전 철회는 사유 없이도 성립한다")
    void manualTermWithdrawAllowsAbsentReason() {
      assertThat(
              mvc.post()
                  .uri("/v1/anime/21/manual-terms/withdraw")
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      {"surfaceEn": "Grand Line"}""")
                  .exchange())
          .hasStatusOk();

      ArgumentCaptor<WithdrawManualTermCommand> captor =
          ArgumentCaptor.forClass(WithdrawManualTermCommand.class);
      then(glossaryService).should().withdrawManualTerm(captor.capture());
      assertThat(captor.getValue().surfaceEn()).isEqualTo("Grand Line");
      assertThat(captor.getValue().reason()).isNull();
    }

    /** 인증 없는 호출은 인터셉터가 막는다 — 계약까지 가지 않는다. */
    @Test
    @DisplayName("세션이 없으면 401이고 service를 부르지 않는다")
    void rejectsUnauthenticatedWrite() {
      assertThat(
              mvc.post()
                  .uri("/v1/anime/21/glossaries/{entityId}/corrections", MARINES)
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      {"displayKo": "해군"}""")
                  .exchange())
          .hasStatus(HttpStatus.UNAUTHORIZED);

      then(glossaryService).should(never()).correct(any());
    }
  }

  @Nested
  @DisplayName("수기 사전 목록 조회")
  class ManualTerms {

    @Test
    @DisplayName("뷰 컬럼이 계약 필드 이름으로 실린다")
    void serializesManualTermFields() {
      given(glossaryService.manualTerms(21L))
          .willReturn(
              new ManualTermListResult(
                  List.of(
                      new ManualTermListResult.ManualTerm(
                          21L,
                          "Grand Line",
                          "grandline",
                          "위대한 항로",
                          "김민우",
                          Instant.parse("2026-08-04T12:10:05Z"),
                          Instant.parse("2026-08-05T00:12:40Z"),
                          false,
                          null,
                          null,
                          null))));

      assertThat(
              mvc.get().uri("/v1/anime/21/manual-terms").session(authenticatedSession()).exchange())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"items": [{"animeId": 21, "surfaceEn": "Grand Line", "surfaceKey": "grandline",
                          "displayKo": "위대한 항로", "actorName": "김민우",
                          "isWithdrawn": false, "withdrawnAt": null}]}
              """);
    }
  }

  private static GlossaryListResult.Entry entry(
      String displayKo, boolean pending, String pendingDisplayKo) {
    return new GlossaryListResult.Entry(
        MARINES,
        21L,
        "Marines",
        displayKo,
        false,
        "llm-generated",
        "transliteration",
        12,
        3,
        "해군",
        true,
        false,
        null,
        null,
        null,
        List.of("해병대"),
        pending,
        pendingDisplayKo);
  }
}
