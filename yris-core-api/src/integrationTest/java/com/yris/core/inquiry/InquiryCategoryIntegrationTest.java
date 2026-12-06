package com.yris.core.inquiry;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.support.InquiryIntegrationTestSupport;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 문의 창구의 조회 — 시드로 선 카테고리가 두 경로에서 어떻게 보이고, 폼 정의가 무엇을 내리는가.
 *
 * <p>목록·폼을 실 DB 로 보는 이유: 이 응답의 내용은 코드가 아니라 <b>시드 행</b>이 정한다. 문구·순서·개방 여부가 어긋나면 화면이 그대로 어긋난다.
 */
class InquiryCategoryIntegrationTest extends InquiryIntegrationTestSupport {

  @Nested
  @DisplayName("시드")
  class Seed {

    @Test
    @DisplayName("카테고리 6종이 순서·회신 이메일 필수 여부와 두 언어 문구를 갖고 선다")
    void seedsSixCategories() {
      List<Map<String, Object>> rows =
          jdbcTemplate.queryForList(
              """
              select c.slug as slug, c.form_type as form_type,
                     c.visitor_email_required as visitor_email_required, c.hidden as hidden,
                     c.display_order as display_order,
                     label.ko_text as label_ko, label.en_text as label_en,
                     description.ko_text as description_ko, description.en_text as description_en
                from inquiry_category c
                join translation label on label.id = c.label_translation_id
                join translation description on description.id = c.description_translation_id
               order by c.display_order
              """);

      // 여섯 창구가 전부 비회원에게 열려 있고(값이 비지 않는다), 회신 이메일이 필수인 것은 제휴 하나다.
      assertThat(rows)
          .extracting("slug", "form_type", "visitor_email_required")
          .containsExactly(
              org.assertj.core.api.Assertions.tuple("anime-request", "anime-request", false),
              org.assertj.core.api.Assertions.tuple(
                  "guide-error-report", "guide-error-report", false),
              org.assertj.core.api.Assertions.tuple("bug-report", "free-text", false),
              org.assertj.core.api.Assertions.tuple("feature-request", "free-text", false),
              org.assertj.core.api.Assertions.tuple("partnership", "titled-text", true),
              org.assertj.core.api.Assertions.tuple("other", "free-text", false));
      assertThat(rows).allSatisfy(row -> assertThat(row).doesNotContainValue(null));
      assertThat(rows).extracting("hidden").containsOnly(false);
    }
  }

  @Nested
  @DisplayName("카테고리 목록")
  class Categories {

    @Test
    @DisplayName("회원 목록은 숨긴 카테고리를 빼고 표시 순서대로 준다")
    void listsVisibleCategoriesForMember() {
      String accessToken = memberAccessToken();
      jdbcTemplate.update("update inquiry_category set hidden = true where slug = 'bug-report'");

      MvcTestResult result = list("/v1/inquiry-categories", "ko", accessToken);

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.categories.length()").isEqualTo(5);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.categories[*].slug")
          .asArray()
          .containsExactly(
              "anime-request", "guide-error-report", "feature-request", "partnership", "other");
      assertThat(result).bodyJson().extractingPath("$.categories[0]").asMap().hasSize(4);
    }

    @Test
    @DisplayName("영어로 요청하면 라벨과 안내가 영어다")
    void resolvesEnglishLabels() {
      MvcTestResult result = list("/v1/inquiry-categories", "en", memberAccessToken());

      assertThat(result).bodyJson().extractingPath("$.categories[4].slug").isEqualTo("partnership");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.categories[4].label")
          .isEqualTo("Partnership");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.categories[4].description")
          .isEqualTo("Collaboration and partnership proposals");
    }

    @Test
    // 두 경로가 같은 목록을 본다 — 창구가 전부 열려 있어 가릴 것이 없다.
    @DisplayName("비회원 목록은 회원 목록과 같은 여섯 창구를 같은 순서로 싣는다")
    void listsEveryCategoryForVisitor() {
      MvcTestResult result = list("/v1/visitors/inquiry-categories", "ko", null);

      assertThat(result).hasStatusOk();
      assertThat(result)
          .bodyJson()
          .extractingPath("$.categories[*].slug")
          .asArray()
          .containsExactly(
              "anime-request",
              "guide-error-report",
              "bug-report",
              "feature-request",
              "partnership",
              "other");
      // 접근 방식을 싣지 않는다 — 네 키뿐이다. 비회원이 못 쓰는 창구는 아예 빠지므로 화면이
      // 「막힌 창구」를 그릴 일이 없다.
      assertThat(result).bodyJson().extractingPath("$.categories[0]").asMap().hasSize(4);
    }

