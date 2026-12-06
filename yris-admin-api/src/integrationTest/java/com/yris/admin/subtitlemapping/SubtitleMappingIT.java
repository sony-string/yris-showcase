package com.yris.admin.subtitlemapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.job.GuideGenJobFixtures;
import com.yris.admin.overview.OverviewFixtures;
import com.yris.admin.subtitlemapping.dto.interdomain.command.MapSubtitleFileCommand;
import com.yris.admin.subtitlemapping.dto.interdomain.result.SubtitleMappingStatusResult;
import com.yris.admin.subtitlemapping.dto.interdomain.result.SubtitleMappingStatusResult.Row;
import com.yris.admin.subtitlemapping.dto.interdomain.result.SubtitleMappingStatusResult.RowStatus;
import com.yris.admin.subtitlemapping.exception.SubtitleMappingException;
import com.yris.admin.subtitlemapping.service.SubtitleMappingService;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 주소 직접 매핑을 <strong>실제 계약 함수 위에서</strong> 돌린다 — 멱등·부재 걷힘·거부 갈래.
 *
 * <p>계약 함수의 내부 동작(업서트·부재 걷힘)은 스텁하지 않는다 — 무엇을 받고 무엇을 거부하는지가 이 슬라이스의 경계 자체라, 함수를 목으로 세우면 확인되는 것이
 * 없다(SPEC §6). 회차 고정 키의 멱등(ARCH §6 D-8)도 실제 업서트로만 관측된다.
 *
 * <p>매핑 성공 후의 조회는 확장된 뷰 매핑(회차·유래·주소 컬럼)이 실제 행 위에서 읽히는지까지 함께 본다 — 이 층의 실패는 부팅을 통과하고 첫 조회에서야
 * 드러난다({@code ContractViewMappingIT}와 같은 근거).
 *
 * <p>수행자 이름은 인자로 직접 넘긴다 — 세션에서 꺼내는 것은 컨트롤러 몫이고 그 배선은 슬라이스 테스트가 본다.
 */
@PostgresSpringBootTest
class SubtitleMappingIT {

  private static final long ANIME_ID = 21L;

  private static final String SOURCE = "subs";

  private static final String ACTOR = "김민우";

  private static final String FIRST_URL = "https://subs.example/entry/1001/files/one-piece-05.ja.srt";

  private static final String SECOND_URL = "https://subs.example/entry/1001/files/one-piece-05.en.srt";

