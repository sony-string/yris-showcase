package com.yris.core.banner.service;

import com.yris.core.banner.dto.interdomain.query.EventListQuery;
import com.yris.core.banner.dto.interdomain.result.EventListItemResult;
import com.yris.core.banner.dto.interdomain.result.EventListResult;
import com.yris.core.banner.entity.EventListItem;
import com.yris.core.banner.entity.MainBanner;
import com.yris.core.banner.entity.MainBannerKind;
import com.yris.core.banner.repository.EventListItemRepository;
import com.yris.core.common.Language;
import com.yris.core.common.asset.AssetUrlFactory;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 이벤트 목록({@code /event}) 조회(core-web #179). 서버 캐시는 두지 않는다 — 어드민이 저장한 순서가 다음 접속부터 보여야 한다.
 *
 * <p>카드 내용은 메인 공지 배너의 사진 배너를 그대로 쓴다. 메인 배너 조회와 달리 칸(언어권 × 기기)이 없어 PC·모바일 사진을 둘 다 내리고(웹이 화면 폭으로
 * 고른다), 게시 기간도 보지 않는다. 문구는 언어권 열을 고른다.
 */
@Service
@Transactional(transactionManager = "transactionManager", readOnly = true)
public class EventListService {

  private final EventListItemRepository eventListItemRepository;
  private final AssetUrlFactory assetUrlFactory;

  public EventListService(
      EventListItemRepository eventListItemRepository, AssetUrlFactory assetUrlFactory) {
    this.eventListItemRepository = eventListItemRepository;
    this.assetUrlFactory = assetUrlFactory;
  }

  public EventListResult load(EventListQuery query) {
    // 사진 배너만 — 쓰는 쪽(admin-api)이 막지만 다른 종류 행이 섞여 있으면 여기서 버린다.
    List<EventListItemResult> items =
        eventListItemRepository.findInOrderByBannerKind(MainBannerKind.IMAGE).stream()
            .map(item -> toResult(item, query.lang()))
            .toList();
    boolean hasNew = items.stream().anyMatch(EventListItemResult::isNew);
    return new EventListResult(hasNew, items);
  }

  private EventListItemResult toResult(EventListItem item, Language lang) {
    MainBanner banner = item.getBanner();
    boolean korean = lang == Language.KO;
    return new EventListItemResult(
        banner.getId(),
        assetUrlFactory.absoluteUrl(banner.getImagePcAssetKey()),
        assetUrlFactory.absoluteUrl(banner.getImageMobileAssetKey()),
        banner.getLinkUrl(),
        textOrNull(korean ? banner.getTitleKo() : banner.getTitleEn()),
        textOrNull(korean ? banner.getDescriptionKo() : banner.getDescriptionEn()),
        textOrNull(korean ? banner.getCtaLabelKo() : banner.getCtaLabelEn()),
        item.isNew());
  }

  /** 빈 문구는 {@code null}로 — 웹은 {@code null}인 줄만 그리지 않는다. 공백만 든 값도 빈 것으로 본다. */
  private static String textOrNull(String text) {
    return text == null || text.isBlank() ? null : text;
  }
}
