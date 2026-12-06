package com.yris.admin.subtitlemapping.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.guidegen.entity.AnimeSeasonAxisView;
import com.yris.admin.crossdb.guidegen.entity.SubtitleAbsenceQueueView;
import com.yris.admin.crossdb.guidegen.entity.SubtitleMappingView;
import com.yris.admin.subtitlemapping.dto.interdomain.command.MapSubtitleFileCommand;
import com.yris.admin.subtitlemapping.dto.interdomain.result.SubtitleMappingStatusResult;
import com.yris.admin.subtitlemapping.dto.interdomain.result.SubtitleMappingStatusResult.Row;
import com.yris.admin.subtitlemapping.dto.interdomain.result.SubtitleMappingStatusResult.RowStatus;
import com.yris.admin.subtitlemapping.exception.SubtitleMappingException;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 회차 축 조립·행 상태 판정이 <strong>서버 한 곳에서 SPEC §2 규칙 그대로</strong> 서는가.
 *
 * <p>게이트웨이를 목으로 세운다 — 여기서 보는 것은 표면 3개를 접는 판정이고, 표면이 실제 행을 싣는지는 통합 테스트가 실 PG 위에서 본다.
 *
 * <p>엔티티는 setter가 없고 생성자도 열려 있지 않아 목으로 세운다({@code AnimeHeaderServiceTest} 전례) — 부르는 쪽이 {@code
 * willReturn} 인자 안에서 만들면 미완성 스터빙으로 잡히므로 전부 지역 변수로 먼저 세운다.
 */
class SubtitleMappingServiceTest {

  private static final long ANIME_ID = 21L;

  private SubtitleMappingContractGateway contractGateway;

  private SubtitleMappingService service;

  @BeforeEach
  void setUp() {
    contractGateway = mock(SubtitleMappingContractGateway.class);
    service = new SubtitleMappingService(contractGateway);
    given(contractGateway.isRegistered(ANIME_ID)).willReturn(true);
    given(contractGateway.findSeasonAxis(ANIME_ID)).willReturn(List.of());
    given(contractGateway.findMappings(ANIME_ID)).willReturn(List.of());
    given(contractGateway.findAbsences(ANIME_ID)).willReturn(List.of());
  }

  @Nested
  @DisplayName("회차 축 조립")
  class AxisAssembly {

    /** 케이스 1 — 붙은 행·빈 행이 한 축에 통산 오름차순으로 선다. 자동 행의 주소는 계약상 NULL 고정이다. */
    @Test
    @DisplayName("혼합 축 — auto·none·manual 행이 오름차순 전량으로 선다")
    void assemblesMixedAxis() {
      AnimeSeasonAxisView span = span(1, 3);
      SubtitleMappingView auto1 = mapping(1, "auto", "ONE PIECE", "one-piece-01.ja.srt", null);
      SubtitleMappingView manual3 =
          mapping(3, "manual", "manual:3", "", "https://subs.example/files/op-03.srt");
      given(contractGateway.findSeasonAxis(ANIME_ID)).willReturn(List.of(span));
      given(contractGateway.findMappings(ANIME_ID)).willReturn(List.of(auto1, manual3));

      SubtitleMappingStatusResult result = service.mappingStatus(ANIME_ID);

      assertThat(result.axisSize()).isEqualTo(3);
      assertThat(result.rows())
          .extracting(Row::episodeOrdinal, Row::status, Row::fileUrl)
          .containsExactly(
              org.assertj.core.groups.Tuple.tuple(1, RowStatus.auto, null),
              org.assertj.core.groups.Tuple.tuple(2, RowStatus.none, null),
              org.assertj.core.groups.Tuple.tuple(
                  3, RowStatus.manual, "https://subs.example/files/op-03.srt"));
    }

