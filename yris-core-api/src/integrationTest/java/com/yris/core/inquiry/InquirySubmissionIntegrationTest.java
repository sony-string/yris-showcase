package com.yris.core.inquiry;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.support.InquiryIntegrationTestSupport;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 접수가 무엇을 저장하는가 — 제출자 종류, 회신처, 신고 회차, 그리고 실패했을 때 남는 것이 없다는 것.
 *
 * <p>응답에 본문이 없어 응답만 봐서는 무엇이 저장됐는지 알 수 없다(의도한 성질이다). 그래서 단언은 HTTP 와 <b>행</b> 양쪽이다.
 */
class InquirySubmissionIntegrationTest extends InquiryIntegrationTestSupport {

  @AfterEach
  void repair() {
    repairVisitorEmailInsert();
  }

  @Nested
  @DisplayName("회원 접수")
  class MemberSubmission {

    @Test
    @DisplayName("작품 추가 요청은 제출자·현재 이메일 행·접수 상태로 저장된다")
    void storesAnimeRequest() {
      String accessToken = memberAccessToken();
      Long userEmailId = jdbcTemplate.queryForObject("select id from user_email", Long.class);

      MvcTestResult result =
          submitAsMember(
              "anime-request", "{\"requestedAnimeTitle\":\" 원피스 \",\"extra\":\"\"}", accessToken);

      assertThat(result).hasStatusOk();
      // 응답에 번호가 없다 — 저장 여부는 아래 DB 행으로 본다. 응답만으로는 알 수 없어야 한다.
      assertThat(result).body().isEmpty();

      Map<String, Object> row = singleInquiryRow();
      assertThat(row)
          .containsEntry("submitter_type", "member")
          .containsEntry("user_email_id", userEmailId)
          .containsEntry("status", "received")
          .containsEntry("requested_anime_title", "원피스")
          // 작품 추가 요청의 내용은 선택이다 — 비어 오면 저장도 비운다.
          .containsEntry("content", null)
          .containsEntry("category_id", categoryIdOf("anime-request"));
    }

    @Test
    @DisplayName("가이드 오류 신고는 회차를 해석해 episode_id와 분류를 저장한다")
    void storesGuideErrorReport() {
      String accessToken = memberAccessToken();
      long animeId = animeAxis.anime("진격의 거인", 1, 5);
      long episodeId = animeAxis.episodeId(animeId, 1, 5);

      MvcTestResult result =
          submitAsMember(
              "guide-error-report",
              """
              {"content":"5화 타임라인이 이상해요","animeId":%d,"seasonNumber":1,"episodeNumber":5,
               "reportType":"spoiler","blockType":"timeline","lang":"ko","extra":""}
              """
                  .formatted(animeId),
              accessToken);

      assertThat(result).hasStatusOk();
      assertThat(singleInquiryRow())
          .containsEntry("episode_id", episodeId)
          .containsEntry("report_type", "spoiler")
          .containsEntry("block_type", "timeline")
          .containsEntry("report_lang", "ko");
    }

    @Test
    @DisplayName("닫힌 회차·없는 작품·없는 회차 번호가 모두 같은 400이다")
    void masksEveryUnresolvableTarget() {
      String accessToken = memberAccessToken();
      long animeId = animeAxis.anime("진격의 거인", 1, 5);
      // 회차 공개 축의 어휘는 opened·closed 둘뿐이다.
      jdbcTemplate.update(
          "update episode set publish_status = 'closed' where anime_id = ? and episode_number = 5",
          animeId);

      MvcTestResult closedEpisode = report(animeId, 1, 5, accessToken);
      MvcTestResult unknownAnime = report(animeAxis.unknownAnimeId(), 1, 1, accessToken);
      MvcTestResult unknownEpisode = report(animeId, 1, 99, accessToken);

      // 사유를 갈라 주면 공개하지 않은 작품·회차의 존재가 신고 폼으로 확인된다.
      assertThat(closedEpisode).hasStatus(HttpStatus.BAD_REQUEST);
      assertThat(bodyOf(unknownAnime)).isEqualTo(bodyOf(closedEpisode));
      assertThat(bodyOf(unknownEpisode)).isEqualTo(bodyOf(closedEpisode));
      assertThat(inquiryRows()).isEmpty();
    }

