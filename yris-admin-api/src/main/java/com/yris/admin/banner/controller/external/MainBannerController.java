package com.yris.admin.banner.controller.external;

import com.yris.admin.banner.dto.api.external.request.MainBannerRequest;
import com.yris.admin.banner.dto.api.external.request.MainBannerSlotRequest;
import com.yris.admin.banner.dto.api.external.request.MainBannerSpotlightRequest;
import com.yris.admin.banner.dto.api.external.response.MainBannerImageResponse;
import com.yris.admin.banner.dto.api.external.response.MainBannerResponse;
import com.yris.admin.banner.dto.api.external.response.MainBannerSlotEntryResponse;
import com.yris.admin.banner.dto.api.external.response.MainBannerSpotlightResponse;
import com.yris.admin.banner.dto.interdomain.command.ChangeMainBannerSpotlightCommand;
import com.yris.admin.banner.dto.interdomain.command.DeleteMainBannerCommand;
import com.yris.admin.banner.dto.interdomain.command.ReplaceMainBannerSlotCommand;
import com.yris.admin.banner.dto.interdomain.command.SaveMainBannerCommand;
import com.yris.admin.banner.dto.interdomain.command.UploadMainBannerImageCommand;
import com.yris.admin.banner.dto.interdomain.result.MainBannerImageResult;
import com.yris.admin.banner.dto.interdomain.result.MainBannerResult;
import com.yris.admin.banner.dto.interdomain.result.MainBannerSlotEntryResult;
import com.yris.admin.banner.service.MainBannerService;
import com.yris.admin.common.security.AuthenticatedAdmin;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 메인 공지 배너 — 사진 올리기 · 배너 CRUD · 칸 순서 · 같이보기 섹션 스위치(SPEC-FDH-391 §4). 인증은 다른 어드민 API와 같은 로그인 세션이다.
 */
@RestController
@RequiredArgsConstructor
public class MainBannerController {

  private final MainBannerService mainBannerService;

  /**
   * 사진 올리기 — 파일 파트를 {@code required = false}로 받는다. 필수로 선언하면 부재가 Spring 예외로 {@code invalid-request}가
   * 되어 {@code missing-required-field}가 나가지 않는다(커버 선례).
   */
  @PostMapping(path = "/v1/main-banner-images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  public MainBannerImageResponse uploadImage(
      @RequestPart(name = "file", required = false) MultipartFile file) {
    MainBannerImageResult result =
        mainBannerService.uploadImage(new UploadMainBannerImageCommand(bytesOf(file)));
    return new MainBannerImageResponse(result.imageAssetKey(), result.imageUrl());
  }

  /** 목록 — 1위 방 먼저, 그다음 만든 순 최신부터. */
  @GetMapping("/v1/main-banners")
  public List<MainBannerResponse> list() {
    return mainBannerService.list().stream().map(MainBannerController::toBanner).toList();
  }

  @GetMapping("/v1/main-banners/{bannerId}")
  public MainBannerResponse get(@PathVariable long bannerId) {
    return toBanner(mainBannerService.get(bannerId));
  }

  @PostMapping("/v1/main-banners")
  @ResponseStatus(HttpStatus.CREATED)
  public MainBannerResponse create(
      @RequestBody MainBannerRequest request, @AuthenticatedAdmin String actorName) {
    return toBanner(mainBannerService.create(toCommand(null, request, actorName)));
  }

  /** 고치기 — 1위 방은 409 {@code banner-not-editable}. 응답은 고친 뒤 한 건이다. */
  @PutMapping("/v1/main-banners/{bannerId}")
  public MainBannerResponse update(
      @PathVariable long bannerId,
      @RequestBody MainBannerRequest request,
      @AuthenticatedAdmin String actorName) {
    return toBanner(mainBannerService.update(toCommand(bannerId, request, actorName)));
  }

  @DeleteMapping("/v1/main-banners/{bannerId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(@PathVariable long bannerId, @AuthenticatedAdmin String actorName) {
    mainBannerService.delete(new DeleteMainBannerCommand(bannerId, actorName));
  }

