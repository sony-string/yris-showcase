package com.yris.admin.publish.service;

import com.yris.admin.common.contract.ViewKey;
import com.yris.admin.crossdb.core.entity.Anime;
import com.yris.admin.crossdb.core.entity.Episode;
import com.yris.admin.crossdb.core.repository.AnimeRepository;
import com.yris.admin.crossdb.core.repository.EpisodeRepository;
import com.yris.admin.crossdb.guidegen.entity.PromotionQueueView;
import com.yris.admin.crossdb.guidegen.entity.ReviewQueueView;
import com.yris.admin.crossdb.guidegen.entity.ViewVersionsView;
import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import com.yris.admin.crossdb.guidegen.repository.ViewVersionsViewRepository.PublishedVersionRow;
import com.yris.admin.publish.dto.interdomain.query.ComparisonQuery;
import com.yris.admin.publish.dto.interdomain.query.PublishAxisQuery;
import com.yris.admin.publish.dto.interdomain.result.ComparisonResult;
import com.yris.admin.publish.dto.interdomain.result.PublishAxisResult;
import com.yris.admin.publish.dto.interdomain.result.PublishAxisResult.Boundary;
import com.yris.admin.publish.dto.interdomain.result.PublishAxisResult.ExcludedIsolated;
import com.yris.admin.publish.dto.interdomain.result.PublishAxisResult.Meta;
import com.yris.admin.publish.dto.interdomain.result.PublishAxisResult.Metrics;
import com.yris.admin.publish.dto.interdomain.result.PublishAxisResult.PendingItem;
import com.yris.admin.publish.dto.interdomain.result.PublishAxisResult.PublishedVersion;
import com.yris.admin.publish.dto.interdomain.result.PublishAxisResult.Row;
import com.yris.admin.publish.exception.PublishException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 게시 축 조회와 판 비교 — 이 탭의 <strong>읽기 절반</strong>이다.
 *
 * <p>게시 축을 한 응답으로 자른다(D-8). 화면의 패널과 응답 경계가 같아 조작 뒤 무엇을 다시 읽어야 하는지가 바로 읽힌다. 회차 목록만 접어 넣지 않는데, 200화+
 * 작품에서 페이지네이션이 중첩되기 때문이다.
 *
 * <p><strong>언어 축이 셋으로 갈린다.</strong> 표와 업로드 목록은 선택 언어, 지표 3종과 격리 안내는 <strong>양 언어 합산</strong>이다.
 * 근거는 실행 단위가 경계이기 때문이다(SD-3) — {@code ko}·{@code en}이 함께 나가므로, 선택 언어로 좁히면 반대 언어만 격리된 뷰의 제외 사실이 화면에서
 * 사라지고 어드민은 «6건 올린다»고 읽은 뒤 5건이 나가는 것을 보게 된다(FR-5 위반).
 *
 * <p><strong>「현재 게시본」은 판 축 하나만 본다.</strong> 검수 표면이 주는 활성 판 번호로 대신하지 않고(ARCH §6 D-2), {@code
 * is_active}·되돌리기 흔적도 술어에 넣지 않는다(SD-8). 되돌리기 직후 이 값이 실제로 나가는 판과 어긋나는 것은 알려진 한계이며 여기서 보정하지 않는다 —
 * 보정하려면 ARCH가 주지 않은 축을 이 슬라이스가 도입해야 한다(SPEC §8 9~11).
 */
@Service
public class PublishAxisService {

  /** 표에 서는 두 상태 — 사람 승인을 거친 것만이다(SD-9). */
  private static final Set<String> VISIBLE_STATUSES =
      Set.of("approved", ContractFunctionSql.STATUS_PUBLISHED);

  private final AnimeRepository animeRepository;
  private final EpisodeRepository episodeRepository;
  private final PublishContractGateway contractGateway;
  private final ObjectMapper objectMapper;

  public PublishAxisService(
      AnimeRepository animeRepository,
      EpisodeRepository episodeRepository,
      PublishContractGateway contractGateway,
      ObjectMapper objectMapper) {
    this.animeRepository = animeRepository;
    this.episodeRepository = episodeRepository;
    this.contractGateway = contractGateway;
    this.objectMapper = objectMapper;
  }

