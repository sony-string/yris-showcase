package com.yris.admin.glossary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;

import com.yris.admin.crossdb.guidegen.entity.AdminActivityView;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import com.yris.admin.glossary.dto.interdomain.command.CorrectGlossaryDisplayCommand;
import com.yris.admin.glossary.dto.interdomain.result.GlossaryListResult;
import com.yris.admin.glossary.dto.interdomain.result.ManualTermListResult;
import com.yris.admin.glossary.service.GlossaryService;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * 조회 2종을 <strong>실제 계약 뷰 위에서</strong> 돌린다.
 *
 * <p>이 슬라이스의 값은 뷰가 산출하는 것(검수 필요 판정·첫 등장·정본 모순)과 명령 표면을 맞춰 본 결과라 목으로는 아무것도 확인되지 않는다. 계약 뷰가 raw 테이블
 * 위에 서 있으므로 픽스처는 테스트 커넥션으로 그 테이블에 직접 넣는다(운영에서는 불가능한 경로다).
 *
 * <p>작품 식별자를 상수로 쓴다. 이 탭은 <strong>서빙 축을 읽지 않으므로</strong> 작품 행이 실재할 필요가 없다 — 작품이 있는지는 탭바의 제목 조회가
 * 판정하고, 이 조회는 등재가 0건인 작품과 없는 작품을 가르지 않는다.
 */
@PostgresSpringBootTest
class GlossaryQueryIT {

  private static final long ANIME_ID = 21L;

  @Autowired private GlossaryService glossaryService;