    /** 케이스 10 — 시즌별 통산 구간의 합집합이 축이다. */
    @Test
    @DisplayName("시즌 다중 구간은 합집합으로 선다")
    void unionsSeasonSpans() {
      AnimeSeasonAxisView season1 = span(1, 3);
      AnimeSeasonAxisView season2 = span(4, 5);
      given(contractGateway.findSeasonAxis(ANIME_ID)).willReturn(List.of(season1, season2));

      SubtitleMappingStatusResult result = service.mappingStatus(ANIME_ID);

      assertThat(result.axisSize()).isEqualTo(5);
      assertThat(result.rows()).extracting(Row::episodeOrdinal).containsExactly(1, 2, 3, 4, 5);
    }

    /** 케이스 8 — 등록됐으나 미처리는 오류가 아니라 빈 축이다(US-1.8). */
    @Test
    @DisplayName("빈 축은 200의 재료다 — axisSize 0·rows 빈 목록")
    void emptyAxisIsNotAnError() {
      SubtitleMappingStatusResult result = service.mappingStatus(ANIME_ID);

      assertThat(result.axisSize()).isZero();
      assertThat(result.rows()).isEmpty();
      assertThat(result.source()).isNull();
      assertThat(result.unmappedCount()).isZero();
    }

    /** 케이스 9의 판정 — 등록 표면 행 부재 = 없는 작품. 슬러그·상태코드 배선은 슬라이스 테스트가 본다. */
    @Test
    @DisplayName("등록 표면에 없는 작품은 not-found다")
    void rejectsUnregisteredAnime() {
      given(contractGateway.isRegistered(ANIME_ID)).willReturn(false);

      assertThatThrownBy(() -> service.mappingStatus(ANIME_ID))
          .isInstanceOf(SubtitleMappingException.class)
          .extracting(exception -> ((SubtitleMappingException) exception).getErrorCode())
          .isEqualTo(ErrorCode.NOT_FOUND);
    }
  }

  @Nested
  @DisplayName("행 상태 판정")
  class RowJudgement {

    /** 케이스 2 — 부재 의심 행은 후보 수·사유·엔트리 링크를 함께 싣는다(FR-1). */
    @Test
    @DisplayName("부재 의심 행은 absence 객체를 싣는다")
    void carriesAbsenceDetail() {
      AnimeSeasonAxisView span = span(5, 5);
      SubtitleAbsenceQueueView absence =
          absence(5, 2, "배정 자막 0건", "ONE PIECE S2", "https://subs.example/entry/1001");
      given(contractGateway.findSeasonAxis(ANIME_ID)).willReturn(List.of(span));
      given(contractGateway.findAbsences(ANIME_ID)).willReturn(List.of(absence));

      Row row = service.mappingStatus(ANIME_ID).rows().getFirst();

      assertThat(row.status()).isEqualTo(RowStatus.absence_suspected);
      assertThat(row.absence().candidateCount()).isEqualTo(2);
      assertThat(row.absence().marker()).isEqualTo("배정 자막 0건");
      assertThat(row.absence().sourceEntry()).isEqualTo("ONE PIECE S2");
      assertThat(row.absence().sourceEntryUrl()).isEqualTo("https://subs.example/entry/1001");
    }

    /** 케이스 3 — 같은 회차에 자동·수기가 함께 있으면 수기가 이긴다(파이프라인의 우선순위와 같은 규율). */
    @Test
    @DisplayName("수기가 이긴다 — 대표는 수기 행, fileCount는 전체 수")
    void manualWinsOverAuto() {
      AnimeSeasonAxisView span = span(1, 1);
      SubtitleMappingView auto = mapping(1, "auto", "ONE PIECE", "one-piece-01.ja.srt", null);
      SubtitleMappingView manual =
          mapping(1, "manual", "manual:1", "", "https://subs.example/files/op-01.srt");
      given(contractGateway.findSeasonAxis(ANIME_ID)).willReturn(List.of(span));
      given(contractGateway.findMappings(ANIME_ID)).willReturn(List.of(auto, manual));

      Row row = service.mappingStatus(ANIME_ID).rows().getFirst();

      assertThat(row.status()).isEqualTo(RowStatus.manual);
      assertThat(row.fileUrl()).isEqualTo("https://subs.example/files/op-01.srt");
      assertThat(row.fileCount()).isEqualTo(2);
    }

