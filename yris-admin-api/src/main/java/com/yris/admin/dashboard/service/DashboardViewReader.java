package com.yris.admin.dashboard.service;

import com.yris.admin.crossdb.guidegen.repository.DashboardViewRepository;
import com.yris.admin.crossdb.guidegen.repository.DashboardViewRepository.AnimeSearchRow;
import com.yris.admin.crossdb.guidegen.repository.DashboardViewRepository.AnimeWorkspaceRow;
import com.yris.admin.crossdb.guidegen.repository.DashboardViewRepository.DashboardSummaryRow;
import com.yris.admin.crossdb.guidegen.repository.DashboardViewRepository.EpisodeSeasonRow;
import com.yris.admin.crossdb.guidegen.repository.DashboardViewRepository.LastReviewRow;
import com.yris.admin.dashboard.dto.interdomain.result.AnimeWorkspacePageResult;
import com.yris.admin.dashboard.dto.interdomain.result.DashboardSummaryResult;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 파이프라인 계약 뷰를 읽는 자리 — 대시보드 세 조회가 전부 여기를 거친다.
 *
 * <p>트랜잭션 매니저 이름을 명시한다. 생략하면 어드민 자기 DB 경계에 붙어 파이프라인 저장소 조회가 엉뚱한 트랜잭션에 묶인 채 <strong>예외 없이</strong>
 * 성공한다.
 *
 * <p><strong>목록의 두 쿼리를 한 읽기 경계 안에 둔다.</strong> 본문과 전체 건수를 따로 열면 그 사이의 변동이 «7건이라면서 8행이 온다»로 새어 나오고,
 * 화면은 그것을 자기 버그로 읽는다.
 *
 * <p>검색어를 SQL 패턴으로 옮기는 일도 여기서 한다 — 이스케이프 규칙이 쿼리와 한 몸이라, 부르는 쪽으로 올리면 그 규칙을 아는 자리가 늘어난다.
 */
@Service
@Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
public class DashboardViewReader {

  /** {@code LIKE}에서 뜻을 갖는 문자 — 리터럴로 만들려면 이스케이프 문자를 앞에 붙여야 한다. */
  private static final String LIKE_ESCAPE = "\\";

  /** 식별자 축을 끄는 값. 검색어가 숫자가 아니면 이것을 넘겨 그 조건이 아무것도 매치하지 않게 한다. */
  private static final String NO_IDENTIFIER = "";

  private final DashboardViewRepository dashboardViewRepository;

  public DashboardViewReader(DashboardViewRepository dashboardViewRepository) {
    this.dashboardViewRepository = dashboardViewRepository;
  }

  /** 요약 4수치. 등록이 0건이면 전부 0인 값이 온다 — 빈 응답이 아니다. */
  public DashboardSummaryResult summary() {
    DashboardSummaryRow row = dashboardViewRepository.findSummary();
    return new DashboardSummaryResult(
        row.getAnimeCount(),
        row.getRunningAnimeCount(),
        row.getFailedAnimeCount(),
        row.getPendingReviewViewCount());
  }

  /**
   * 목록 한 페이지 — 프레임워크의 페이지를 <strong>서버 안에서</strong> 계약 형태로 옮긴다.
   *
   * <p>페이지 번호가 두 기준을 오간다. 계약은 사람이 보는 번호라 1부터 세고, 데이터 접근 계층은 0부터 센다 — 그 변환이 이 한 줄에만 있어야 다른 자리에서 한 칸씩
   * 밀린 페이지가 나오지 않는다.
   *
   * <p>정렬을 페이지 요청에 싣지 않는다. 순서는 표시명 폴백 식 위에 서 있어 SQL이 이미 확정했고, 여기서 한 벌 더 얹으면 두 정렬이 겹친다.
   *
   * <p>회차 수와 마지막 검수는 본문을 읽은 뒤 <strong>이 페이지 작품 ID로만</strong> 묻는다. 본문은 정렬 때문에 작품 전량을 계산하므로, 거기에 붙이면
   * 화면에 안 보이는 작품까지 센다(SPEC-FDH-338 §3).
   *
   * @param page 1부터 세는 페이지 번호
   * @param size 한 페이지에 담을 행 수
   */
  public AnimeWorkspacePageResult findPage(int page, int size) {
    Page<AnimeWorkspaceRow> found =
        dashboardViewRepository.findWorkspacePage(PageRequest.of(page - 1, size));
    List<Long> animeIds = found.getContent().stream().map(AnimeWorkspaceRow::getAnimeId).toList();
    Map<Long, List<AnimeWorkspacePageResult.EpisodeSeason>> seasons = episodeSeasons(animeIds);
    Map<Long, AnimeWorkspacePageResult.LastReview> lastReviews = lastReviews(animeIds);
    return new AnimeWorkspacePageResult(
        found.getContent().stream()
            .map(
                row ->
                    toRow(
                        row,
                        seasons.getOrDefault(row.getAnimeId(), List.of()),
                        lastReviews.get(row.getAnimeId())))
            .toList(),
        page,
        size,
        found.getTotalElements());
  }

