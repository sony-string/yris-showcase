package com.yris.admin.banner.service;

import com.yris.admin.banner.dto.interdomain.command.SaveMainBannerCommand;
import com.yris.admin.banner.dto.interdomain.result.MainBannerResult;
import com.yris.admin.banner.dto.interdomain.result.MainBannerSlotEntryResult;
import com.yris.admin.banner.exception.MainBannerException;
import com.yris.admin.banner.service.MainBannerRequestValidator.Content;
import com.yris.admin.banner.service.MainBannerRequestValidator.Slot;
import com.yris.admin.crossdb.core.entity.MainBanner;
import com.yris.admin.crossdb.core.entity.MainBannerConfig;
import com.yris.admin.crossdb.core.entity.MainBannerPlacement;
import com.yris.admin.crossdb.core.repository.MainBannerPlacementRepository;
import com.yris.admin.crossdb.core.repository.MainBannerRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 메인 배너의 {@code yris_core} 쓰기 경계 — 크로스 DB 쓰기는 별도 빈이어야 프록시가 경계를 만든다.
 *
 * <p>고치기에서 빠진 사진 키(PC·모바일 각각)·시작 시각은 지금 값을 그대로 둔다. 문구는 고치기에서도 보낸 그대로 덮는다. 고치기·지우기는 행을 찾은 뒤에 본문을
 * 검증한다 — 1위 방 배너는 본문과 상관없이 409, 없는 배너는 404가 먼저다. 감사 기록은 이 경계 밖(커밋 뒤)에서 상위 계층이 남긴다({@link
 * com.yris.admin.audit.service.AuditRecorder}).
 *
 * <p>같은 칸을 두 운영자가 동시에 저장하면 나중 저장이 이긴다 — 잠금을 두지 않는다(SPEC-FDH-391 §9).
 */
@Service
@RequiredArgsConstructor
@Transactional(transactionManager = "coreTransactionManager")
public class MainBannerRecordWriter {

  private final MainBannerRepository bannerRepository;
  private final MainBannerPlacementRepository placementRepository;
  private final MainBannerReader reader;
  private final MainBannerAssembler assembler;
  private final Clock clock;

  /** 고치기 전후. 감사 요지(바뀐 칸)를 만드는 재료다. */
  record UpdateOutcome(MainBannerResult before, MainBannerResult after) {}

  /** 칸 교체 전 순서와 교체 뒤 칸. */
  record ReplaceOutcome(List<Long> previousBannerIds, List<MainBannerSlotEntryResult> entries) {}

  /** 스위치 전후 값. */
  record SpotlightOutcome(boolean before, boolean after) {}

  public MainBannerResult create(SaveMainBannerCommand command) {
    Instant now = clock.instant();
    Content content = MainBannerRequestValidator.content(command, null, null, now);
    MainBanner banner =
        bannerRepository.saveAndFlush(
            MainBanner.image(
                content.pcImageAssetKey(),
                content.mobileImageAssetKey(),
                content.linkUrl(),
                content.ko(),
                content.en(),
                content.startsAt(),
                content.endsAt(),
                now));
    appendToSlots(banner.getId(), content.addToSlots(), List.of());
    return resultOf(banner, now);
  }

  public UpdateOutcome update(long bannerId, SaveMainBannerCommand command) {
    Instant now = clock.instant();
    MainBanner banner = requireEditable(bannerId);
    MainBannerResult before = resultOf(banner, now);
    Content content =
        MainBannerRequestValidator.content(
            command,
            banner.getPcImageAssetKey(),
            banner.getMobileImageAssetKey(),
            banner.getStartsAt());
    banner.edit(
        content.pcImageAssetKey(),
        content.mobileImageAssetKey(),
        content.linkUrl(),
        content.ko(),
        content.en(),
        content.startsAt(),
        content.endsAt(),
        now);
    appendToSlots(bannerId, content.addToSlots(), before.placements());
    return new UpdateOutcome(before, resultOf(banner, now));
  }