    /** 케이스 4 — 같은 유래끼리는 엔트리·파일 오름차순 첫 행이 대표다(뷰에 시각 컬럼이 없어 정렬 축은 이 둘뿐). */
    @Test
    @DisplayName("자동 복수 행의 대표는 엔트리·파일 오름차순 첫 행이다")
    void picksFirstAutoRowAsRepresentative() {
      AnimeSeasonAxisView span = span(1, 1);
      SubtitleMappingView first = mapping(1, "auto", "ONE PIECE", "one-piece-01a.ja.srt", null);
      SubtitleMappingView second = mapping(1, "auto", "ONE PIECE", "one-piece-01b.ja.srt", null);
      given(contractGateway.findSeasonAxis(ANIME_ID)).willReturn(List.of(span));
      given(contractGateway.findMappings(ANIME_ID)).willReturn(List.of(first, second));

      Row row = service.mappingStatus(ANIME_ID).rows().getFirst();

      assertThat(row.file()).isEqualTo("one-piece-01a.ja.srt");
      assertThat(row.fileCount()).isEqualTo(2);
    }

    /** 케이스 5 — 매핑과 부재 의심이 동시에 있으면 붙음이 이긴다(FR-4). 과도기 데이터라 어느 쪽도 오류가 아니다. */
    @Test
    @DisplayName("매핑과 부재 동시엔 붙음이 이기고 absence는 싣지 않는다")
    void mappingWinsOverAbsence() {
      AnimeSeasonAxisView span = span(1, 1);
      SubtitleMappingView auto = mapping(1, "auto", "ONE PIECE", "one-piece-01.ja.srt", null);
      SubtitleAbsenceQueueView absence = absence(1, 0, "", "", "");
      given(contractGateway.findSeasonAxis(ANIME_ID)).willReturn(List.of(span));
      given(contractGateway.findMappings(ANIME_ID)).willReturn(List.of(auto));
      given(contractGateway.findAbsences(ANIME_ID)).willReturn(List.of(absence));

      Row row = service.mappingStatus(ANIME_ID).rows().getFirst();

      assertThat(row.status()).isEqualTo(RowStatus.auto);
      assertThat(row.absence()).isNull();
    }

    /** 케이스 6 — 확정 대기(통산 회차 NULL) 행은 회차 축 모수 밖이다(ARCH §4 — 존재는 후보 수로만 간접 노출). */
    @Test
    @DisplayName("확정 대기 행은 축 행에 나타나지 않는다")
    void excludesReviewRequiredRows() {
      AnimeSeasonAxisView span = span(1, 2);
      SubtitleMappingView reviewRequired =
          mapping(null, null, "ONE PIECE", "one-piece-xx.ja.srt", null);
      given(contractGateway.findSeasonAxis(ANIME_ID)).willReturn(List.of(span));
      given(contractGateway.findMappings(ANIME_ID)).willReturn(List.of(reviewRequired));

      SubtitleMappingStatusResult result = service.mappingStatus(ANIME_ID);

      assertThat(result.rows())
          .extracting(Row::status)
          .containsExactly(RowStatus.none, RowStatus.none);
    }

    /** 케이스 7 — 통산 회차가 축 구간 밖인 매핑 행은 표에 싣지 않는다(FR-1 — 모수는 처리 회차 축). */
    @Test
    @DisplayName("축 밖 매핑 행은 무시되고 unmappedCount에도 미산입이다")
    void ignoresOutOfAxisMappings() {
      AnimeSeasonAxisView span = span(1, 3);
      SubtitleMappingView outOfAxis = mapping(13, "auto", "ONE PIECE", "one-piece-13.ja.srt", null);
      given(contractGateway.findSeasonAxis(ANIME_ID)).willReturn(List.of(span));
      given(contractGateway.findMappings(ANIME_ID)).willReturn(List.of(outOfAxis));

      SubtitleMappingStatusResult result = service.mappingStatus(ANIME_ID);

      assertThat(result.rows()).extracting(Row::episodeOrdinal).containsExactly(1, 2, 3);
      assertThat(result.rows()).extracting(Row::status).allMatch(RowStatus.none::equals);
      assertThat(result.unmappedCount()).isEqualTo(3);
    }
  }