  /** 칸 하나의 순서 — 종료된 배너는 뺀다. */
  @GetMapping("/v1/main-banner-slots/{lang}/{device}")
  public List<MainBannerSlotEntryResponse> slot(
      @PathVariable String lang, @PathVariable String device) {
    return toEntries(mainBannerService.slot(lang, device));
  }

  /** 칸 순서 통째 교체 — 응답은 교체 뒤 칸(조회와 같은 모양)이다. */
  @PutMapping("/v1/main-banner-slots/{lang}/{device}")
  public List<MainBannerSlotEntryResponse> replaceSlot(
      @PathVariable String lang,
      @PathVariable String device,
      @RequestBody MainBannerSlotRequest request,
      @AuthenticatedAdmin String actorName) {
    return toEntries(
        mainBannerService.replaceSlot(
            new ReplaceMainBannerSlotCommand(lang, device, request.bannerIds(), actorName)));
  }

  @GetMapping("/v1/core-settings/main-banner-spotlight")
  public MainBannerSpotlightResponse spotlight() {
    return new MainBannerSpotlightResponse(mainBannerService.spotlight().enabled());
  }

  /** 응답은 바꾼 뒤의 값이다. */
  @PutMapping("/v1/core-settings/main-banner-spotlight")
  public MainBannerSpotlightResponse changeSpotlight(
      @RequestBody MainBannerSpotlightRequest request, @AuthenticatedAdmin String actorName) {
    return new MainBannerSpotlightResponse(
        mainBannerService
            .changeSpotlight(new ChangeMainBannerSpotlightCommand(request.enabled(), actorName))
            .enabled());
  }

  private static SaveMainBannerCommand toCommand(
      Long bannerId, MainBannerRequest request, String actorName) {
    List<SaveMainBannerCommand.SlotInput> slots =
        request.addToSlots() == null
            ? null
            : request.addToSlots().stream()
                .map(
                    slot ->
                        slot == null
                            ? null
                            : new SaveMainBannerCommand.SlotInput(slot.lang(), slot.device()))
                .toList();
    MainBannerRequest.Text text = request.text();
    return new SaveMainBannerCommand(
        bannerId,
        request.pcImageAssetKey(),
        request.mobileImageAssetKey(),
        request.linkUrl(),
        text == null ? null : new SaveMainBannerCommand.Text(toCopy(text.ko()), toCopy(text.en())),
        request.startsAt(),
        request.endsAt(),
        slots,
        actorName);
  }

  private static List<MainBannerSlotEntryResponse> toEntries(
      List<MainBannerSlotEntryResult> entries) {
    return entries.stream()
        .map(entry -> new MainBannerSlotEntryResponse(entry.position(), toBanner(entry.banner())))
        .toList();
  }

  private static MainBannerResponse toBanner(MainBannerResult banner) {
    return new MainBannerResponse(
        banner.id(),
        banner.kind(),
        banner.status(),
        banner.pcImageAssetKey(),
        banner.pcImageUrl(),
        banner.mobileImageAssetKey(),
        banner.mobileImageUrl(),
        banner.linkUrl(),
        new MainBannerResponse.Text(toCopy(banner.text().ko()), toCopy(banner.text().en())),
        banner.startsAt(),
        banner.endsAt(),
        banner.placements().stream()
            .map(p -> new MainBannerResponse.Placement(p.lang(), p.device(), p.position()))
            .toList());
  }

  private static SaveMainBannerCommand.Copy toCopy(MainBannerRequest.Copy copy) {
    return copy == null
        ? null
        : new SaveMainBannerCommand.Copy(copy.title(), copy.description(), copy.ctaLabel());
  }

  private static MainBannerResponse.Copy toCopy(MainBannerResult.Copy copy) {
    return new MainBannerResponse.Copy(copy.title(), copy.description(), copy.ctaLabel());
  }

  /** 파트가 없으면 null — «파일 없음» 판정은 service가 계약 슬러그로 낸다. */
  private static byte[] bytesOf(MultipartFile file) {
    if (file == null || file.isEmpty()) {
      return null;
    }
    try {
      return file.getBytes();
    } catch (IOException exception) {
      throw new UncheckedIOException("멀티파트 파일을 읽지 못했다", exception);
    }
  }
}
