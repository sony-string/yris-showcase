package com.yris.admin.curation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.curation.CurationFixtures.SectionSpec;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 게시 구성 반영과 그 이력을 <strong>실제 core 스키마 위에서</strong> 돌린다.
 *
 * <p>이 조작이 지는 약속은 «성공했는가»가 아니라 <strong>전량이거나 아무것도 아니거나</strong>다. 그래서 실패 갈래에서는 응답 코드만이 아니라 게시 표와 이력
 * 표가 <strong>손대지 않은 채로 남았는지</strong>를 함께 본다 — 부분 적용은 화면이 재조회해도 복구되지 않는 상태다.
 *
 * <p>이력 스냅샷은 참조가 아니라 값이다. 섹션이 개명·삭제된 뒤에도 그때 나간 구성이 읽혀야 하므로, 굳은 원소가 슬러그·두 언어 제목·순서를 그 시점 값으로 담는지까지
 * 본다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "yris.asset.base-url=https://cdn.test")
class CurationPublishedSetIT {

  private static final int HISTORY_LIMIT = 20;

  private static final OffsetDateTime BASE_TIME =
      OffsetDateTime.of(2026, 8, 1, 0, 0, 0, 0, ZoneOffset.UTC);

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @BeforeEach
  @AfterEach
  void clearFixtures() {
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
  }

  @Nested
  @DisplayName("반영")
  class Apply {

    /** 배열 순서가 곧 게시 순서다 — 교체와 이력이 한 트랜잭션이라 성공은 둘 다 남는 것으로만 성립한다. */
    @Test
    @DisplayName("요청 배열이 게시 구성을 통째로 대체하고 그 구성이 이력으로 굳는다")
    void replacesPublishedSetAndFreezesComposition() {
      long beginner = insertSection("beginner-friendly", "입문용", "Beginner friendly");
      long hidden = insertSection("hidden-gems", "숨은 명작", null);
      long weekly = insertSection("weekly-picks", "이번 주 추천", "Weekly picks");
      CurationFixtures.publish(core(), weekly, 1);

      assertThat(applyPublishedSet(List.of(hidden, beginner, weekly)))
          .hasStatusOk()
          .bodyText()
          .isEmpty();

      assertThat(publishedRows())
          .extracting(PublishedRow::sectionId, PublishedRow::displayOrder)
          .containsExactly(tuple(hidden, 1), tuple(beginner, 2), tuple(weekly, 3));
      assertThat(CurationFixtures.countRows(core(), "curation_release_event")).isEqualTo(1);
      assertThat(latestComposition())
          .extracting(
              CompositionRow::sectionId,
              CompositionRow::slug,
              CompositionRow::titleKo,
              CompositionRow::titleEn,
              CompositionRow::displayOrder)
          .containsExactly(
              tuple(hidden, "hidden-gems", "숨은 명작", null, 1),
              tuple(beginner, "beginner-friendly", "입문용", "Beginner friendly", 2),
              tuple(weekly, "weekly-picks", "이번 주 추천", "Weekly picks", 3));
    }

    /** 자리 맞바꾸기가 유니크 제약에 걸리면 어드민이 순서를 바꿀 방법이 없어진다 — 그 자리를 지연 검사가 연다. */
    @Test
    @DisplayName("이미 게시된 둘의 자리를 맞바꾸는 반영이 성공한다")
    void swapsOrderOfAlreadyPublishedSections() {
      long first = insertSection("alpha", "알파", null);
      long second = insertSection("bravo", "브라보", null);
      CurationFixtures.publish(core(), first, 1);
      CurationFixtures.publish(core(), second, 2);

      assertThat(applyPublishedSet(List.of(second, first))).hasStatusOk();

      assertThat(publishedRows())
          .extracting(PublishedRow::sectionId, PublishedRow::displayOrder)
          .containsExactly(tuple(second, 1), tuple(first, 2));
    }

    /** 빈 배열은 «전량 비우기»다 — 확인 게이트는 화면 몫이라 서버는 거절하지 않는다. 아무것도 안 나간 것도 이력이다. */
    @Test
    @DisplayName("빈 배열은 게시를 모두 비우고 그 사실도 이력으로 남는다")
    void clearsEverythingWithEmptyArray() {
      long onlyOne = insertSection("alpha", "알파", null);
      CurationFixtures.publish(core(), onlyOne, 1);

      assertThat(applyPublishedSet(List.of())).hasStatusOk();

      assertThat(CurationFixtures.countRows(core(), "curation_published")).isZero();
      assertThat(CurationFixtures.countRows(core(), "curation_release_event")).isEqualTo(1);
      assertThat(latestComposition()).isEmpty();
    }

    /** 화면 목록이 낡은 채 반영하면 여기로 온다 — 부분 적용을 내면 어드민은 재조회로도 원래 상태를 알 수 없다. */
    @Test
    @DisplayName("사라진 섹션이 하나라도 섞이면 전체를 거절하고 게시·이력이 그대로다")
    void rejectsWholeRequestWhenASectionIsGone() {
      long surviving = insertSection("alpha", "알파", null);
      long alreadyPublished = insertSection("bravo", "브라보", null);
      CurationFixtures.publish(core(), alreadyPublished, 1);
      long gone = insertSection("charlie", "찰리", null);
      CurationFixtures.deleteSection(core(), gone);

      assertThat(applyPublishedSet(List.of(surviving, gone)))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");

      assertThat(publishedRows())
          .extracting(PublishedRow::sectionId, PublishedRow::displayOrder)
          .containsExactly(tuple(alreadyPublished, 1));
      assertThat(CurationFixtures.countRows(core(), "curation_release_event")).isZero();
    }
  }