  @Nested
  @DisplayName("요약")
  class Summary {

    /** 케이스 11 — 미매핑 수는 none과 부재 의심의 합이고, 소스는 관측된 어댑터 이름이다. */
    @Test
    @DisplayName("unmappedCount는 none+absence이고 source는 관측값이다")
    void summarizesUnmappedAndSource() {
      AnimeSeasonAxisView span = span(1, 3);
      SubtitleMappingView mapped = mapping(1, "auto", "ONE PIECE", "one-piece-01.ja.srt", null);
      SubtitleAbsenceQueueView absence = absence(3, 0, "", "", "");
      given(contractGateway.findSeasonAxis(ANIME_ID)).willReturn(List.of(span));
      given(contractGateway.findMappings(ANIME_ID)).willReturn(List.of(mapped));
      given(contractGateway.findAbsences(ANIME_ID)).willReturn(List.of(absence));

      SubtitleMappingStatusResult result = service.mappingStatus(ANIME_ID);

      assertThat(result.unmappedCount()).isEqualTo(2);
      assertThat(result.source()).isEqualTo("subs");
    }
  }

  @Nested
  @DisplayName("주소 직접 매핑")
  class MapSubtitleFile {

    /** 케이스 12 단위 갈래 — 명령의 네 값이 그대로 게이트웨이에 간다. 선검증·실존 선검사를 두지 않는다(§2). */
    @Test
    @DisplayName("명령을 게이트웨이에 그대로 위임한다")
    void delegatesToGateway() {
      service.mapSubtitleFile(
          new MapSubtitleFileCommand(ANIME_ID, 2, "https://subs.example/files/op-02.srt", "김민우"));

      then(contractGateway)
          .should()
          .mapSubtitleFile(ANIME_ID, 2, "https://subs.example/files/op-02.srt", "김민우");
    }
  }

  private static AnimeSeasonAxisView span(int firstOrdinal, int lastOrdinal) {
    AnimeSeasonAxisView view = mock(AnimeSeasonAxisView.class);
    given(view.getFirstOrdinal()).willReturn(firstOrdinal);
    given(view.getLastOrdinal()).willReturn(lastOrdinal);
    return view;
  }

  private static SubtitleMappingView mapping(
      Integer episodeOrdinal, String correctionChannel, String entry, String file, String fileUrl) {
    SubtitleMappingView view = mock(SubtitleMappingView.class);
    given(view.getEpisodeOrdinal()).willReturn(episodeOrdinal);
    given(view.getCorrectionChannel()).willReturn(correctionChannel);
    given(view.getEntry()).willReturn(entry);
    given(view.getFile()).willReturn(file);
    given(view.getFileUrl()).willReturn(fileUrl);
    given(view.getSource()).willReturn("subs");
    return view;
  }

  private static SubtitleAbsenceQueueView absence(
      int episodeOrdinal,
      int candidateCount,
      String marker,
      String sourceEntry,
      String sourceEntryUrl) {
    SubtitleAbsenceQueueView view = mock(SubtitleAbsenceQueueView.class);
    given(view.getEpisodeOrdinal()).willReturn(episodeOrdinal);
    given(view.getCandidateCount()).willReturn(candidateCount);
    given(view.getMarker()).willReturn(marker);
    given(view.getSourceEntry()).willReturn(sourceEntry);
    given(view.getSourceEntryUrl()).willReturn(sourceEntryUrl);
    given(view.getSource()).willReturn("subs");
    return view;
  }
}
