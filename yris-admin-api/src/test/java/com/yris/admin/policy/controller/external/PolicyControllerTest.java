package com.yris.admin.policy.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.ACCOUNT_ID;
import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;

import com.yris.admin.policy.dto.interdomain.command.SavePolicyVersionCommand;
import com.yris.admin.policy.dto.interdomain.result.PolicyListResult;
import com.yris.admin.policy.dto.interdomain.result.PolicyVersionResult;
import com.yris.admin.policy.exception.PolicyException;
import com.yris.admin.policy.service.PolicyService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 정책 버전 관리의 HTTP 경계 — 경로 값 검증, 값이 없는 칸의 키, 본문 키 생략, 409 모양(SPEC-FDH-289-admin-be §3.1).
 *
 * <p>상태 판정·두 DB 순서는 통합 테스트가 실제 표 위에서 본다. 여기서는 경로·본문이 service 에 어떻게 닿는지만 고정한다.
 */
@WebMvcTest(PolicyController.class)
@Import(AdminSessionTestSupport.class)
class PolicyControllerTest {

  private static final Instant AT = Instant.parse("2026-10-20T00:30:00Z");

  @Autowired private MockMvcTester mvc;

  @MockitoBean private PolicyService policyService;

  @Test
  @DisplayName("케이스 6 — version 0·abc 는 service 에 닿기 전에 400 invalid-request")
  void rejectsNonPositiveOrNonNumericVersion() {
    for (String version : List.of("0", "-1", "abc")) {
      String path = "/v1/policies/terms/versions/" + version;
      for (MvcTestResult result :
          List.of(
              mvc.get().uri(path).session(authenticatedSession()).exchange(),
              mvc.put()
                  .uri(path)
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{}")
                  .exchange(),
              mvc.delete().uri(path).session(authenticatedSession()).exchange(),
              mvc.post().uri(path + "/publish").session(authenticatedSession()).exchange())) {
        assertThat(result).as(path).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("invalid-request");
      }
    }
    then(policyService).shouldHaveNoInteractions();
  }

  @Test
  @DisplayName("PUT 본문의 키가 없으면 null 로 넘기고, 행위자는 세션에서 온다")
  void passesMissingBodyKeysAsNull() {
    given(policyService.save(any())).willReturn(draft(null, null));

    assertThat(
            mvc.put()
                .uri("/v1/policies/privacy-policy/versions/2")
                .session(authenticatedSession())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"actorName\":\"someone-else\"}")
                .exchange())
        .hasStatusOk();

    then(policyService)
        .should()
        .save(new SavePolicyVersionCommand("privacy-policy", 2, null, null, ACCOUNT_ID));
  }

  @Test
  @DisplayName("버전 응답은 비어 있는 칸도 키를 남긴다")
  void keepsKeysForAbsentValues() {
    given(policyService.create(any())).willReturn(draft("제1조", null));

    MvcTestResult result =
        mvc.post().uri("/v1/policies/terms/versions").session(authenticatedSession()).exchange();

    assertThat(result).hasStatusOk();
    assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("DRAFT");
    assertThat(result).bodyJson().extractingPath("$.publishedAt").isNull();
    assertThat(result).bodyJson().extractingPath("$.bodyEn").isNull();
    assertThat(result).bodyJson().extractingPath("$.history[0].action").isEqualTo("CREATE");
    assertThat(result).bodyJson().extractingPath("$.history[0].actorName").isEqualTo(ACCOUNT_ID);
  }

  @Test
  @DisplayName("목록 행은 시행자·마지막 저장이 없어도 키를 남긴다")
  void keepsListKeys() {
    given(policyService.list())
        .willReturn(
            new PolicyListResult(
                List.of(
                    new PolicyListResult.PolicyItem(
                        "privacy-policy",
                        List.of(
                            new PolicyListResult.VersionItem(1, "ACTIVE", AT, null, null, null))),
                    new PolicyListResult.PolicyItem("terms", List.of()))));

    MvcTestResult result = mvc.get().uri("/v1/policies").session(authenticatedSession()).exchange();

    assertThat(result).hasStatusOk();
    assertThat(result).bodyJson().extractingPath("$.policies[0].slug").isEqualTo("privacy-policy");
    assertThat(result).bodyJson().extractingPath("$.policies[0].versions[0].publishedBy").isNull();
    assertThat(result).bodyJson().extractingPath("$.policies[0].versions[0].lastSavedBy").isNull();
    assertThat(result).bodyJson().extractingPath("$.policies[0].versions[0].lastSavedAt").isNull();
    assertThat(result).bodyJson().extractingPath("$.policies[1].versions").asArray().isEmpty();
  }

  @Test
  @DisplayName("삭제는 200 빈 본문이다")
  void deleteAnswersWithEmptyBody() {
    MvcTestResult result =
        mvc.delete()
            .uri("/v1/policies/terms/versions/2")
            .session(authenticatedSession())
            .exchange();

    assertThat(result).hasStatusOk();
    assertThat(result.getResponse().getContentLength()).isZero();
  }

  @Test
  @DisplayName("409 는 슬러그만 싣는다 — 확장 필드 없음(SPEC §3.1)")
  void conflictCarriesNoExtensionFields() {
    willThrow(PolicyException.versionPublished("terms v1 is published"))
        .given(policyService)
        .publish(any());

    MvcTestResult result =
        mvc.post()
            .uri("/v1/policies/terms/versions/1/publish")
            .session(authenticatedSession())
            .exchange();

    assertThat(result).hasStatus(HttpStatus.CONFLICT);
    assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("policy-version-published");
    assertThat(result)
        .bodyJson()
        .extractingPath("$")
        .asMap()
        .containsOnlyKeys("type", "title", "status", "detail", "instance");
  }

  private static PolicyVersionResult draft(String bodyKo, String bodyEn) {
    return new PolicyVersionResult(
        "terms",
        2,
        "DRAFT",
        null,
        bodyKo,
        bodyEn,
        List.of(new PolicyVersionResult.HistoryItem("CREATE", ACCOUNT_ID, AT)));
  }
}
