package com.yris.core.curation.service;

import com.yris.core.common.asset.AssetUrlFactory;
import com.yris.core.common.exception.ResourceNotFoundException;
import com.yris.core.curation.dto.interdomain.query.CurationSectionItemsQuery;
import com.yris.core.curation.dto.interdomain.result.CurationItemResult;
import com.yris.core.curation.dto.interdomain.result.CurationSectionItemsResult;
import com.yris.core.curation.repository.CurationItemRow;
import com.yris.core.curation.repository.CurationSectionRepository;
import com.yris.core.guide.dto.interdomain.query.GuideViewabilityQuery;
import com.yris.core.guide.service.GuideViewabilityService;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 섹션 하나의 카드 목록 조회.
 *
 * <p>격리 단위가 섹션이라(계약 분할의 이유) 이 조회의 실패는 그 섹션 하나의 실패로 끝난다 — 다른 섹션·이어보기·셸은 살아 있고 FE가 그 섹션만 재시도한다.
 *
 * <p>카드마다 볼 수 있는 가이드가 있는지도 싣는다 — 가이드 준비 중 작품이 편성돼 있으면 카드가 회차 선택을 열지 않고 준비 중으로 그려야 해서다. 판정은 작품 목록과
 * 같은 {@code guide} 도메인 판정을 쓴다. <strong>트랜잭션을 열지 않는다</strong> — 카드 조회는 단문 하나라 묶을 것이 없고, 판정 저장소의 응답을
 * 기다리는 동안 DB 커넥션을 쥐지 않아야 한다.
 */
@Service
public class CurationSectionItemsService {

  private static final Logger LOG = LoggerFactory.getLogger(CurationSectionItemsService.class);

  private final CurationSectionRepository sectionRepository;
  private final AssetUrlFactory assetUrlFactory;
  private final MeterRegistry meterRegistry;
  private final GuideViewabilityService guideViewabilityService;

  public CurationSectionItemsService(
      CurationSectionRepository sectionRepository,
      AssetUrlFactory assetUrlFactory,
      MeterRegistry meterRegistry,
      GuideViewabilityService guideViewabilityService) {
    this.sectionRepository = sectionRepository;
    this.assetUrlFactory = assetUrlFactory;
    this.meterRegistry = meterRegistry;
    this.guideViewabilityService = guideViewabilityService;
  }

  /**
   * 카드 목록을 요청 언어로 해소해 돌려준다.
   *
   * <p>조회 결과가 <strong>0행이면 404</strong>다 — 쿼리가 게시 섹션당 최소 1행을 보장하므로, 0행은 "카드가 없다"가 아니라 "그 slug의 게시
   * 섹션이 없다"만을 뜻한다. <strong>1행 이상이지만 카드가 0장</strong>인 것은 그와 다른 정상 상태다.
   *
   * <p>스트림 대신 루프인 이유: 카드를 만들면서 <strong>제목 결손을 관측</strong>해야 한다. 스트림에 부작용을 끼워 넣는 것보다 루프가 그 사실을 드러낸다
   * — 부트스트랩의 섹션 해소도 같은 이유로 루프다.
   *
   * @see CurationSectionRepository#findPublishedItems 최소 1행을 보장하는 조인 구조
   * @see ResourceNotFoundException 미존재와 미게시를 같은 404로 수렴시키는 이유
   * @see CurationItemRow 카드가 아닌 자리표시자 행
   */
  public CurationSectionItemsResult load(CurationSectionItemsQuery query) {
    List<CurationItemRow> rows = sectionRepository.findPublishedItems(query.slug(), query.lang());
    if (rows.isEmpty()) {
      throw new ResourceNotFoundException("게시된 큐레이션 섹션이 아니다: slug=" + query.slug());
    }

    List<CurationItemRow> cardRows = rows.stream().filter(row -> row.getAnimeId() != null).toList();
    Map<Long, Boolean> viewable =
        guideViewabilityService
            .find(
                new GuideViewabilityQuery(
                    cardRows.stream().map(CurationItemRow::getAnimeId).toList()))
            .viewableByAnimeId();

    List<CurationItemResult> cards = new ArrayList<>();
    for (CurationItemRow row : cardRows) {
      if (row.getTitle() == null) {
        reportI18nGateLeak(row, query);
      }
      // 판정하지 못한 작품은 볼 수 있는 쪽으로 둔다 — 「없음」으로 채우면 저장소 장애 하나로 편성된 작품이 전부 막힌다.
      cards.add(toCardResult(row, !Boolean.FALSE.equals(viewable.get(row.getAnimeId()))));
    }
    return new CurationSectionItemsResult(List.copyOf(cards));
  }

  /**
   * 게시 작품의 제목 번역이 요청 언어에 없다 — 게시 게이트 누수 1건을 기록한다.
   *
   * <p><strong>응답은 바꾸지 않는다.</strong> 카드 {@code title}은 required이고, 요청 언어 값이 비어도 다른 언어로 대체 렌더하지 않는
   * 것이 계약이다 — 제목은 카드의 1차 식별자라 조용한 언어 뒤섞임이 곧 오식별이 된다. 카드를 제외하는 것도 답이 아니다: 부트스트랩의 {@code itemCount}가
   * 그 카드를 이미 세었으므로 제외하면 예약한 자리와 도착한 카드 수가 어긋난다. 그래서 이 지점은 <strong>기록만</strong> 한다.
   *
   * <p>기록이 없으면 이 사건은 서버에서 완전히 무증상이다: 응답은 200이고, required 위반은 FE Zod 경계에서 throw돼 그 섹션만 죽는다. 원인(어드민이
   * 채우지 않은 번역)과 증상(FE 에러율)이 서로 다른 시스템에 있어서, 서버 쪽 흔적이 없으면 고칠 대상을 특정할 수 없다.
   *
   * <p>{@code slug}는 지표 태그로는 금지지만 로그 본문에는 싣는다 — 어느 편성을 고쳐야 하는지가 그 값이다.
   *
   * @see CurationI18nGateLeak 레벨·태그·로그 반출 규약의 소유자
   */
  private void reportI18nGateLeak(CurationItemRow row, CurationSectionItemsQuery query) {
    LOG.error(
        "게시 작품의 제목 번역이 요청 언어에 없어 제목 없는 카드가 나간다. animeId={} slug={} lang={}",
        row.getAnimeId(),
        query.slug(),
        query.lang());
    CurationI18nGateLeak.increment(
        meterRegistry,
        CurationI18nGateLeak.REASON_ANIME_TITLE_MISSING,
        query.lang(),
        "anime_id",
        row.getAnimeId(),
        "slug",
        query.slug());
  }

  private CurationItemResult toCardResult(CurationItemRow row, boolean hasViewableGuide) {
    return new CurationItemResult(
        row.getAnimeId(),
        row.getTitle(),
        assetUrlFactory.absoluteUrl(row.getCoverAssetKey()),
        row.getGenreCode(),
        row.getTotalEpisodes(),
        row.getRecommendationReason(),
        hasViewableGuide);
  }
}
