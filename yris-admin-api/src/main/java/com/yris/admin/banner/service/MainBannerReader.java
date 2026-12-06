package com.yris.admin.banner.service;

import com.yris.admin.banner.dto.interdomain.result.MainBannerResult;
import com.yris.admin.banner.dto.interdomain.result.MainBannerSlotEntryResult;
import com.yris.admin.banner.exception.MainBannerException;
import com.yris.admin.banner.service.MainBannerRequestValidator.Slot;
import com.yris.admin.crossdb.core.entity.MainBanner;
import com.yris.admin.crossdb.core.entity.MainBannerConfig;
import com.yris.admin.crossdb.core.entity.MainBannerPlacement;
import com.yris.admin.crossdb.core.repository.MainBannerConfigRepository;
import com.yris.admin.crossdb.core.repository.MainBannerPlacementRepository;
import com.yris.admin.crossdb.core.repository.MainBannerRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 메인 배너 조회 — 목록·한 건·칸·스위치({@code yris_core}). */
@Service
@RequiredArgsConstructor
@Transactional(transactionManager = "coreTransactionManager", readOnly = true)
public class MainBannerReader {

  /** 1위 방 먼저, 그다음 만든 순 최신부터(같으면 식별자 큰 것부터). */
  static final Comparator<MainBanner> LIST_ORDER =
      Comparator.comparing((MainBanner banner) -> !banner.isCowatchTop())
          .thenComparing(MainBanner::getCreatedAt, Comparator.reverseOrder())
          .thenComparing(MainBanner::getId, Comparator.reverseOrder());

  private final MainBannerRepository bannerRepository;
  private final MainBannerPlacementRepository placementRepository;
  private final MainBannerConfigRepository configRepository;
  private final MainBannerAssembler assembler;
  private final Clock clock;

  public List<MainBannerResult> list() {
    Instant now = clock.instant();
    List<MainBannerPlacement> placements = placementRepository.findAll();
    return bannerRepository.findAll().stream()
        .sorted(LIST_ORDER)
        .map(banner -> assembler.result(banner, placements, now))
        .toList();
  }

  public MainBannerResult get(long bannerId) {
    MainBanner banner =
        bannerRepository
            .findById(bannerId)
            .orElseThrow(() -> MainBannerException.notFound(bannerId));
    return assembler.result(
        banner, placementRepository.findByBannerIdIn(List.of(bannerId)), clock.instant());
  }

  /** 칸 하나의 순서 — 종료된 배너는 뺀다(시작 예정은 싣는다). */
  public List<MainBannerSlotEntryResult> slot(String lang, String device) {
    Slot slot = MainBannerRequestValidator.slot(lang, device);
    return slotEntries(slot, clock.instant());
  }

  public boolean spotlightOn() {
    return config().isSpotlightOn();
  }

  /** 쓰기 경계가 교체 뒤 칸을 같은 트랜잭션에서 읽을 때도 쓴다. */
  public List<MainBannerSlotEntryResult> slotEntries(Slot slot, Instant now) {
    List<MainBannerPlacement> slotPlacements =
        placementRepository.findByLangAndDeviceOrderByPositionAsc(slot.lang(), slot.device());
    List<Long> bannerIds = slotPlacements.stream().map(MainBannerPlacement::getBannerId).toList();
    Map<Long, MainBanner> banners =
        bannerRepository.findAllById(bannerIds).stream()
            .collect(Collectors.toMap(MainBanner::getId, Function.identity()));
    List<MainBannerPlacement> allPlacements = placementRepository.findByBannerIdIn(bannerIds);
    return slotPlacements.stream()
        .filter(
            placement -> !MainBannerAssembler.isEnded(banners.get(placement.getBannerId()), now))
        .map(
            placement ->
                new MainBannerSlotEntryResult(
                    placement.getPosition(),
                    assembler.result(banners.get(placement.getBannerId()), allPlacements, now)))
        .toList();
  }

  /** 행은 core-api 마이그레이션이 심는다 — 없으면 데이터가 깨진 것이라 시끄럽게 터뜨린다(500). */
  public MainBannerConfig config() {
    return configRepository
        .findById(MainBannerConfig.ROW_ID)
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "main_banner_config row %d is missing — the core-api migration seeds it"
                        .formatted(MainBannerConfig.ROW_ID)));
  }
}