  @MockitoSpyBean private AdminActivityViewRepository adminActivityViewRepository;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearPipelineTables() {
    GlossaryFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("등재 목록")
  class Entries {

    @Test
    @DisplayName("노출 빈도 내림차순으로 서고 동률은 엔티티 식별자로 끊는다")
    void ordersByExposureThenEntityId() {
      insertEntry("21:character:zoro", "Zoro", "조로", 7);
      insertEntry("21:character:luffy", "Luffy", "루피", 7);
      insertEntry("21:character:nami", "Nami", "나미", 31);

      List<GlossaryListResult.Entry> items = glossaryService.glossaries(ANIME_ID).items();

      assertThat(items)
          .extracting(GlossaryListResult.Entry::entityId)
          .containsExactly("21:character:nami", "21:character:luffy", "21:character:zoro");
    }

    @Test
    @DisplayName("뷰 컬럼이 가공 없이 실린다")
    void carriesViewColumnsAsIs() {
      GlossaryFixtures.insertEntry(
          guideGen(),
          ANIME_ID,
          "21:character:luffy",
          "Luffy",
          "몽키 D. 루피",
          true,
          GlossaryFixtures.PROVENANCE_EXACT,
          GlossaryFixtures.STAGE_EXACT_KEY,
          31);
      GlossaryFixtures.insertFirstAppearance(guideGen(), ANIME_ID, "21:character:luffy", 3);

      GlossaryListResult.Entry entry = glossaryService.glossaries(ANIME_ID).items().getFirst();

      assertThat(entry.animeId()).isEqualTo(ANIME_ID);
      assertThat(entry.surfaceEn()).isEqualTo("Luffy");
      assertThat(entry.displayKo()).isEqualTo("몽키 D. 루피");
      assertThat(entry.person()).isTrue();
      assertThat(entry.provenance()).isEqualTo(GlossaryFixtures.PROVENANCE_EXACT);
      assertThat(entry.matchStage()).isEqualTo(GlossaryFixtures.STAGE_EXACT_KEY);
      assertThat(entry.exposureCount()).isEqualTo(31);
      assertThat(entry.firstAppearanceOrdinal()).isEqualTo(3);
      assertThat(entry.needsReview()).isFalse();
      assertThat(entry.withdrawn()).isFalse();
    }

    /** 표기를 확보하지 못한 행은 비어 있는 것이 사실이다 — 영어 표면이나 음차로 채우면 그 사실이 사라진다. */
    @Test
    @DisplayName("표기 미확보 행은 표기가 null로 실린다")
    void carriesMissingDisplayAsNull() {
      GlossaryFixtures.insertEntry(
          guideGen(),
          ANIME_ID,
          "21:character:iso",
          "a girl",
          null,
          true,
          GlossaryFixtures.PROVENANCE_LLM,
          GlossaryFixtures.STAGE_TRANSLITERATION,
          3);

      GlossaryListResult.Entry entry = glossaryService.glossaries(ANIME_ID).items().getFirst();

      assertThat(entry.displayKo()).isNull();
      assertThat(entry.surfaceEn()).isEqualTo("a girl");
      assertThat(entry.firstAppearanceOrdinal()).isNull();
    }

    /** 두 사유가 한 행에 공존한다. 라벨 하나로 접으면 「고쳐도 안 풀리는」 갈래가 그 행에서 사라진다. */
    @Test
    @DisplayName("자동 산출 표기와 정본 모순이 원인 컬럼 둘로 함께 실린다")
    void carriesBothReviewReasons() {
      insertLlmEntry("21:term:marines", "Marines", "마린즈", 12);
      GlossaryFixtures.insertCanonConflict(guideGen(), ANIME_ID, "마린즈", "해군");

      GlossaryListResult.Entry entry = glossaryService.glossaries(ANIME_ID).items().getFirst();

      assertThat(entry.needsReview()).isTrue();
      assertThat(entry.provenance()).isEqualTo(GlossaryFixtures.PROVENANCE_LLM);
      assertThat(entry.canonConflict()).isEqualTo("해군");
    }

    @Test
    @DisplayName("철회분도 목록에 남고 철회자·시각·사유가 실린다")
    void keepsWithdrawnEntries() {
      insertLlmEntry("21:character:iso", "a girl", "어 걸", 3);
      GlossaryFixtures.withdrawEntry(
          guideGen(), ANIME_ID, "21:character:iso", "김민우", "이름이 아닌 무명 지칭 서술구");

      GlossaryListResult.Entry entry = glossaryService.glossaries(ANIME_ID).items().getFirst();

      assertThat(entry.withdrawn()).isTrue();
      assertThat(entry.withdrawnBy()).isEqualTo("김민우");
      assertThat(entry.withdrawnAt()).isNotNull();
      assertThat(entry.withdrawReason()).isEqualTo("이름이 아닌 무명 지칭 서술구");
    }

    /** 순서가 곧 이력이다 — 마지막 원소가 「직전까지 쓰이던 표기」라 서버가 다시 정렬하면 그 뜻이 깨진다. */
    @Test
    @DisplayName("이전 표기 목록이 쌓인 순서 그대로 실린다")
    void preservesSupersededOrder() {
      GlossaryFixtures.insertEntry(
          guideGen(),
          ANIME_ID,
          "21:term:marines",
          "Marines",
          "해군",
          false,
          GlossaryFixtures.PROVENANCE_MANUAL,
          GlossaryFixtures.STAGE_EXACT_KEY,
          12,
          List.of("마린즈", "해병대"));

      GlossaryListResult.Entry entry = glossaryService.glossaries(ANIME_ID).items().getFirst();

      assertThat(entry.supersededDisplayKo()).containsExactly("마린즈", "해병대");
    }

    @Test
    @DisplayName("등재가 0건인 작품은 빈 목록이다")
    void returnsEmptyListForAnimeWithoutEntries() {
      assertThat(glossaryService.glossaries(ANIME_ID).items()).isEmpty();
    }
  }

  @Nested
  @DisplayName("소화 대기 접기")
  class PendingCorrections {

    @Test
    @DisplayName("미소화 명령이 걸린 행에 대기 표시와 적재한 후 값이 붙는다")
    void foldsPendingCorrectionIntoRow() {
      insertLlmEntry("21:term:marines", "Marines", "마린즈", 12);
      enqueueCorrection("21:term:marines", "해군");

      GlossaryListResult.Entry entry = glossaryService.glossaries(ANIME_ID).items().getFirst();

      assertThat(entry.correctionPending()).isTrue();
      assertThat(entry.pendingDisplayKo()).isEqualTo("해군");
      assertThat(entry.displayKo()).isEqualTo("마린즈");
    }

    /** 명령 축이 행마다 격리돼야 한다 — 남의 명령이 이 행의 대기가 되면 어드민이 고칠 수 있는 행을 잠근다. */
    @Test
    @DisplayName("다른 등재의 명령과 소화·취소분은 이 행의 대기가 아니다")
    void isolatesCommandsPerEntry() {
      insertLlmEntry("21:term:marines", "Marines", "마린즈", 12);
      insertLlmEntry("21:term:grandline", "Grand Line", "그랜드 라인", 8);

      enqueueCorrection("21:term:marines", "해군");
      cancelOpenCommands();
      enqueueCorrection("21:term:marines", "해군");
      fulfillOpenCommands();
      enqueueCorrection("21:term:grandline", "위대한 항로");

      List<GlossaryListResult.Entry> items = glossaryService.glossaries(ANIME_ID).items();

      assertThat(items)
          .filteredOn(entry -> entry.entityId().equals("21:term:marines"))
          .allSatisfy(entry -> assertThat(entry.correctionPending()).isFalse());
      assertThat(items)
          .filteredOn(entry -> entry.entityId().equals("21:term:grandline"))
          .allSatisfy(entry -> assertThat(entry.correctionPending()).isTrue());
    }

    /** 행마다 조회하면 등재 수만큼 쿼리가 늘어 전량 응답의 전제가 조용히 깨진다. */
    @Test
    @DisplayName("등재가 몇 건이든 명령 표면을 한 번만 읽는다")
    void readsCommandSurfaceOnce() {
      for (int index = 0; index < 50; index++) {
        insertLlmEntry("21:term:t%02d".formatted(index), "T%02d".formatted(index), "용어", index);
      }
      enqueueCorrection("21:term:t01", "고친 표기");
      clearInvocations(adminActivityViewRepository);

      glossaryService.glossaries(ANIME_ID);

      then(adminActivityViewRepository)
          .should(times(1))
          .findByAnimeIdAndCommandTypeAndActivityStateOrderByCreatedAtDesc(
              ANIME_ID, ContractFunctionSql.GLOSSARY_CORRECT, AdminActivityView.STATE_OPEN);
    }
  }

  @Nested
  @DisplayName("수기 사전 목록")
  class ManualTerms {

    /** 이 뷰에는 {@code ORDER BY}가 아예 없다 — 조회가 정렬을 확정하지 않으면 같은 목록이 호출마다 다른 순서로 온다. */
    @Test
    @DisplayName("최종 시각 내림차순으로 서고 동률은 정규화 표면으로 끊는다")
    void ordersByUpdatedAtThenSurfaceKey() {
      GlossaryFixtures.insertManualTerm(
          guideGen(), ANIME_ID, "Red Line", "레드 라인", "김민우", "2026-08-05T09:12:40+09:00");
      GlossaryFixtures.insertManualTerm(
          guideGen(), ANIME_ID, "Grand Line", "위대한 항로", "김민우", "2026-08-05T09:12:40+09:00");
      GlossaryFixtures.insertManualTerm(
          guideGen(), ANIME_ID, "Devil Fruit", "악마의 열매", "김민우", "2026-08-06T09:12:40+09:00");

      List<ManualTermListResult.ManualTerm> items = glossaryService.manualTerms(ANIME_ID).items();

      assertThat(items)
          .extracting(ManualTermListResult.ManualTerm::surfaceEn)
          .containsExactly("Devil Fruit", "Grand Line", "Red Line");
    }

    @Test
    @DisplayName("뷰 컬럼이 가공 없이 실린다")
    void carriesViewColumnsAsIs() {
      GlossaryFixtures.insertManualTerm(
          guideGen(), ANIME_ID, "Grand Line", "위대한 항로", "김민우", "2026-08-05T09:12:40+09:00");

      ManualTermListResult.ManualTerm term =
          glossaryService.manualTerms(ANIME_ID).items().getFirst();

      assertThat(term.animeId()).isEqualTo(ANIME_ID);
      assertThat(term.surfaceEn()).isEqualTo("Grand Line");
      assertThat(term.surfaceKey()).isEqualTo("grandline");
      assertThat(term.displayKo()).isEqualTo("위대한 항로");
      assertThat(term.actorName()).isEqualTo("김민우");
      assertThat(term.createdAt()).isNotNull();
      assertThat(term.withdrawn()).isFalse();
    }
  }

  private void insertEntry(String entityId, String surfaceEn, String displayKo, int exposure) {
    GlossaryFixtures.insertEntry(
        guideGen(),
        ANIME_ID,
        entityId,
        surfaceEn,
        displayKo,
        true,
        GlossaryFixtures.PROVENANCE_EXACT,
        GlossaryFixtures.STAGE_EXACT_KEY,
        exposure);
  }

  /** 용어 행은 인물이 아니어야 한다 — 계약이 그 불변식을 제약으로 잠근다. */
  private void insertLlmEntry(String entityId, String surfaceEn, String displayKo, int exposure) {
    GlossaryFixtures.insertEntry(
        guideGen(),
        ANIME_ID,
        entityId,
        surfaceEn,
        displayKo,
        !entityId.startsWith(ANIME_ID + ":term:"),
        GlossaryFixtures.PROVENANCE_LLM,
        GlossaryFixtures.STAGE_TRANSLITERATION,
        exposure);
  }

  /** 명령 적재는 계약 함수를 태운다 — 적재 형태가 갈리면 목록의 짝짓기가 곧바로 깨진다. */
  private void enqueueCorrection(String entityId, String displayKo) {
    glossaryService.correct(
        new CorrectGlossaryDisplayCommand(ANIME_ID, entityId, displayKo, "김민우"));
  }

  /** 미소화 명령을 취소분으로 만든다 — 계약 취소와 같은 스탬프다. */
  private void cancelOpenCommands() {
    guideGen()
        .sql(
            """
            UPDATE review_command
               SET canceled_at = now(), canceled_by = '김민우'
             WHERE canceled_at IS NULL AND NOT fulfilled
            """)
        .update();
  }

  /** 파이프라인이 집어 간 상태를 만든다 — 이 서버에는 소화를 마킹하는 계약이 없다. */
  private void fulfillOpenCommands() {
    guideGen()
        .sql(
            """
            UPDATE review_command
               SET fulfilled = true, fulfilled_at = now()
             WHERE canceled_at IS NULL AND NOT fulfilled
            """)
        .update();
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