  /** 지운 배너의 마지막 모습을 돌려준다. 배치는 DB가 함께 지운다({@code ON DELETE CASCADE}). 사진 객체는 지우지 않는다. */
  public MainBannerResult delete(long bannerId) {
    MainBanner banner = requireEditable(bannerId);
    MainBannerResult last = resultOf(banner, clock.instant());
    bannerRepository.delete(banner);
    return last;
  }

  /** 칸 하나를 이 순서로 통째 교체한다 — 없는 배너·종료된 배너가 있으면 400이고 아무것도 바꾸지 않는다. */
  public ReplaceOutcome replaceSlot(String lang, String device, List<Long> rawBannerIds) {
    Slot slot = MainBannerRequestValidator.slot(lang, device);
    List<Long> bannerIds = MainBannerRequestValidator.bannerIds(rawBannerIds);
    Instant now = clock.instant();
    Map<Long, MainBanner> banners =
        bannerRepository.findAllById(bannerIds).stream()
            .collect(Collectors.toMap(MainBanner::getId, Function.identity()));
    for (Long bannerId : bannerIds) {
      MainBanner banner = banners.get(bannerId);
      if (banner == null) {
        throw MainBannerException.invalidRequest(
            "bannerIds", "holds an unknown banner: " + bannerId);
      }
      if (MainBannerAssembler.isEnded(banner, now)) {
        throw MainBannerException.invalidRequest("bannerIds", "holds an ended banner: " + bannerId);
      }
    }
    List<Long> previous =
        placementRepository
            .findByLangAndDeviceOrderByPositionAsc(slot.lang(), slot.device())
            .stream()
            .map(MainBannerPlacement::getBannerId)
            .toList();
    placementRepository.deleteSlot(slot.lang(), slot.device());
    List<MainBannerPlacement> placements = new ArrayList<>(bannerIds.size());
    for (int i = 0; i < bannerIds.size(); i++) {
      placements.add(MainBannerPlacement.at(slot.lang(), slot.device(), bannerIds.get(i), i + 1));
    }
    placementRepository.saveAllAndFlush(placements);
    return new ReplaceOutcome(previous, reader.slotEntries(slot, now));
  }

  public SpotlightOutcome changeSpotlight(boolean spotlightOn) {
    MainBannerConfig config = reader.config();
    boolean before = config.isSpotlightOn();
    if (before != spotlightOn) {
      config.changeSpotlightOn(spotlightOn, clock.instant());
    }
    return new SpotlightOutcome(before, spotlightOn);
  }

  private MainBanner requireEditable(long bannerId) {
    MainBanner banner =
        bannerRepository
            .findById(bannerId)
            .orElseThrow(() -> MainBannerException.notFound(bannerId));
    if (banner.isCowatchTop()) {
      throw MainBannerException.notEditable(bannerId);
    }
    return banner;
  }

  /** 아직 들지 않은 칸에만 맨 뒤({@code max(position) + 1})로 넣는다. */
  private void appendToSlots(
      long bannerId, List<Slot> slots, List<MainBannerResult.Placement> existing) {
    for (Slot slot : slots) {
      boolean alreadyPlaced =
          existing.stream()
              .anyMatch(
                  placement ->
                      placement.lang().equals(slot.lang())
                          && placement.device().equals(slot.device()));
      if (alreadyPlaced) {
        continue;
      }
      int position = placementRepository.maxPosition(slot.lang(), slot.device()) + 1;
      placementRepository.saveAndFlush(
          MainBannerPlacement.at(slot.lang(), slot.device(), bannerId, position));
    }
  }

  private MainBannerResult resultOf(MainBanner banner, Instant now) {
    return assembler.result(
        banner, placementRepository.findByBannerIdIn(List.of(banner.getId())), now);
  }
}
