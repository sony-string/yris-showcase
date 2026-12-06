package com.yris.admin.activity;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.yris.admin.activity.ActivityFixtures.CommandSeed;
import com.yris.admin.activity.service.CommandGroup;
import com.yris.admin.glossary.GlossaryFixtures;
import com.yris.admin.job.GuideGenJobFixtures;
import com.yris.admin.song.SongFixtures;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.io.UncheckedIOException;
import java.io.UnsupportedEncodingException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 명령 기록 조회를 <strong>실제 계약 뷰 위에서</strong> 돌린다(SPEC-FDH-144-commands §4 케이스 1~16).
 *
 * <p>서비스가 아니라 HTTP로 두드리는 것은 이 슬라이스가 지는 약속에 <strong>응답의 모양</strong>이 포함되기 때문이다 — 필드 이름·중첩 형태·{@code
 * jsonb} 칸이 객체라는 사실이 곧 화면과의 계약이고, 서비스 반환값만 보면 그 계약이 검사되지 않는다.
 *
 * <p>정렬·필터·페이징·요약이 전부 SQL이라 그 판정은 여기서만 검사된다. 슬라이스 테스트는 접힌 파라미터가 무엇인지까지만 본다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class ActivityCommandsIT {

  private static final long ANIME_ID = 21L;
  private static final long UNREGISTERED_ANIME_ID = 22L;
  private static final String COMMANDS = "/v1/anime/%d/activities/commands";

  private static final String ACTOR_MINWOO = "김민우";
  private static final String ACTOR_YOUNGPYO = "김영표";

  private static final OffsetDateTime BASE_TIME =
      OffsetDateTime.of(2026, 8, 1, 0, 0, 0, 0, ZoneOffset.UTC);

  private static final String VIEW_TARGET =
      "{\"anime_id\": 21, \"boundary_n\": 1, \"lang\": \"ko\", \"block_type\": \"battle-record\"}";
  private static final String GLOSSARY_TARGET =
      "{\"lang\": \"ko\", \"entity_id\": \"21:term:marines\"}";

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @BeforeEach
  void registerAnime() {
    GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
  }

  @AfterEach
  void clearFixtures() {
    ActivityFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("정렬과 페이지")
  class OrderingAndPaging {

    /** 케이스 1 — 시각 내림차순, 동률은 명령 식별자 오름차순. 두 번 조회해도 1·2페이지 경계가 같다. */
    @Test
    @DisplayName("동시각 3건이 페이지 경계에 걸려도 순서와 경계가 고정된다")
    void keepsStableOrderAcrossPages() {
      UUID tieA = UUID.fromString("00000000-0000-4000-8000-00000000000a");
      UUID tieB = UUID.fromString("00000000-0000-4000-8000-00000000000b");
      UUID tieC = UUID.fromString("00000000-0000-4000-8000-00000000000c");
      List<String> expected = new ArrayList<>();
      for (int index = 0; index < 25; index++) {
        boolean tied = index >= 19 && index <= 21;
        UUID commandId =
            switch (index) {
              case 19 -> tieA;
              case 20 -> tieB;
              case 21 -> tieC;
              default -> UUID.randomUUID();
            };
        // 신규가 먼저 — index 0이 가장 최근이고, 동률 3건은 19번째 자리의 시각을 함께 쓴다.
        insert(
            CommandSeed.open(
                commandId,
                ANIME_ID,
                "block_regen",
                VIEW_TARGET,
                ACTOR_MINWOO,
                at(-(tied ? 19 : index))));
        expected.add(commandId.toString());
      }

      List<String> firstRun =
          Stream.concat(idsOf(page(1)).stream(), idsOf(page(2)).stream()).toList();
      List<String> secondRun =
          Stream.concat(idsOf(page(1)).stream(), idsOf(page(2)).stream()).toList();

      assertThat(firstRun).containsExactlyElementsOf(expected);
      assertThat(secondRun).containsExactlyElementsOf(firstRun);
      assertThat(idsOf(page(1))).hasSize(20).last().isEqualTo(tieA.toString());
      assertThat(idsOf(page(2))).hasSize(5).startsWith(tieB.toString(), tieC.toString());
    }

    /** 케이스 12 — 마지막 페이지의 7건과, 범위 밖 페이지의 빈 목록 + 실제 전체 건수. */
    @Test
    @DisplayName("47건은 3페이지에 7건이 남고 9페이지는 200 빈 목록이다")
    void pagesToTheEndAndBeyond() {
      seedCorpus();

      assertThat(get(COMMANDS.formatted(ANIME_ID) + "?page=3"))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.page.items.length()").isEqualTo(7);
                assertThat(body).extractingPath("$.page.page").isEqualTo(3);
                assertThat(body).extractingPath("$.page.size").isEqualTo(20);
                assertThat(body).extractingPath("$.page.totalCount").isEqualTo(47);
              });

      assertThat(get(COMMANDS.formatted(ANIME_ID) + "?page=9"))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.page.items.length()").isEqualTo(0);
                assertThat(body).extractingPath("$.page.page").isEqualTo(9);
                assertThat(body).extractingPath("$.page.totalCount").isEqualTo(47);
              });
    }

    private List<String> idsOf(MvcTestResult result) {
      assertThat(result).hasStatusOk();
      try {
        return JsonPath.read(
            result.getResponse().getContentAsString(), "$.page.items[*].commandId");
      } catch (UnsupportedEncodingException exception) {
        throw new UncheckedIOException(exception);
      }
    }

    private MvcTestResult page(int page) {
      return get(COMMANDS.formatted(ANIME_ID) + "?page=" + page);
    }
  }

  @Nested
  @DisplayName("행과 라벨")
  class RowsAndLabels {

    /** 케이스 2 — 소화 완료·소화 대기·취소가 함께 실린다. 대기 목록이 아니다. */
    @Test
    @DisplayName("세 상태가 모두 목록에 든다")
    void carriesEveryState() {
      insert(open("block_regen", VIEW_TARGET, ACTOR_MINWOO, at(0)).markFulfilled());
      insert(open("block_regen", VIEW_TARGET, ACTOR_MINWOO, at(1)));
      insert(open("block_regen", VIEW_TARGET, ACTOR_MINWOO, at(2)).canceled(ACTOR_YOUNGPYO, "회수"));

      assertThat(get(COMMANDS.formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.page.items[*].activityState")
          .asArray()
          .containsExactly("canceled", "open", "fulfilled");
    }

    /** 케이스 3 — 16컬럼 원값이 그대로, JSONB 칸은 객체, 취소 3열이 함께. */
    @Test
    @DisplayName("취소된 곡 링크 명령의 뷰 컬럼 16종이 원값 그대로 실린다")
    void passesEveryViewColumnThrough() {
      UUID linkId = UUID.randomUUID();
      UUID commandId = UUID.randomUUID();
      insert(
          new CommandSeed(
              commandId,
              ANIME_ID,
              "song_link_reject",
              "{\"link_id\": \"%s\"}".formatted(linkId),
              null,
              "{\"status\": \"candidate\", \"url\": \"https://youtu.be/4Vk0LItAhwI\"}",
              null,
              "곡이 다르다",
              ACTOR_YOUNGPYO,
              at(0),
              false,
              ACTOR_MINWOO,
              "실수 적재 — URL 재확인 필요"));

      assertThat(get(COMMANDS.formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                String row = "$.page.items[0]";
                assertThat(body).extractingPath(row + ".commandId").isEqualTo(commandId.toString());
                assertThat(body).extractingPath(row + ".animeId").isEqualTo(21);
                assertThat(body).extractingPath(row + ".commandType").isEqualTo("song_link_reject");
                assertThat(body)
                    .extractingPath(row + ".targetKey.link_id")
                    .isEqualTo(linkId.toString());
                assertThat(body).extractingPath(row + ".correction").isNull();
                assertThat(body).extractingPath(row + ".prior.status").isEqualTo("candidate");
                assertThat(body)
                    .extractingPath(row + ".prior.url")
                    .isEqualTo("https://youtu.be/4Vk0LItAhwI");
                assertThat(body).extractingPath(row + ".instruction").isNull();
                assertThat(body).extractingPath(row + ".reason").isEqualTo("곡이 다르다");
                assertThat(body).extractingPath(row + ".actorName").isEqualTo(ACTOR_YOUNGPYO);
                assertThat(body)
                    .extractingPath(row + ".createdAt")
                    .isEqualTo("2026-08-01T00:00:00Z");
                assertThat(body).extractingPath(row + ".fulfilled").isEqualTo(false);
                assertThat(body).extractingPath(row + ".fulfilledAt").isNull();
                assertThat(body)
                    .extractingPath(row + ".canceledAt")
                    .isEqualTo("2026-08-01T00:30:00Z");
                assertThat(body).extractingPath(row + ".canceledBy").isEqualTo(ACTOR_MINWOO);
                assertThat(body)
                    .extractingPath(row + ".cancelReason")
                    .isEqualTo("실수 적재 — URL 재확인 필요");
                assertThat(body).extractingPath(row + ".activityState").isEqualTo("canceled");
              });
    }

    /** 케이스 4 — 라벨 조인. 표기 교정은 영어 원 표면으로 선다(한국어 표기는 후 값 열이 이미 말한다). */
    @Test
    @DisplayName("표기 교정은 영어 표면으로, 곡 링크 승인은 플랫폼으로 라벨이 선다")
    void assemblesLabelsFromJoinedNames() {
      // 용어(term) 등재는 비인물이어야 계약 CHECK를 지난다 — 개요 픽스처는 인물 고정이라 글로서리 픽스처를 쓴다.
      GlossaryFixtures.insertEntry(
          guideGen(),
          ANIME_ID,
          "21:term:marines",
          "Marines",
          "해병대",
          false,
          GlossaryFixtures.PROVENANCE_EXACT,
          GlossaryFixtures.STAGE_EXACT_KEY,
          3);
      UUID linkId = UUID.randomUUID();
      SongFixtures.insertLink(
          guideGen(),
          linkId,
          ANIME_ID,
          "21:music-releases:we-are",
          "We Are!",
          "youtube",
          "candidate",
          "https://youtu.be/4Vk0LItAhwI");
      insert(
          open("glossary_correct", GLOSSARY_TARGET, ACTOR_MINWOO, at(1))
              .withCorrection("{\"display_ko\": \"해군\"}"));
      insert(
          open(
              "song_link_confirm", "{\"link_id\": \"%s\"}".formatted(linkId), ACTOR_MINWOO, at(0)));

      assertThat(get(COMMANDS.formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.page.items[*].targetLabel")
          .asArray()
          .containsExactly("표기 교정 · Marines", "곡 링크 · YouTube");
    }

    /** 케이스 5 — 라벨 폴백. 이름을 못 풀어도 행이 빠지지 않는다. */
    @Test
    @DisplayName("등재가 없는 표기 교정은 식별자로, 처리된 보강 후보는 후보 식별자로 선다")
    void fallsBackToIdentifiers() {
      UUID candidateId = UUID.randomUUID();
      insert(open("glossary_correct", GLOSSARY_TARGET, ACTOR_MINWOO, at(1)));
      insert(
          open(
                  "enrich_promote",
                  "{\"candidate_id\": \"%s\"}".formatted(candidateId),
                  ACTOR_MINWOO,
                  at(0))
              .withPrior("{\"state\": \"pending_human\"}")
              .markFulfilled());

      assertThat(get(COMMANDS.formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.page.items[*].targetLabel")
          .asArray()
          .containsExactly("표기 교정 · 21:term:marines", "보강 후보 · " + candidateId);
    }
  }

  @Nested
  @DisplayName("필터")
  class Filters {

    /** 케이스 7 — 갈래는 페이지 건수를 좁히고 요약은 작품 전체를 센다. */
    @Test
    @DisplayName("group=glossary는 6건이고 요약은 47·3·2 그대로다")
    void filtersByGroupWithoutTouchingSummary() {
      seedCorpus();

      assertThat(get(COMMANDS.formatted(ANIME_ID) + "?group=glossary"))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.page.items.length()").isEqualTo(6);
                assertThat(body).extractingPath("$.page.totalCount").isEqualTo(6);
                assertThat(body)
                    .extractingPath("$.page.items[*].commandType")
                    .asArray()
                    .containsOnly("glossary_correct");
                assertThat(body).extractingPath("$.summary.totalCount").isEqualTo(47);
                assertThat(body).extractingPath("$.summary.openCount").isEqualTo(3);
                assertThat(body).extractingPath("$.summary.canceledCount").isEqualTo(2);
              });
    }

    /** 케이스 8 — 모르는 갈래는 거절이다. */
    @Test
    @DisplayName("모르는 갈래는 400 invalid-request다")
    void rejectsUnknownGroup() {
      assertThat(get(COMMANDS.formatted(ANIME_ID) + "?group=foo"))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }

    /** 케이스 9 — 기준은 적재자다. 취소만 한 사람은 잡히지 않는다. */
    @Test
    @DisplayName("actor=민우는 적재 11건만 남기고 취소만 한 1건은 뺀다")
    void filtersByActorPartialMatch() {
      seedCorpus();

      assertThat(get(COMMANDS.formatted(ANIME_ID) + "?actor=민우"))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.page.totalCount").isEqualTo(11);
                assertThat(body)
                    .extractingPath("$.page.items[*].actorName")
                    .asArray()
                    .containsOnly(ACTOR_MINWOO);
              });
    }

    @Test
    @DisplayName("적재자 대조는 대소문자를 무시하고 와일드카드를 글자로 본다")
    void matchesActorCaseInsensitivelyAndLiterally() {
      insert(open("block_regen", VIEW_TARGET, "Kim MinWoo", at(0)));
      insert(open("block_regen", VIEW_TARGET, "100%_done", at(1)));

      assertThat(get(COMMANDS.formatted(ANIME_ID) + "?actor=minwoo"))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.page.items[*].actorName")
          .asArray()
          .containsExactly("Kim MinWoo");
      assertThat(get(COMMANDS.formatted(ANIME_ID) + "?actor=%_"))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.page.items[*].actorName")
          .asArray()
          .containsExactly("100%_done");
    }

    /** 케이스 10 — 시작은 포함, 끝은 미포함. 역전은 거절. */
    @Test
    @DisplayName("from은 들고 to는 빠지며, from이 to와 같거나 뒤면 400이다")
    void appliesHalfOpenPeriod() {
      UUID onFrom = UUID.randomUUID();
      UUID inside = UUID.randomUUID();
      UUID onTo = UUID.randomUUID();
      insert(CommandSeed.open(onFrom, ANIME_ID, "block_regen", VIEW_TARGET, ACTOR_MINWOO, at(0)));
      insert(CommandSeed.open(inside, ANIME_ID, "block_regen", VIEW_TARGET, ACTOR_MINWOO, at(48)));
      insert(CommandSeed.open(onTo, ANIME_ID, "block_regen", VIEW_TARGET, ACTOR_MINWOO, at(96)));
      insert(open("block_regen", VIEW_TARGET, ACTOR_MINWOO, at(-1)));

      String period = "?from=2026-08-01T00:00:00Z&to=2026-08-05T00:00:00Z";
      assertThat(get(COMMANDS.formatted(ANIME_ID) + period))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.page.items[*].commandId")
          .asArray()
          .containsExactly(inside.toString(), onFrom.toString());

      for (String reversed :
          new String[] {
            "?from=2026-08-05T00:00:00Z&to=2026-08-01T00:00:00Z",
            "?from=2026-08-01T00:00:00Z&to=2026-08-01T00:00:00Z"
          }) {
        assertThat(get(COMMANDS.formatted(ANIME_ID) + reversed))
            .as(reversed)
            .hasStatus(400)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("invalid-request");
      }
    }

    /** 케이스 11 — 축이 둘 이상이면 모두 만족하는 행만 남는다. */
    @Test
    @DisplayName("기간 안 19건 중 표기 교정 4건만 두 축을 함께 만족한다")
    void combinesAxes() {
      seedCorpus();
      String period = "from=2026-08-01T00:00:00Z&to=2026-08-06T00:00:00Z";

      assertThat(get(COMMANDS.formatted(ANIME_ID) + "?" + period))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.page.totalCount")
          .isEqualTo(19);
      assertThat(get(COMMANDS.formatted(ANIME_ID) + "?group=glossary&" + period))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.page.totalCount")
          .isEqualTo(4);
    }
  }

  @Nested
  @DisplayName("거절과 빈 상태")
  class RejectionsAndEmptiness {

    /** 케이스 13 — 페이지 인자 형식 위반. */
    @Test
    @DisplayName("size=50·page=0·page=abc는 400 invalid-request다")
    void rejectsPagingArguments() {
      for (String query : new String[] {"?size=50", "?page=0", "?page=abc"}) {
        assertThat(get(COMMANDS.formatted(ANIME_ID) + query))
            .as(query)
            .hasStatus(400)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("invalid-request");
      }
    }

    /** 케이스 14 — 등록 표면에 없는 작품. */
    @Test
    @DisplayName("미등록 작품은 404 not-found다")
    void rejectsUnregisteredAnime() {
      assertThat(get(COMMANDS.formatted(UNREGISTERED_ANIME_ID)))
          .hasStatus(404)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("not-found");
    }

    /** 케이스 15 — 등록됐고 명령이 0건이면 정상 응답이다. */
    @Test
    @DisplayName("명령 없는 작품은 200·빈 목록·요약 0·0·0이다")
    void answersEmptyForCommandlessAnime() {
      assertThat(get(COMMANDS.formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"page": {"items": [], "page": 1, "size": 20, "totalCount": 0},
               "summary": {"totalCount": 0, "openCount": 0, "canceledCount": 0}}
              """);
    }

    /** 케이스 16 세션 갈래 — 쿠키 없는 호출은 인터셉터가 막는다. */
    @Test
    @DisplayName("세션이 없으면 401이다")
    void rejectsWithoutSession() {
      assertThat(mvc.get().uri(COMMANDS.formatted(ANIME_ID)).exchange()).hasStatus(401);
    }
  }

  @Nested
  @DisplayName("갈래와 계약 어휘")
  class GroupVocabulary {

    /**
     * 케이스 6의 실스키마판 — 갈래 8개의 합집합이 계약 CHECK 제약이 허용하는 유형과 같다.
     *
     * <p>단위 테스트는 문서의 21종과 대조하고, 여기서는 <strong>실제 제약 정의</strong>와 대조한다. 계약이 유형을 하나 늘리면 형제 레포의 마이그레이션이
     * 이 컨테이너에 그대로 적재되므로 이 테스트가 먼저 깨져 배정을 강제한다.
     */
    @Test
    @DisplayName("갈래 합집합이 review_command의 유형 제약과 같다")
    void groupsMatchContractConstraint() {
      String definition =
          guideGen()
              .sql(
                  """
                  SELECT pg_get_constraintdef(oid) FROM pg_constraint
                   WHERE conrelid = 'review_command'::regclass
                     AND conname = 'review_command_command_type_ck'
                  """)
              .query(String.class)
              .single();
      Matcher matcher = Pattern.compile("'([a-z_]+)'").matcher(definition);
      Set<String> allowed = new java.util.HashSet<>();
      while (matcher.find()) {
        allowed.add(matcher.group(1));
      }

      Set<String> assigned =
          Arrays.stream(CommandGroup.values())
              .flatMap(group -> group.commandTypes().stream())
              .collect(Collectors.toSet());

      assertThat(allowed).as("제약 문면에서 유형을 읽어냈는가").isNotEmpty();
      assertThat(assigned).containsExactlyInAnyOrderElementsOf(allowed);
    }
  }

  /**
   * 명령 47건 — 케이스 7·9·11·12가 공유하는 모수.
   *
   * <p>표기 교정 6건(그중 4건이 08-01~08-05 안), 김민우 적재 11건 + 김민우가 취소만 한 1건, 기간 안 19건, 상태는 소화 42·대기 3·취소
   * 2다(PRD US-1.1의 숫자 그대로).
   */
  private void seedCorpus() {
    for (int index = 0; index < 47; index++) {
      String commandType =
          index < 6 ? "glossary_correct" : (index % 2 == 0 ? "block_regen" : "soft_hide");
      String targetKey = index < 6 ? GLOSSARY_TARGET : VIEW_TARGET;
      String actor = index < 11 ? ACTOR_MINWOO : ACTOR_YOUNGPYO;
      boolean inPeriod = index < 4 || (index >= 6 && index < 21);
      OffsetDateTime createdAt = (inPeriod ? at(24) : at(24 * 9)).plusHours(index);
      CommandSeed seed =
          CommandSeed.open(UUID.randomUUID(), ANIME_ID, commandType, targetKey, actor, createdAt);
      if (index >= 45) {
        seed = seed.canceled(ACTOR_MINWOO, "픽스처 취소");
      } else if (index < 42) {
        seed = seed.markFulfilled();
      }
      insert(seed);
    }
  }

  private static CommandSeed open(
      String commandType, String targetKey, String actor, OffsetDateTime createdAt) {
    return CommandSeed.open(UUID.randomUUID(), ANIME_ID, commandType, targetKey, actor, createdAt);
  }

  private void insert(CommandSeed seed) {
    ActivityFixtures.insert(guideGen(), seed);
  }

  private static OffsetDateTime at(int hourOffset) {
    return BASE_TIME.plusHours(hourOffset);
  }

  /**
   * 방금 발급된 세션.
   *
   * <p>슬라이스가 쓰는 고정 시각을 그대로 쓰면 실제 시계 위에서 이미 만료된 세션이 된다 — 여기서 확인하려는 것은 만료 규칙이 아니라 조회 응답이므로 «지금» 발급한다.
   */
  private MvcTestResult get(String uri) {
    return mvc.get()
        .uri(uri)
        .session(
            AdminSessionTestSupport.authenticatedSession(
                AdminSessionTestSupport.ACCOUNT_ID, Instant.now()))
        .exchange();
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