  @Autowired private SubtitleMappingService subtitleMappingService;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearPipelineTables() {
    SubtitleMappingFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("재매핑 멱등")
  class Idempotency {

    /** 케이스 13 — 같은 회차 다른 주소 2회는 행 하나를 갈아 끼운다. 키가 회차에 고정되지 않으면 행이 증식한다(ARCH §6 D-8). */
    @Test
    @DisplayName("같은 회차 재매핑은 행을 갈아 끼우고 증식하지 않는다")
    void remappingReplacesRow() {
      SubtitleMappingFixtures.insertProcessedEpisode(guideGen(), ANIME_ID, 1, 5, 5);

      subtitleMappingService.mapSubtitleFile(
          new MapSubtitleFileCommand(ANIME_ID, 5, FIRST_URL, ACTOR));
      subtitleMappingService.mapSubtitleFile(
          new MapSubtitleFileCommand(ANIME_ID, 5, SECOND_URL, ACTOR));

      assertThat(mappingRowCount()).isEqualTo(1);
      assertThat(
              guideGen()
                  .sql("SELECT file_url FROM episode_source_mapping WHERE anime_id = :animeId")
                  .param("animeId", ANIME_ID)
                  .query(String.class)
                  .single())
          .as("두 번째 주소로 교체된다 — 마지막 쓰기 승리")
          .isEqualTo(SECOND_URL);
    }
  }

  @Nested
  @DisplayName("매핑 성공의 파급")
  class SuccessfulMapping {

    /** 케이스 14 — 매핑이 서면 그 회차의 미확정 부재 후보가 걷히고, 재조회가 곧 반영 확인이다(즉시 쓰기 — 소화 대기 없음). */
    @Test
    @DisplayName("부재 의심 회차에 매핑이 서면 그 행은 manual이 되고 absence가 걷힌다")
    void mappingLiftsUnconfirmedAbsence() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
      for (int ordinal = 1; ordinal <= 5; ordinal++) {
        SubtitleMappingFixtures.insertProcessedEpisode(guideGen(), ANIME_ID, 1, ordinal, ordinal);
      }
      OverviewFixtures.insertAutoMappedSubtitle(
          guideGen(), ANIME_ID, SOURCE, "ONE PIECE", "one-piece-01.ja.srt", 1);
      OverviewFixtures.insertUnconfirmedAbsence(guideGen(), ANIME_ID, SOURCE, 5);

      subtitleMappingService.mapSubtitleFile(
          new MapSubtitleFileCommand(ANIME_ID, 5, FIRST_URL, ACTOR));
      SubtitleMappingStatusResult result = subtitleMappingService.mappingStatus(ANIME_ID);

      assertThat(result.axisSize()).isEqualTo(5);
      assertThat(result.source()).isEqualTo(SOURCE);
      assertThat(result.unmappedCount()).as("2·3·4화만 미매핑으로 남는다").isEqualTo(3);
      Row first = result.rows().getFirst();
      assertThat(first.status()).isEqualTo(RowStatus.auto);
      assertThat(first.file()).isEqualTo("one-piece-01.ja.srt");
      assertThat(first.fileUrl()).as("자동 행의 주소는 계약상 NULL 고정이다").isNull();
      Row mapped = result.rows().getLast();
      assertThat(mapped.episodeOrdinal()).isEqualTo(5);
      assertThat(mapped.status()).isEqualTo(RowStatus.manual);
      assertThat(mapped.fileUrl()).isEqualTo(FIRST_URL);
      assertThat(mapped.absence()).as("자막이 붙었으니 부재가 더는 참이 아니다(FR-4)").isNull();
      assertThat(absenceRowCount()).as("미확정 부재 후보가 실제로 걷힌다").isZero();
    }
  }

  @Nested
  @DisplayName("계약 거부")
  class ContractRejection {

    /** 케이스 15 — API 경로로 도달 가능한 거부 갈래 전부. 사유 원문이 detail로 나른다(FR-5 — 조용한 성공 금지). */
    @Test
    @DisplayName("빈 주소·http 주소·축 밖 회차·미등록 작품이 각각 사유와 함께 거부된다")
    void rejectsEveryReachableBranch() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
      SubtitleMappingFixtures.insertProcessedEpisode(guideGen(), ANIME_ID, 1, 1, 1);

      assertRejected(new MapSubtitleFileCommand(ANIME_ID, 1, "", ACTOR), "자막 파일 주소가 비었다");
      assertRejected(
          new MapSubtitleFileCommand(ANIME_ID, 1, "https://subs.example/x.srt", ACTOR), "https 절대 주소다");
      assertRejected(new MapSubtitleFileCommand(ANIME_ID, 13, FIRST_URL, ACTOR), "축에 없는 회차다: 13");
      // 미등록 작품 — 선검사가 없어(§2) 계약의 「축에 없는 회차」 거부로 귀결된다.
      assertRejected(new MapSubtitleFileCommand(999L, 1, FIRST_URL, ACTOR), "축에 없는 회차다");

      assertThat(mappingRowCount()).as("거부된 매핑은 행을 남기지 않는다").isZero();
    }

    private void assertRejected(MapSubtitleFileCommand command, String reasonFragment) {
      assertThatThrownBy(() -> subtitleMappingService.mapSubtitleFile(command))
          .isInstanceOf(SubtitleMappingException.class)
          .hasMessageContaining(reasonFragment)
          .extracting(exception -> ((SubtitleMappingException) exception).getErrorCode())
          .isEqualTo(ErrorCode.CONTRACT_REJECTED);
    }
  }

  private int mappingRowCount() {
    return guideGen()
        .sql("SELECT count(*)::int FROM episode_source_mapping")
        .query(Integer.class)
        .single();
  }

  private int absenceRowCount() {
    return guideGen()
        .sql("SELECT count(*)::int FROM subtitle_absence_issue")
        .query(Integer.class)
        .single();
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
