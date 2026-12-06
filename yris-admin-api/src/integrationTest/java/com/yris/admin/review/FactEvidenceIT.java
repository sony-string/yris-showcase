package com.yris.admin.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.job.GuideGenJobFixtures;
import com.yris.admin.review.FactFixtures.Fact;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 사실 근거 — 근거 종류·상태는 계약 뷰가 정하고, 서버는 믿을 수 없는 인용 줄을 비우고 위키 주소를 조립한다. */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class FactEvidenceIT {

  private static final long ANIME_ID = 32L;
  private static final String TIMELINE = "timeline";
  private static final String KEY = "32:timeline:wall";
  private static final String PAYLOAD =
      "{\"timeline\": [{\"title\": \"Wall\", \"description\": \"x\"}]}";
  private static final String WIKI_TEXT = "The walls stand.\nThe titans appear.\nEren screams.";

  @Autowired private MockMvcTester mvc;

  @Autowired private ObjectMapper objectMapper;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearFixtures() {
    FactFixtures.clear(guideGen());
    GuideGenJobFixtures.clear(guideGen());
    guideGen().sql("DELETE FROM subtitle_fact").update();
  }

  /** 케이스 10·11 — 기록 판과 지금 위키가 같으면 인용 줄과 두 주소가 실린다. */
  @Test
  @DisplayName("위키 근거는 인용 줄과 정규화한 호스트의 페이지·판 주소를 싣는다")
  void wikiLinesWithLinks() {
    GuideGenJobFixtures.insertRegistration(
        guideGen(),
        ANIME_ID,
        "HTTPS://user@AttackOnTitan.Fandom.com:443/wiki/Main_Page",
        List.of(TIMELINE),
        false);
    FactFixtures.insertEpisodeAxis(guideGen(), ANIME_ID, 2, "진격 2화 To You, 2,000 Years");
    FactFixtures.insertChunk(guideGen(), ANIME_ID, 2, "4321", WIKI_TEXT);
    insertWikiFact(2, "4321", "The titans appear.");

    JsonNode body = evidence(2, KEY, 1);

    assertThat(body.get("evidenceKind").stringValue()).isEqualTo("wiki_lines");
    assertThat(body.get("plotBasis").stringValue()).isEqualTo("wiki");
    assertThat(body.get("state").stringValue()).isEqualTo("unchanged");
    assertThat(body.get("lines").toString())
        .isEqualTo("[{\"line\":2,\"text\":\"The titans appear.\"}]");
    JsonNode wiki = body.get("wiki");
    assertThat(wiki.get("revisionRecorded").stringValue()).isEqualTo("4321");
    assertThat(wiki.get("recordedUrl").stringValue())
        .isEqualTo("https://attackontitan.fandom.com/index.php?oldid=4321");
    assertThat(wiki.get("currentUrl").stringValue())
        .isEqualTo(
            "https://attackontitan.fandom.com/wiki/%EC%A7%84%EA%B2%A9_2%ED%99%94"
                + "_To_You%2C_2%2C000_Years");
    assertThat(body.get("enrichment").isNull()).isTrue();
  }

  /** 케이스 10 — 줄 원문이 바뀌면 줄은 비우고 링크는 남긴다. 케이스 11 — 쓸 수 없는 개정 번호는 판 주소가 없다. */
  @Test
  @DisplayName("원천이 바뀐 위키 근거는 인용 줄을 비우고 링크를 남기며 r0 개정은 판 주소가 없다")
  void changedWikiSourceDropsLines() {
    GuideGenJobFixtures.insertRegistration(
        guideGen(), ANIME_ID, "attackontitan.fandom.com", List.of(TIMELINE), false);
    FactFixtures.insertEpisodeAxis(guideGen(), ANIME_ID, 2, "Episode 2");
    FactFixtures.insertChunk(guideGen(), ANIME_ID, 2, "r0", "The walls stand.\nA new line.");
    insertWikiFact(2, "r0", "The titans appear.");

    JsonNode body = evidence(2, KEY, 1);

    assertThat(body.get("state").stringValue()).isEqualTo("source_changed");
    assertThat(body.get("lines").isNull()).isTrue();
    assertThat(body.get("wiki").get("recordedUrl").isNull()).isTrue();
    assertThat(body.get("wiki").get("currentUrl").stringValue())
        .isEqualTo("https://attackontitan.fandom.com/wiki/Episode_2");
  }

  /** 케이스 10 — 줄거리 판이 바뀌면 기록 판 문장을 그 표시와 함께 싣는다. 케이스 39g — 자막 근거는 위키가 없다. */
  @Test
  @DisplayName("줄거리 판이 바뀐 자막 근거는 기록 판 문장을 싣고 위키 재료가 없다")
  void replacedSynopsisKeepsRecordedSentences() {
    FactFixtures.insertPlotBasis(guideGen(), ANIME_ID, 3, "subtitle");
    FactFixtures.insertSynopsis(
        guideGen(), ANIME_ID, 3, 1, false, List.of("Old first.", "Old second."));
    FactFixtures.insertSynopsis(
        guideGen(), ANIME_ID, 3, 2, true, List.of("New first.", "New second."));
    FactFixtures.insertSourcedVersion(
        guideGen(),
        ANIME_ID,
        3,
        TIMELINE,
        1,
        "subtitle",
        null,
        1,
        KEY,
        PAYLOAD,
        "[{\"line\": 2}]",
        FactFixtures.citedDigest(guideGen(), "Old second."));

    JsonNode body = evidence(3, KEY, 1);

    assertThat(body.get("evidenceKind").stringValue()).isEqualTo("synopsis_sentences");
    assertThat(body.get("plotBasis").stringValue()).isEqualTo("subtitle");
    assertThat(body.get("state").stringValue()).isEqualTo("synopsis_replaced");
    assertThat(body.get("lines").toString()).isEqualTo("[{\"line\":2,\"text\":\"Old second.\"}]");
    assertThat(body.get("wiki").isNull()).isTrue();
  }

  /** 케이스 39g — 위키 근거인데 등록 호스트를 얻지 못하면 재료는 남고 두 주소가 비어 있다. */
  @Test
  @DisplayName("위키 근거인데 호스트가 없으면 위키 재료는 있고 두 주소가 비어 있다")
  void wikiWithoutHost() {
    FactFixtures.insertEpisodeAxis(guideGen(), ANIME_ID, 2, "Episode 2");
    FactFixtures.insertChunk(guideGen(), ANIME_ID, 2, "4321", WIKI_TEXT);
    insertWikiFact(2, "4321", "The titans appear.");

    JsonNode wiki = evidence(2, KEY, 1).get("wiki");

    assertThat(wiki.get("pageTitle").stringValue()).isEqualTo("Episode 2");
    assertThat(wiki.get("recordedUrl").isNull()).isTrue();
    assertThat(wiki.get("currentUrl").isNull()).isTrue();
  }

  /** 케이스 10 — 보강 사실은 승격한 후보의 문장과 참조 자막 사실을 싣는다. */
  @Test
  @DisplayName("보강 사실은 후보 문장과 참조 자막 파생 사실을 싣고 인용 근거·줄거리 판정이 없다")
  void enrichmentEvidence() {
    String bodyHash = "bh-enriched";
    FactFixtures.insertVersion(
        guideGen(),
        ANIME_ID,
        4,
        TIMELINE,
        1,
        "enriched-auto",
        bodyHash,
        List.of(Fact.of(KEY, PAYLOAD)),
        true);
    String content = "Eren swears revenge";
    guideGen()
        .sql(
            """
            INSERT INTO subtitle_fact
                   (fact_id, anime_id, episode_ordinal, track, fact_type, content,
                    max_episode_touched, version_hash, line_anchors)
            VALUES (gen_random_uuid(), :animeId, 4, 'plain', 'event', :content, 4, 'vh', ARRAY[7])
            """)
        .param("animeId", ANIME_ID)
        .param("content", content)
        .update();
    String digest =
        guideGen()
            .sql("SELECT left(encode(sha256(convert_to(:content, 'UTF8')), 'hex'), 12)")
            .param("content", content)
            .query(String.class)
            .single();
    guideGen()
        .sql(
            """
            INSERT INTO enrichment_candidate
                   (candidate_id, anime_id, episode_ordinal, block_type, delta_payload, state,
                    promoted_delta_id)
            VALUES (:candidateId, :animeId, 4, 'timeline', CAST(:payload AS jsonb), 'auto_promoted',
                    :promoted)
            """)
        .param("candidateId", UUID.randomUUID())
        .param("animeId", ANIME_ID)
        .param(
            "payload",
            "{\"content\": \"candidate sentence\", \"fact_refs\": [\"4:vh:7:%s\"]}"
                .formatted(digest))
        .param("promoted", FactFixtures.deltaId(ANIME_ID, 4, TIMELINE, KEY, bodyHash))
        .update();

    JsonNode body = evidence(4, KEY, 1);

    assertThat(body.get("evidenceKind").stringValue()).isEqualTo("enrichment");
    assertThat(body.get("plotBasis").isNull()).isTrue();
    assertThat(body.get("enrichment").get("candidateContent").stringValue())
        .isEqualTo("candidate sentence");
    assertThat(body.get("enrichment").get("refFacts").get(0).get("content").stringValue())
        .isEqualTo(content);
    assertThat(body.get("wiki").isNull()).isTrue();
  }

  /** 케이스 10 — 수집 삽입곡·인용 없는 사실·없는 사실. */
  @Test
  @DisplayName("수집 곡은 collected, 인용 없는 사실은 none이고 없는 사실은 404 fact-not-found다")
  void collectedNoneAndMissing() {
    FactFixtures.insertVersion(
        guideGen(),
        ANIME_ID,
        5,
        "music-releases",
        1,
        FactFixtures.COLLECTED,
        "bh-song",
        List.of(Fact.of("32:music:op", "{\"music\": [{\"title\": \"OP\"}]}")),
        true);
    FactFixtures.insertActiveFact(guideGen(), ANIME_ID, 6, TIMELINE, KEY, PAYLOAD);

    JsonNode song = evidence(5, "32:music:op", 1, "music-releases");
    assertThat(song.get("evidenceKind").stringValue()).isEqualTo("collected");
    assertThat(song.get("plotBasis").isNull()).isTrue();
    assertThat(song.get("lines").isNull()).isTrue();
    assertThat(evidence(6, KEY, 1).get("evidenceKind").stringValue()).isEqualTo("none");

    assertThat(
            mvc.get()
                .uri(
                    "/v1/anime/{animeId}/facts/evidence?episode=6&block=timeline&foldKey={key}&ordinal=2",
                    ANIME_ID,
                    KEY)
                .session(session())
                .exchange())
        .hasStatus(404)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("fact-not-found");
    assertThat(
            mvc.get()
                .uri(
                    "/v1/anime/{animeId}/facts/evidence?episode=6&block=timeline&ordinal=0",
                    ANIME_ID)
                .session(session())
                .exchange())
        .hasStatus(400)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-query");
  }

  private void insertWikiFact(int episode, String revision, String citedLine) {
    FactFixtures.insertSourcedVersion(
        guideGen(),
        ANIME_ID,
        episode,
        TIMELINE,
        1,
        "wiki",
        revision,
        null,
        KEY,
        PAYLOAD,
        "[{\"line\": 2}]",
        FactFixtures.citedDigest(guideGen(), citedLine));
  }

  private JsonNode evidence(int episode, String foldKey, int ordinal) {
    return evidence(episode, foldKey, ordinal, TIMELINE);
  }

  private JsonNode evidence(int episode, String foldKey, int ordinal, String block) {
    MvcTestResult result =
        mvc.get()
            .uri(
                "/v1/anime/{animeId}/facts/evidence?episode={episode}&block={block}&foldKey={key}&ordinal={ordinal}",
                ANIME_ID,
                episode,
                block,
                foldKey,
                ordinal)
            .session(session())
            .exchange();
    assertThat(result).hasStatusOk();
    return objectMapper.readTree(
        new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8));
  }

  private static org.springframework.mock.web.MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(
        AdminSessionTestSupport.ACCOUNT_ID, Instant.now());
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
