package com.yris.admin.banner.service;

import com.yris.admin.banner.dto.interdomain.result.MainBannerResult;
import com.yris.admin.banner.service.MainBannerRequestValidator.Slot;
import com.yris.admin.common.asset.AssetUrlAssembler;
import com.yris.admin.crossdb.core.entity.MainBanner;
import com.yris.admin.crossdb.core.entity.MainBannerPlacement;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 배너 행 → 결과. 상태는 저장하지 않고 여기서 계산한다(SPEC-FDH-391 §2): 1위 방 = {@code ALWAYS} · {@code now < starts_at}
 * = 시작 예정 · {@code ends_at <= now} = 종료됨 · 그 밖 = 게시 중.
 */
@Component
@RequiredArgsConstructor
class MainBannerAssembler {

  static final String STATUS_ALWAYS = "ALWAYS";
  static final String STATUS_LIVE = "LIVE";
  static final String STATUS_SCHEDULED = "SCHEDULED";
  static final String STATUS_ENDED = "ENDED";

  private static final Comparator<MainBannerResult.Placement> SLOT_ORDER =
      Comparator.comparingInt(
          placement ->
              MainBannerRequestValidator.SLOTS.indexOf(
                  new Slot(placement.lang(), placement.device())));

  private final AssetUrlAssembler assetUrlAssembler;

  static String status(MainBanner banner, Instant now) {
    if (banner.isCowatchTop()) {
      return STATUS_ALWAYS;
    }
    if (now.isBefore(banner.getStartsAt())) {
      return STATUS_SCHEDULED;
    }
    if (banner.getEndsAt() != null && !banner.getEndsAt().isAfter(now)) {
      return STATUS_ENDED;
    }
    return STATUS_LIVE;
  }

  static boolean isEnded(MainBanner banner, Instant now) {
    return STATUS_ENDED.equals(status(banner, now));
  }

  private static MainBannerResult.Copy copy(MainBanner.Copy copy) {
    return new MainBannerResult.Copy(copy.title(), copy.description(), copy.ctaLabel());
  }

  /**
   * @param placements 이 배너가 든 배치 — 다른 배너의 배치가 섞여 있어도 이 배너 것만 집는다
   */
  MainBannerResult result(MainBanner banner, List<MainBannerPlacement> placements, Instant now) {
    return new MainBannerResult(
        banner.getId(),
        banner.getKind(),
        status(banner, now),
        banner.getPcImageAssetKey(),
        assetUrlAssembler.absoluteOrNull(banner.getPcImageAssetKey()),
        banner.getMobileImageAssetKey(),
        assetUrlAssembler.absoluteOrNull(banner.getMobileImageAssetKey()),
        banner.getLinkUrl(),
        new MainBannerResult.Text(copy(banner.koCopy()), copy(banner.enCopy())),
        banner.getStartsAt(),
        banner.getEndsAt(),
        placements.stream()
            .filter(placement -> placement.getBannerId().equals(banner.getId()))
            .map(
                placement ->
                    new MainBannerResult.Placement(
                        placement.getLang(), placement.getDevice(), placement.getPosition()))
            .sorted(SLOT_ORDER)
            .toList());
  }
}