  /** 작품별 시즌 목록 — 조회가 작품·시즌 오름차순이라 묶기만 하면 순서가 그대로다. */
  private Map<Long, List<AnimeWorkspacePageResult.EpisodeSeason>> episodeSeasons(
      List<Long> animeIds) {
    if (animeIds.isEmpty()) {
      return Map.of();
    }
    return dashboardViewRepository.findEpisodeSeasons(animeIds).stream()
        .collect(
            Collectors.groupingBy(
                EpisodeSeasonRow::getAnimeId,
                Collectors.mapping(
                    row ->
                        new AnimeWorkspacePageResult.EpisodeSeason(
                            row.getSeason(),
                            row.getRegisteredCount(),
                            row.getGeneratedCount(),
                            row.getPublishedCount(),
                            row.getHiddenCount()),
                    Collectors.toList())));
  }

  private Map<Long, AnimeWorkspacePageResult.LastReview> lastReviews(List<Long> animeIds) {
    if (animeIds.isEmpty()) {
      return Map.of();
    }
    return dashboardViewRepository.findLastReviews(animeIds).stream()
        .collect(
            Collectors.toMap(
                LastReviewRow::getAnimeId,
                row ->
                    new AnimeWorkspacePageResult.LastReview(
                        row.getActorName(), row.getOccurredAt())));
  }

  /**
   * 검색 제안 — 식별자 축은 검색어 전체가 숫자일 때만 켠다.
   *
   * <p>숫자 일부가 걸리는 부분일치를 두지 않는 이유는 식별자가 사람이 읽는 이름이 아니기 때문이다. {@code 2}로 21·23까지 제안하면 그 목록은 «2로 시작하는
   * 무엇»일 뿐 사람이 찾던 것과 관계가 없다.
   *
   * @param text 트림을 마친 검색어
   */
  public List<SearchMatch> search(String text) {
    return dashboardViewRepository.search(likePattern(text), identifierText(text)).stream()
        .map(DashboardViewReader::toMatch)
        .toList();
  }

  /**
   * 검색이 찾아낸 작품 하나 — 파이프라인 쪽이 아는 만큼이다.
   *
   * <p>노출 여부가 여기 없는 것은 그 사실이 다른 논리 DB에 살기 때문이다. 계약 뷰가 줄 수 없는 값을 이 타입에 빈칸으로 두면 «아직 안 채워진 값»이 응답으로 새어
   * 나갈 수 있다.
   *
   * @param animeId 작품 식별자
   * @param displayTitle 표시명
   */
  public record SearchMatch(long animeId, String displayTitle) {}

  private static SearchMatch toMatch(AnimeSearchRow row) {
    return new SearchMatch(row.getAnimeId(), row.getDisplayTitle());
  }

  private static AnimeWorkspacePageResult.Row toRow(
      AnimeWorkspaceRow row,
      List<AnimeWorkspacePageResult.EpisodeSeason> episodeSeasons,
      AnimeWorkspacePageResult.LastReview lastReview) {
    return new AnimeWorkspacePageResult.Row(
        row.getAnimeId(),
        row.getDisplayTitle(),
        row.getLatestJobStatus(),
        row.getJobCount(),
        requestedRange(row),
        row.getPendingReviewViewCount(),
        row.getWithdrawn(),
        episodeSeasons,
        lastReview);
  }

  /**
   * 누적 요청 구간 — 한쪽만 있는 상태를 만들지 않는다.
   *
   * <p>뷰가 두 값을 같은 조건으로 합성하므로 함께 서거나 함께 빈다. 그럼에도 둘 다 있는지 보는 것은, 한쪽만 실린 행이 오면 «시작 없는 구간»이 화면에 그려지기
   * 때문이다.
   */
  private static AnimeWorkspacePageResult.EpisodeRange requestedRange(AnimeWorkspaceRow row) {
    if (row.getRequestedStart() == null || row.getRequestedEnd() == null) {
      return null;
    }
    return new AnimeWorkspacePageResult.EpisodeRange(
        row.getRequestedStart(), row.getRequestedEnd());
  }

  /**
   * 부분일치 패턴 — 검색어 안의 와일드카드를 리터럴로 만든다.
   *
   * <p>이스케이프 문자 자신을 먼저 바꾸는 순서가 중요하다. 나중에 바꾸면 방금 붙인 이스케이프 문자까지 다시 이스케이프돼 패턴이 뒤틀린다.
   *
   * <p>대소문자를 무시하려고 양쪽을 소문자로 접는다. 로케일을 고정하는 것은 일부 언어에서 대문자 I가 점 없는 소문자로 접혀, 같은 검색어가 서버 로케일에 따라 다른
   * 결과를 내는 것을 막기 위해서다.
   */
  private static String likePattern(String text) {
    String escaped =
        text.replace(LIKE_ESCAPE, LIKE_ESCAPE + LIKE_ESCAPE)
            .replace("%", LIKE_ESCAPE + "%")
            .replace("_", LIKE_ESCAPE + "_");
    return "%" + escaped.toLowerCase(Locale.ROOT) + "%";
  }

  /**
   * 식별자 축에 넘길 값.
   *
   * <p>파싱까지 해 보는 것은 자릿수 때문이다. 숫자로만 이뤄졌어도 식별자 범위를 넘는 값은 데이터베이스에서 캐스팅이 터지므로, 그런 검색어는 «숫자가 아닌 것»과 같게
   * 다뤄 제목 축만 훑는다.
   */
  private static String identifierText(String text) {
    try {
      Long.parseLong(text);
      return text;
    } catch (NumberFormatException e) {
      return NO_IDENTIFIER;
    }
  }
}