    // 오늘 시드에는 회원 전용 창구가 없어 여기서 하나를 만들어 본다 — 계정 소유 증명이 앞서야 하는
    // 창구(탈퇴·환불 같은)가 생기는 날의 동작이다.
    @Test
    @DisplayName("회원 전용으로 돌린 창구는 회원 목록에만 남는다")
    void hidesMemberOnlyCategoryFromVisitorList() {
      String accessToken = memberAccessToken();
      jdbcTemplate.update(
          "update inquiry_category set visitor_email_required = null where slug = 'partnership'");

      assertThat(list("/v1/inquiry-categories", "ko", accessToken))
          .bodyJson()
          .extractingPath("$.categories[*].slug")
          .asArray()
          .contains("partnership");
      assertThat(list("/v1/visitors/inquiry-categories", "ko", null))
          .bodyJson()
          .extractingPath("$.categories[*].slug")
          .asArray()
          .doesNotContain("partnership");
    }
  }

  @Nested
  @DisplayName("폼 정의")
  class FormDefinition {

    @Test
    @DisplayName("회원 제휴 폼은 제목·내용·허니팟 셋이다")
    void memberPartnershipForm() {
      MvcTestResult result = form("/v1/inquiry-categories/partnership/form", memberAccessToken());

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.slug").isEqualTo("partnership");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.fields[*].name")
          .asArray()
          .containsExactly("title", "content", "extra");
    }

    @Test
    @DisplayName("비회원 제휴 폼은 회신 이메일이 필수로 붙는다")
    void visitorPartnershipForm() {
      MvcTestResult result = form("/v1/visitors/inquiry-categories/partnership/form", null);

      assertThat(result).hasStatusOk();
      assertThat(result)
          .bodyJson()
          .extractingPath("$.fields[*].name")
          .asArray()
          .containsExactly("title", "content", "extra", "replyEmail");
      assertThat(result).bodyJson().extractingPath("$.fields[3].kind").isEqualTo("email");
      assertThat(result).bodyJson().extractingPath("$.fields[3].required").isEqualTo(true);
      assertThat(result).bodyJson().extractingPath("$.fields[3].maxLength").isEqualTo(254);
    }

    @Test
    @DisplayName("비회원 기타 폼의 회신 이메일은 선택이다")
    void visitorOtherForm() {
      MvcTestResult result = form("/v1/visitors/inquiry-categories/other/form", null);

      assertThat(result).bodyJson().extractingPath("$.fields[2].name").isEqualTo("replyEmail");
      assertThat(result).bodyJson().extractingPath("$.fields[2].required").isEqualTo(false);
    }

    @Test
    @DisplayName("신고 폼은 회차 선택과 유형·목차 선택지를 내린다")
    void reportForm() {
      MvcTestResult result =
          form("/v1/inquiry-categories/guide-error-report/form", memberAccessToken());

      assertThat(result)
          .bodyJson()
          .extractingPath("$.fields[*].name")
          .asArray()
          .containsExactly("episode", "reportType", "blockType", "lang", "content", "extra");
      assertThat(result).bodyJson().extractingPath("$.fields[0].kind").isEqualTo("episode");
      assertThat(result).bodyJson().extractingPath("$.fields[1].options.length()").isEqualTo(5);
      assertThat(result).bodyJson().extractingPath("$.fields[2].options.length()").isEqualTo(10);
      assertThat(result).bodyJson().extractingPath("$.fields[2].required").isEqualTo(false);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.fields[3].kind")
          .isEqualTo("display-language");
      // 함정 칸의 종류 이름은 「보이지 않게 그린다」까지만 말한다 — 폼 정의를 받아 보는 것만으로
      // 어느 칸이 함정인지 읽히면 그 칸만 비우고 다시 오면 그만이다.
      assertThat(result).bodyJson().extractingPath("$.fields[5].kind").isEqualTo("hidden");
    }

    @Test
    // 가이드는 공개 문서다 — 오류를 발견하는 것도 대개 로그인하지 않은 독자라 신고 폼이 열려 있다.
    @DisplayName("비회원도 신고 폼을 받고 회신 이메일이 선택으로 붙는다")
    void servesReportFormToVisitor() {
      MvcTestResult result = form("/v1/visitors/inquiry-categories/guide-error-report/form", null);

      assertThat(result).hasStatusOk();
      assertThat(result)
          .bodyJson()
          .extractingPath("$.fields[*].name")
          .asArray()
          .contains("replyEmail");
      assertThat(result).bodyJson().extractingPath("$.fields[-1].required").isEqualTo(false);
    }

    @Test
    @DisplayName("숨긴 카테고리의 폼도 404다")
    void hidesFormOfHiddenCategory() {
      String accessToken = memberAccessToken();
      jdbcTemplate.update("update inquiry_category set hidden = true where slug = 'bug-report'");

      assertThat(form("/v1/inquiry-categories/bug-report/form", accessToken))
          .hasStatus(HttpStatus.NOT_FOUND);
    }

    // 목록에 없는 창구를 주소로 직접 부른 경우다 — 회원에게는 그대로 열려 있어야 한다.
    @Test
    @DisplayName("회원 전용 창구의 폼은 비회원에게만 404다")
    void hidesFormOfMemberOnlyCategoryFromVisitors() {
      String accessToken = memberAccessToken();
      jdbcTemplate.update(
          "update inquiry_category set visitor_email_required = null where slug = 'partnership'");

      assertThat(form("/v1/visitors/inquiry-categories/partnership/form", null))
          .hasStatus(HttpStatus.NOT_FOUND);
      assertThat(form("/v1/inquiry-categories/partnership/form", accessToken)).hasStatusOk();
    }
  }

  private MvcTestResult list(String uri, String lang, String accessToken) {
    var request = mvc.get().uri(uri).param("lang", lang);
    if (accessToken != null) {
      request = request.header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
    }
    return request.exchange();
  }

  private MvcTestResult form(String uri, String accessToken) {
    var request = mvc.get().uri(uri).param("lang", "ko");
    if (accessToken != null) {
      request = request.header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
    }
    return request.exchange();
  }
}