  @Nested
  @DisplayName("이력 조회")
  class History {

    /** 상한은 서버가 든다 — 더 오랜 열람 요구가 실증되면 그때 페이징을 가산한다. */
    @Test
    @DisplayName("최근 스무 건만 시간 역순으로 나가고 그 앞은 빠진다")
    void listsRecentEventsNewestFirst() {
      List<Long> eventIds = new ArrayList<>();
      for (int ordinal = 0; ordinal <= HISTORY_LIMIT; ordinal++) {
        eventIds.add(
            CurationFixtures.insertReleaseEvent(
                core(), "admin-example", "[]", BASE_TIME.plusHours(ordinal)));
      }

      assertThat(releases())
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.items.length()").isEqualTo(HISTORY_LIMIT);
                assertThat(body)
                    .extractingPath("$.items[0].eventId")
                    .isEqualTo(eventIds.getLast().intValue());
                assertThat(body)
                    .extractingPath("$.items[19].eventId")
                    .isEqualTo(eventIds.get(1).intValue());
                assertThat(body)
                    .extractingPath("$.items[*].eventId")
                    .asArray()
                    .as("가장 오래된 한 건은 상한 밖이다")
                    .doesNotContain(eventIds.getFirst().intValue());
              });
    }

    /** 이력 카드의 «이 구성 불러오기»가 섹션 식별자를 쓴다 — 이름만 남기면 그 버튼을 만들 수 없다. */
    @Test
    @DisplayName("이력 행의 구성 원소가 섹션 식별자·한국어 제목·순서를 나른다")
    void carriesSectionIdForReloading() {
      long beginner = insertSection("beginner-friendly", "입문용", "Beginner friendly");
      long hidden = insertSection("hidden-gems", "숨은 명작", null);

      assertThat(applyPublishedSet(List.of(hidden, beginner))).hasStatusOk();

      assertThat(releases())
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.items.length()").isEqualTo(1);
                assertThat(body)
                    .extractingPath("$.items[0].actorName")
                    .isEqualTo(AdminSessionTestSupport.ACCOUNT_ID);
                assertThat(body).extractingPath("$.items[0].appliedAt").isNotNull();
                assertThat(body).extractingPath("$.items[0].composition.length()").isEqualTo(2);
                assertThat(body)
                    .extractingPath("$.items[0].composition[0].sectionId")
                    .isEqualTo((int) hidden);
                assertThat(body)
                    .extractingPath("$.items[0].composition[0].titleKo")
                    .isEqualTo("숨은 명작");
                assertThat(body)
                    .extractingPath("$.items[0].composition[0].displayOrder")
                    .isEqualTo(1);
                assertThat(body)
                    .extractingPath("$.items[0].composition[1].sectionId")
                    .isEqualTo((int) beginner);
                assertThat(body)
                    .extractingPath("$.items[0].composition[1].displayOrder")
                    .isEqualTo(2);
              });
    }
  }

  /** 게시 표의 한 줄 — 순서가 계약이라 값만이 아니라 자리까지 본다. */
  private record PublishedRow(long sectionId, int displayOrder) {}

  /** 이력에 굳은 구성 원소 하나. 응답이 좁게 내는 값(슬러그·영문 제목)까지 저장은 넓게 한다. */
  private record CompositionRow(
      long sectionId, String slug, String titleKo, String titleEn, int displayOrder) {}

  private long insertSection(String slug, String titleKo, String titleEn) {
    return CurationFixtures.insertSection(
        core(), new SectionSpec(slug, titleKo, titleEn, null, null, null));
  }

  private List<PublishedRow> publishedRows() {
    return core()
        .sql("SELECT section_id, display_order FROM curation_published ORDER BY display_order")
        .query((rs, rowNum) -> new PublishedRow(rs.getLong(1), rs.getInt(2)))
        .list();
  }

  private List<CompositionRow> latestComposition() {
    return core()
        .sql(
            """
            SELECT (entry ->> 'section_id')::bigint AS section_id,
                   entry ->> 'slug' AS slug,
                   entry ->> 'title_ko' AS title_ko,
                   entry ->> 'title_en' AS title_en,
                   (entry ->> 'display_order')::int AS display_order
              FROM curation_release_event e,
                   LATERAL jsonb_array_elements(e.composition) AS entry
             WHERE e.id = (SELECT max(id) FROM curation_release_event)
             ORDER BY (entry ->> 'display_order')::int
            """)
        .query(
            (rs, rowNum) ->
                new CompositionRow(
                    rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getInt(5)))
        .list();
  }

  private MvcTestResult applyPublishedSet(List<Long> sectionIds) {
    String body = "{\"sectionIds\": %s}".formatted(sectionIds);
    return mvc.put()
        .uri("/v1/curations/published-set")
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private MvcTestResult releases() {
    return mvc.get().uri("/v1/curation-releases").session(session()).exchange();
  }

  private static MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(
        AdminSessionTestSupport.ACCOUNT_ID, Instant.now());
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }
}