    private MvcTestResult report(long animeId, int season, int episode, String accessToken) {
      return submitAsMember(
          "guide-error-report",
          """
          {"content":"내용","animeId":%d,"seasonNumber":%d,"episodeNumber":%d,
           "reportType":"fact-error","extra":""}
          """
              .formatted(animeId, season, episode),
          accessToken);
    }
  }

  @Nested
  @DisplayName("비회원 접수")
  class VisitorSubmission {

    @Test
    @DisplayName("제휴 접수는 회신 이메일을 같은 트랜잭션에서 별도 행으로 저장한다")
    void storesPartnershipWithReplyEmail() {
      MvcTestResult result =
          submitAsVisitor(
              "partnership",
              "{\"title\":\"제휴 제안\",\"content\":\"내용\",\"replyEmail\":\"visitor@example.com\",\"extra\":\"\"}",
              "203.0.113.10");

      assertThat(result).hasStatusOk();
      Map<String, Object> row = singleInquiryRow();
      assertThat(row)
          .containsEntry("submitter_type", "visitor")
          .containsEntry("user_email_id", null);
      assertThat(visitorEmailRows())
          .singleElement()
          .satisfies(
              email -> {
                assertThat(email).containsEntry("email", "visitor@example.com");
                assertThat(email).containsEntry("inquiry_id", row.get("id"));
              });
    }

    @Test
    @DisplayName("회신 이메일이 선택인 카테고리에서 비워 보내면 이메일 행이 생기지 않는다")
    void storesNoReplyEmailWhenOmitted() {
      assertThat(submitAsVisitor("other", "{\"content\":\"내용\",\"extra\":\"\"}", "203.0.113.11"))
          .hasStatusOk();
      assertThat(
              submitAsVisitor(
                  "other",
                  "{\"content\":\"내용\",\"replyEmail\":\"  \",\"extra\":\"\"}",
                  "203.0.113.12"))
          .hasStatusOk();

      assertThat(inquiryRows()).hasSize(2);
      assertThat(visitorEmailRows()).isEmpty();
    }

    @Test
    @DisplayName("회신 이메일 저장이 실패하면 문의도 남지 않는다")
    void rollsBackInquiryWhenReplyEmailFails() {
      breakVisitorEmailInsert();

      MvcTestResult result =
          submitAsVisitor(
              "partnership",
              "{\"title\":\"제휴 제안\",\"content\":\"내용\",\"replyEmail\":\"visitor@example.com\",\"extra\":\"\"}",
              "203.0.113.13");

      // 강제한 것은 인프라 실패라 도메인 오류 코드로 매핑되지 않는다 — 이 케이스가 보는 것은 롤백이다.
      assertThat(result).hasFailed();
      assertThat(inquiryRows()).isEmpty();
      assertThat(visitorEmailRows()).isEmpty();
    }

    // 목록에 안 뜨는 창구를 주소로 직접 부른 경우다. 폼 조회에서 이미 한 번 막히지만, 폼을 거치지
    // 않고 접수만 때리는 요청이 있으므로 저장 경로도 스스로 막아야 한다.
    @Test
    @DisplayName("회원 전용 창구에 비회원이 내면 저장하지 않고 400이다")
    void rejectsVisitorSubmissionToMemberOnlyCategory() {
      jdbcTemplate.update(
          "update inquiry_category set visitor_email_required = null where slug = 'other'");

      assertThat(submitAsVisitor("other", "{\"content\":\"내용\",\"extra\":\"\"}", "203.0.113.14"))
          .hasStatus(HttpStatus.BAD_REQUEST);
      assertThat(inquiryRows()).isEmpty();
    }
  }
}