  /**
   * 게시 축 한 벌.
   *
   * @throws PublishException 작품이 없으면 {@code anime-not-found}, 언어가 어휘 밖이면 {@code invalid-request},
   *     경계가 적재 범위 밖이면 {@code episode-not-found}
   */
  public PublishAxisResult axis(PublishAxisQuery query) {
    long animeId = query.animeId();
    Anime anime = requireAnime(animeId);
    String lang = PublishRequestValidator.lang(query.lang());

    Integer max = episodeRepository.findMaxAbsoluteNumber(animeId);
    Meta meta = new Meta(anime.getMetaPublishedAt(), episodeRepository.countByAnimeId(animeId));
    Integer selected = resolveBoundary(query.boundary(), max);
    if (selected == null) {
      // 회차가 하나도 적재되지 않았다. 경계 축이 성립하지 않으므로 그 축의 값을 전부 null로 내고
      // 표·목록·지표는 빈 상태로 낸다 — 0과 «없음»을 화면이 가릴 이유가 없는 자리다.
      return new PublishAxisResult(
          meta,
          new Boundary(null, null, null),
          null,
          new Metrics(0, 0, 0),
          List.of(),
          List.of(),
          new ExcludedIsolated(0, List.of()));
    }

    Episode episode = requireEpisode(animeId, selected);
    List<ReviewQueueView> views = contractGateway.findReviewQueue(animeId, selected);
    List<PromotionQueueView> queue = contractGateway.findPromotionQueue(animeId, selected);

    return new PublishAxisResult(
        meta,
        new Boundary(selected, max, episode.getId()),
        episode.getPublishStatus().name(),
        metricsOf(views, queue),
        rowsOf(views, lang, contractGateway.findPublishedVersions(animeId, selected)),
        pendingItemsOf(views, queue, lang),
        excludedIsolatedOf(views));
  }

  /**
   * 판 비교 — 왼쪽은 게시 축, 오른쪽은 활성 판. <strong>읽기 전용</strong>이다(SD-8 · US-6.1).
   *
   * <p>판 선택·되돌리기 수단을 이 경로에 두지 않는다. 그 축의 소유자는 검수 화면(FDH-138)이고, 여기에 수단을 두면 같은 축을 두 화면이 조작하게 된다.
   *
   * <p><strong>오른쪽이 없으면 빈 오른쪽을 내려보내지 않고 거절한다.</strong> 활성 판이 없다는 것은 그 (경계·언어·블록) 조합의 뷰가 아직 만들어지지
   * 않았다는 뜻이고, 그 조합은 화면에서 도달할 수 없다 — 비교 버튼은 표에 선 행에만 붙고 그 행 자체가 활성 판의 존재 증거다. 그래서 이 실패는 «올 수 없는 요청이
   * 왔다»이지 «값이 비었다»가 아니다.
   *
   * @throws PublishException 작품이 없으면 {@code anime-not-found}, 언어·블록이 어휘 밖이거나 그 조합의 뷰가 없으면 {@code
   *     invalid-request}, 경계가 적재 범위 밖이면 {@code episode-not-found}
   */
  public ComparisonResult comparison(ComparisonQuery query) {
    long animeId = query.animeId();
    requireAnime(animeId);
    String lang = PublishRequestValidator.lang(query.lang());
    String blockType = PublishRequestValidator.blockType(query.blockType());

    Integer max = episodeRepository.findMaxAbsoluteNumber(animeId);
    Integer selected = resolveBoundary(query.boundary(), max);
    if (selected == null) {
      throw PublishException.episodeNotFound(
          "anime %d has no loaded episode to compare".formatted(animeId));
    }
    requireEpisode(animeId, selected);

    ViewKey viewKey = new ViewKey(animeId, selected, lang, blockType);
    ComparisonResult.Side active =
        sideOf(contractGateway.findActiveVersion(viewKey))
            .orElseThrow(
                () ->
                    PublishException.invalidRequest(
                        "no view exists for %s".formatted(viewKey.serialize())));
    return new ComparisonResult(
        blockType,
        sideOf(contractGateway.findLatestPublishedVersion(viewKey)).orElse(null),
        active);
  }

  /**
   * 지표 3종 — <strong>모수가 서로 다르다</strong>(SD-9).
   *
   * <p>「생성된 뷰」는 표에 안 서는 {@code draft}·{@code validated}와 격리분까지 센다. 표와 같은 모수로 세면 «만들어졌는데 아직 검수 전»인
   * 뷰가 어디에도 나타나지 않아, 어드민은 파이프라인이 아무것도 안 만든 것처럼 읽는다.
   *
   * <p>「게시 대기」는 승격 큐 행 수다. 격리·억제는 그 표면의 술어가 이미 뺐으므로 여기서 다시 빼지 않는다 — 두 벌이 되면 갈린다.
   */
  private static Metrics metricsOf(List<ReviewQueueView> views, List<PromotionQueueView> queue) {
    long published =
        views.stream()
            .filter(view -> ContractFunctionSql.STATUS_PUBLISHED.equals(view.getStatus()))
            .count();
    return new Metrics(views.size(), published, queue.size());
  }

