package com.yris.core.banner.service;

import com.yris.core.banner.dto.interdomain.query.MainBannerQuery;
import com.yris.core.banner.dto.interdomain.result.MainBannerItemResult;
import com.yris.core.banner.dto.interdomain.result.MainBannerResult;
import com.yris.core.banner.entity.MainBanner;
import com.yris.core.banner.entity.MainBannerConfig;
import com.yris.core.banner.entity.MainBannerKind;
import com.yris.core.banner.repository.MainBannerConfigRepository;
import com.yris.core.banner.repository.MainBannerRepository;
import com.yris.core.common.Language;
import com.yris.core.common.asset.AssetUrlFactory;
import java.time.Clock;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 메인 공지 배너 한 칸 조회(SPEC-FDH-391 §3). 서버 캐시는 두지 않는다 — 저장한 순서가 다음 접속부터 보여야 한다.
 *
 * <p>게시 기간은 접속 때 서버 시각으로 판정한다. 사진은 기기, 문구는 언어권 열을 고른다.
 */
@Service
@Transactional(transactionManager = "transactionManager", readOnly = true)
public class MainBannerService {

  private static final String MOBILE = "mobile";

  private final MainBannerRepository bannerRepository;
  private final MainBannerConfigRepository configRepository;
  private final AssetUrlFactory assetUrlFactory;
  private final Clock clock;

  public MainBannerService(
      MainBannerRepository bannerRepository,
      MainBannerConfigRepository configRepository,
      AssetUrlFactory assetUrlFactory,
      Clock clock) {
    this.bannerRepository = bannerRepository;
    this.configRepository = configRepository;
    this.assetUrlFactory = assetUrlFactory;
    this.clock = clock;
  }

  public MainBannerResult load(MainBannerQuery query) {
    // 설정 행은 V31 시드가 넣고 CHECK(id = 1)이 하나로 묶는다 — 없으면 배포가 깨진 것이라 숨기지 않는다.
    boolean spotlightOn =
        configRepository
            .findById(MainBannerConfig.ID)
            .orElseThrow(() -> new IllegalStateException("main_banner_config 행이 없다"))
            .isSpotlightOn();
    List<MainBannerItemResult> items =
        bannerRepository
            .findLiveInSlot(query.lang().code(), query.device(), clock.instant())
            .stream()
            .map(banner -> toResult(banner, query))
            .toList();
    return new MainBannerResult(spotlightOn, items);
  }

  private MainBannerItemResult toResult(MainBanner banner, MainBannerQuery query) {
    if (banner.getKind() == MainBannerKind.COWATCH_TOP) {
      return new MainBannerItemResult(
          banner.getId(), banner.getKind().name(), null, null, null, null, null);
    }
    String imageKey =
        MOBILE.equals(query.device())
            ? banner.getImageMobileAssetKey()
            : banner.getImagePcAssetKey();
    boolean korean = query.lang() == Language.KO;
    return new MainBannerItemResult(
        banner.getId(),
        banner.getKind().name(),
        assetUrlFactory.absoluteUrl(imageKey),
        banner.getLinkUrl(),
        korean ? banner.getTitleKo() : banner.getTitleEn(),
        korean ? banner.getDescriptionKo() : banner.getDescriptionEn(),
        korean ? banner.getCtaLabelKo() : banner.getCtaLabelEn());
  }
}
