package com.yris.admin.anime.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeCandidatesResult.Candidate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * AniList 응답을 후보로 옮기는 규칙.
 *
 * <p>픽스처는 <strong>실호출 응답에서 뜬 것</strong>이다(2026-08-17) — 지어낸 모양으로 스텁하면 «우리가 상상한 API»를 검증하게 된다. 특히
 * {@code episodes: null}(방영 중)·{@code format: null}(미방영)은 실제로 그렇게 온다.
 */
class AnilistCandidateProviderTest {

  /** 실호출 발췌 — 방영 중(회차 수 없음)·미방영(매체 종류 없음)·완결이 한 응답에 섞여 온다. */
  private static final String REAL_RESPONSE =
      """
      {"data":{"Page":{"media":[
        {"id":21,"title":{"romaji":"ONE PIECE","native":"ONE PIECE"},
         "format":"TV","episodes":null,"startDate":{"year":1999}},
        {"id":171630,"title":{"romaji":"THE ONE PIECE","native":"THE ONE PIECE"},
         "format":null,"episodes":7,"startDate":{"year":2027}},
        {"id":459,"title":{"romaji":null,"native":"ONE PIECE (Movie)"},
         "format":"MOVIE","episodes":1,"startDate":{"year":2000}}
      ]}}}
      """;

  private MockRestServiceServer anilist;
  private AnilistCandidateProvider provider;

  @BeforeEach
  void setUp() {
    RestClient.Builder builder = RestClient.builder().baseUrl("https://graphql.anilist.co");
    anilist = MockRestServiceServer.bindTo(builder).build();
    provider = new AnilistCandidateProvider(builder.build());
  }

  @Test
  @DisplayName("후보 필드를 옮기고, 비는 값은 비운 채로 둔다")
  void mapsCandidatesKeepingAbsentValuesAbsent() {
    anilist
        .expect(method(HttpMethod.POST))
        .andRespond(withSuccess(REAL_RESPONSE, MediaType.APPLICATION_JSON));

    List<Candidate> candidates = provider.search("One Piece");

    assertThat(candidates).hasSize(3);
    assertThat(candidates.getFirst())
        .satisfies(
            candidate -> {
              assertThat(candidate.providerId()).isEqualTo(21);
              assertThat(candidate.title()).isEqualTo("ONE PIECE");
              assertThat(candidate.year()).isEqualTo(1999);
              assertThat(candidate.format()).isEqualTo("TV");
              assertThat(candidate.episodeCount()).as("방영 중 작품은 회차 수가 비어 온다 — 0으로 접지 않는다").isNull();
            });
    assertThat(candidates.get(1).format()).as("미방영작은 매체 종류가 비어 온다").isNull();
  }

  @Test
  @DisplayName("로마자 표기가 없으면 원어 표기를 쓴다")
  void fallsBackToNativeTitle() {
    anilist
        .expect(method(HttpMethod.POST))
        .andRespond(withSuccess(REAL_RESPONSE, MediaType.APPLICATION_JSON));

    assertThat(provider.search("One Piece").get(2).title()).isEqualTo("ONE PIECE (Movie)");
  }

  /** 질의가 {@code type: ANIME}으로 고정돼 실사가 섞이지 않는다 — 판정을 생략한 것이 아니라 질의가 이미 판정한 것이다. */
  @Test
  @DisplayName("AniList 후보는 전부 실사가 아니다")
  void marksEveryCandidateAsAnimation() {
    anilist
        .expect(method(HttpMethod.POST))
        .andRespond(withSuccess(REAL_RESPONSE, MediaType.APPLICATION_JSON));

    assertThat(provider.search("One Piece"))
        .extracting(Candidate::isLiveAction)
        .containsOnly(false);
  }

  /**
   * GraphQL은 오류도 성공 상태코드로 준다 — 이 승격이 없으면 질의 오타가 조용히 «후보 없음»으로 그려진다.
   *
   * <p>실측(2026-08-17): AniList는 필드 오류에 HTTP 400 + {@code errors}를 준다. 그래도 상태코드가 아니라 {@code errors}
   * 키를 보는 것은 GraphQL 규격상 200 + {@code errors}가 정상 응답이기 때문이다 — 공급자가 언제 어느 쪽을 줄지에 우리 판정을 걸지 않는다.
   */
  @Test
  @DisplayName("응답에 errors가 있으면 성공 상태코드여도 실패로 올린다")
  void promotesGraphQlErrorsToFailure() {
    anilist
        .expect(method(HttpMethod.POST))
        .andRespond(
            withSuccess(
                "{\"errors\":[{\"message\":\"Cannot query field\"}],\"data\":null}",
                MediaType.APPLICATION_JSON));

    assertThatThrownBy(() -> provider.search("One Piece")).isInstanceOf(RuntimeException.class);
  }

  @Test
  @DisplayName("공급자 오류 응답도 실패로 나간다")
  void propagatesTransportFailure() {
    anilist.expect(method(HttpMethod.POST)).andRespond(withServerError());

    assertThatThrownBy(() -> provider.search("One Piece")).isInstanceOf(RuntimeException.class);
  }

  /** 검색어를 그대로 보낸다 — 번역하거나 2차 질의를 붙이지 않는다(무엇으로 찾았는지가 사람에게 보여야 한다). */
  @Test
  @DisplayName("검색어를 손대지 않고 그대로 싣는다")
  void sendsSearchTermVerbatim() {
    anilist
        .expect(method(HttpMethod.POST))
        .andExpect(content().string(org.hamcrest.Matchers.containsString("ワンピース")))
        .andRespond(withSuccess(REAL_RESPONSE, MediaType.APPLICATION_JSON));

    provider.search("ワンピース");

    anilist.verify();
  }

  @Test
  @DisplayName("제목 불러오기 — 고른 항목의 영어 제목을 낸다")
  void fetchesEnglishTitle() {
    anilist
        .expect(method(org.springframework.http.HttpMethod.POST))
        .andExpect(content().string(org.hamcrest.Matchers.containsString("english")))
        .andRespond(
            withSuccess(
                """
                {"data":{"Media":{"title":{"english":"Attack on Titan"}}}}
                """,
                org.springframework.http.MediaType.APPLICATION_JSON));

    assertThat(provider.fetchEnglishTitle(16498)).isEqualTo("Attack on Titan");
  }

  @Test
  @DisplayName("제목 불러오기 — 영어 제목이 없으면 null")
  void returnsNullWhenEnglishTitleIsAbsent() {
    anilist
        .expect(method(org.springframework.http.HttpMethod.POST))
        .andRespond(
            withSuccess(
                """
                {"data":{"Media":{"title":{"english":null}}}}
                """,
                org.springframework.http.MediaType.APPLICATION_JSON));

    assertThat(provider.fetchEnglishTitle(1)).isNull();
  }

  /** 없는 식별자도 GraphQL은 성공 상태코드에 errors로 답한다 — 실패로 올리지 않으면 «영어 제목 없음»으로 잘못 그려진다. */
  @Test
  @DisplayName("제목 불러오기 — GraphQL errors(없는 식별자 포함)는 실패다")
  void failsOnGraphqlErrors() {
    anilist
        .expect(method(org.springframework.http.HttpMethod.POST))
        .andRespond(
            withSuccess(
                """
                {"errors":[{"message":"Not Found.","status":404}],"data":{"Media":null}}
                """,
                org.springframework.http.MediaType.APPLICATION_JSON));

    assertThatThrownBy(() -> provider.fetchEnglishTitle(999_999_999))
        .isInstanceOf(RuntimeException.class);
  }
}