  /**
   * 블록 표 — <strong>선택 언어</strong>의 {@code approved}·{@code published} 두 상태만(SD-9).
   *
   * <p>격리된 뷰는 뺀다(FR-5 · US-1.4). 나갈 수 없는 뷰를 표에 세우면 어드민은 그것이 올라가리라 읽는다 — 빠진 사실은 격리 안내가 따로 말한다.
   *
   * <p>블록 종류로 정렬한다. 계약이 순서를 주지 않아 그대로 실으면 같은 조회가 실행마다 다른 순서를 낼 수 있고, 화면은 그 흔들림을 «값이 바뀌었다»로 읽는다.
   */
  private static List<Row> rowsOf(
      List<ReviewQueueView> views, String lang, List<PublishedVersionRow> publishedVersions) {
    Map<String, PublishedVersion> latestByKey = latestPublishedByKey(publishedVersions);
    List<Row> rows = new ArrayList<>();
    for (ReviewQueueView view : views) {
      if (!lang.equals(view.getLang())
          || view.isSignalIsolation()
          || !VISIBLE_STATUSES.contains(view.getStatus())) {
        continue;
      }
      rows.add(
          new Row(
              view.getBlockType(),
              view.getStatus(),
              signalCountOf(view),
              latestByKey.get(langBlockKey(view.getLang(), view.getBlockType()))));
    }
    rows.sort(Comparator.comparing(Row::blockType));
    return List.copyOf(rows);
  }

  /**
   * 뷰마다 «가장 늦게 나간 판» 하나 — 조회가 이미 그 순서로 정렬돼 있다.
   *
   * <p>첫 행만 담고 나머지는 버린다. 정렬이 곧 산식이라 여기서 다시 비교하지 않는다 — 두 자리에 비교가 있으면 그 둘이 갈릴 수 있다.
   */
  private static Map<String, PublishedVersion> latestPublishedByKey(
      List<PublishedVersionRow> rows) {
    Map<String, PublishedVersion> latest = new HashMap<>();
    for (PublishedVersionRow row : rows) {
      latest.computeIfAbsent(
          langBlockKey(row.getLang(), row.getBlockType()),
          key -> new PublishedVersion(row.getVersion(), row.getVersionPublishedAt()));
    }
    return latest;
  }

  /**
   * 위험 신호 5종 중 참인 개수 — <strong>격리는 세지 않는다</strong>.
   *
   * <p>격리는 «봐 두라»가 아니라 «나갈 수 없다»는 판정이라 성격이 다르다. 함께 세면 격리된 뷰가 신호 하나 더 붙은 정상 뷰처럼 보이고, 그 뷰는 애초에 표에도 서지
   * 않는다.
   */
  private static int signalCountOf(ReviewQueueView view) {
    int count = 0;
    count += view.isSignalForwardBleed() ? 1 : 0;
    count += view.isSignalHarness() ? 1 : 0;
    count += view.isSignalEnrichedAuto() ? 1 : 0;
    count += view.isSignalNameAuto() ? 1 : 0;
    count += view.isSignalMaskingFallback() ? 1 : 0;
    return count;
  }

  /**
   * 업로드 대상 — <strong>선택 언어</strong>의 승격 대기다(FR-9).
   *
   * <p>승격 큐가 자격을 정하고, 판 번호는 검수 큐가 준다. 두 표면을 짝지어 만드는 이유는 승격 큐에 판 번호가 없기 때문이다 — 두 표면 다 활성 판 포인터를
   * 통과하므로 짝이 맞지 않는 행이 생기지 않는다.
   *
   * <p>격리 배제를 여기서 한 번 더 건다. 승격 큐의 술어가 이미 격리 마커를 뺐지만, 그 판정 재료({@code isolation_marker})와 표의
   * 신호({@code signal_isolation})는 계약이 서로 다른 열로 준다 — 둘이 갈리는 순간 «표엔 격리인데 올라간다»가 되고, FR-5가 막는 것이 정확히 그
   * 상태다.
   */
  private static List<PendingItem> pendingItemsOf(
      List<ReviewQueueView> views, List<PromotionQueueView> queue, String lang) {
    Set<String> waiting = new HashSet<>();
    for (PromotionQueueView item : queue) {
      waiting.add(langBlockKey(item.getLang(), item.getBlockType()));
    }
    List<PendingItem> items = new ArrayList<>();
    for (ReviewQueueView view : views) {
      if (!lang.equals(view.getLang())
          || view.isSignalIsolation()
          || !waiting.contains(langBlockKey(view.getLang(), view.getBlockType()))) {
        continue;
      }
      ViewKey viewKey =
          new ViewKey(view.getAnimeId(), view.getBoundaryN(), view.getLang(), view.getBlockType());
      items.add(new PendingItem(viewKey.serialize(), view.getVersion()));
    }
    items.sort(Comparator.comparing(PendingItem::viewKey));
    return List.copyOf(items);
  }

  /**
   * 격리로 빠진 것 — <strong>양 언어 합산</strong>이다(FR-5).
   *
   * <p>선택 언어로 좁히지 않는 이유는 실행이 두 언어를 함께 올리기 때문이다. 반대 언어만 격리된 뷰의 제외 사실이 화면에서 사라지면 어드민은 그것을 영영 모른다.
   *
   * <p>사유 코드가 없는 행은 목록에서 뺀다. 계약이 그 판의 사유 행을 갖고 있지 않은 경우이고, 빈 자리를 «사유 없음»이라는 코드로 지어내지 않는다 — 건수에는 그대로
   * 든다.
   */
  private static ExcludedIsolated excludedIsolatedOf(List<ReviewQueueView> views) {
    long count = 0;
    Set<String> reasons = new TreeSet<>();
    for (ReviewQueueView view : views) {
      if (!view.isSignalIsolation()) {
        continue;
      }
      count++;
      if (view.getIsolationReasonCode() != null) {
        reasons.add(view.getIsolationReasonCode());
      }
    }
    return new ExcludedIsolated(count, List.copyOf(reasons));
  }

  private Optional<ComparisonResult.Side> sideOf(Optional<ViewVersionsView> version) {
    return version.map(
        row ->
            new ComparisonResult.Side(
                row.getVersion(),
                row.getStatus(),
                row.getVersionPublishedAt(),
                readPayload(row.getPayload())));
  }

  /** 본문을 트리로만 읽는다 — 자바 타입으로 바인딩하면 미지 필드가 사라져 «달라진 곳»이 실제와 다르게 보인다. */
  private JsonNode readPayload(String payload) {
    return objectMapper.readTree(payload);
  }

  /**
   * 경계 회차를 정한다 — 생략하면 적재 상한이다.
   *
   * <p>형식 위반과 범위 위반의 답이 갈린다. 정수가 아니면 400이고(요청을 고칠 수 있다), 정수인데 적재 범위 밖이면 404다 — 미적재 회차는 {@code
   * episode} 행이 없어 게시본도 공개 상태도 가질 수 없으므로 «그 회차가 없다»가 정확한 답이다(SPEC §4 케이스 15·16).
   *
   * @return 회차가 하나도 적재되지 않았고 경계도 지목되지 않았으면 {@code null}
   */
  private static Integer resolveBoundary(String raw, Integer max) {
    Integer requested = PublishRequestValidator.boundary(raw);
    if (requested == null) {
      return max;
    }
    if (max == null || requested < 1 || requested > max) {
      throw PublishException.episodeNotFound(
          "boundary %d is outside the loaded range [1, %s]".formatted(requested, max));
    }
    return requested;
  }

  private Anime requireAnime(long animeId) {
    return animeRepository
        .findById(animeId)
        .orElseThrow(
            () -> PublishException.animeNotFound("anime %d does not exist".formatted(animeId)));
  }

  /**
   * 그 경계 회차의 행 — 「이 회차 가리기」가 짚을 식별자와 노출 상태가 여기서 나온다(FR-15 · SD-10).
   *
   * <p>상한 안쪽인데 행이 없는 경우는 통산 번호에 구멍이 있다는 뜻이다. 메타 게시의 정합 검사가 그 상태를 막지만(D-3 검사 ③·⑤) 옛 적재분에는 남아 있을 수
   * 있어, 조용히 {@code null}을 싣는 대신 «그 회차가 없다»로 답한다.
   */
  private Episode requireEpisode(long animeId, int boundaryN) {
    return episodeRepository
        .findByAnimeIdAndAbsoluteNumber(animeId, boundaryN)
        .orElseThrow(
            () ->
                PublishException.episodeNotFound(
                    "anime %d has no episode at absolute number %d".formatted(animeId, boundaryN)));
  }

  private static String langBlockKey(String lang, String blockType) {
    return lang + ":" + blockType;
  }
}
