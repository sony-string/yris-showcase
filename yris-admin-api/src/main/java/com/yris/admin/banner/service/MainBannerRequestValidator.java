package com.yris.admin.banner.service;

import com.yris.admin.banner.dto.interdomain.command.SaveMainBannerCommand;
import com.yris.admin.banner.exception.MainBannerException;
import com.yris.admin.crossdb.core.entity.MainBanner;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 메인 배너 요청의 선검증·정규화(SPEC-FDH-391 §4 검증). 어긋나면 400 {@code invalid-request}이고 {@code field}가 처음 어긴
 * 칸이다.
 *
 * <p>글자 수는 UTF-16 단위 — 화면의 글자 수 세기(JS {@code length})와 같은 잣대다. 선택 문구는 언어마다 따로 보고, 공백을 걷어 비면 {@code
 * null}로 저장한다.
 */
final class MainBannerRequestValidator {

  static final String IMAGE_KEY_PREFIX = "main-banner/";
  static final int LINK_URL_MAX_LENGTH = 2048;
  static final int TITLE_MAX_LENGTH = 40;
  static final int DESCRIPTION_MAX_LENGTH = 80;
  static final int CTA_LABEL_MAX_LENGTH = 20;

  /** 칸 순서 — 응답의 {@code placements}도 이 순서로 싣는다. */
  static final List<Slot> SLOTS =
      List.of(
          new Slot("ko", "pc"),
          new Slot("ko", "mobile"),
          new Slot("en", "pc"),
          new Slot("en", "mobile"));

  private static final Set<String> LANGS = Set.of("ko", "en");
  private static final Set<String> DEVICES = Set.of("pc", "mobile");

  private MainBannerRequestValidator() {}

  /** 칸 하나 — 검증을 마친 언어·기기. */
  record Slot(String lang, String device) {}

  /** 정규화가 끝난 사진 배너 내용. {@code startsAt}은 비었으면 저장 시각으로 채워져 있다. 문구는 언어마다 늘 객체가 있다. */
  record Content(
      String pcImageAssetKey,
      String mobileImageAssetKey,
      String linkUrl,
      MainBanner.Copy ko,
      MainBanner.Copy en,
      Instant startsAt,
      Instant endsAt,
      List<Slot> addToSlots) {}

  /**
   * @param currentPcImageAssetKey 본문에 PC 사진 키가 없을 때 쓸 값 — 만들기는 {@code null}(필수), 고치기는 지금 사진
   * @param currentMobileImageAssetKey 모바일 사진 키의 같은 대체값
   * @param currentStartsAt 본문에 시작이 없을 때 쓸 값 — 만들기는 지금(즉시 시작), 고치기는 지금 시작 시각
   */
  static Content content(
      SaveMainBannerCommand command,
      String currentPcImageAssetKey,
      String currentMobileImageAssetKey,
      Instant currentStartsAt) {
    Instant startsAt = command.startsAt() == null ? currentStartsAt : command.startsAt();
    if (command.endsAt() != null && !command.endsAt().isAfter(startsAt)) {
      throw MainBannerException.invalidRequest("endsAt", "must be after startsAt");
    }
    SaveMainBannerCommand.Text text = command.text();
    return new Content(
        imageAssetKey("pcImageAssetKey", command.pcImageAssetKey(), currentPcImageAssetKey),
        imageAssetKey(
            "mobileImageAssetKey", command.mobileImageAssetKey(), currentMobileImageAssetKey),
        linkUrl(command.linkUrl()),
        copy("text.ko", text == null ? null : text.ko()),
        copy("text.en", text == null ? null : text.en()),
        startsAt,
        command.endsAt(),
        addToSlots(command.addToSlots()));
  }

  /** 경로의 칸. */
  static Slot slot(String lang, String device) {
    return slot("lang", lang, "device", device);
  }

  /** 순서 교체 목록 — 형태(없음·비양수·중복)까지. 실존·종료 여부는 쓰기 경계가 본다. 빈 배열은 칸 비우기다. */
  static List<Long> bannerIds(List<Long> raw) {
    if (raw == null) {
      throw MainBannerException.invalidRequest("bannerIds", "is required (empty array clears)");
    }
    Set<Long> seen = new HashSet<>();
    for (Long bannerId : raw) {
      if (bannerId == null || bannerId <= 0) {
        throw MainBannerException.invalidRequest("bannerIds", "must be positive identifiers");
      }
      if (!seen.add(bannerId)) {
        throw MainBannerException.invalidRequest("bannerIds", "holds a duplicate: " + bannerId);
      }
    }
    return List.copyOf(raw);
  }

  /** 빠졌으면(고치기) 지금 사진을 그대로 둔다. 만들기에는 지금 사진이 없으므로 필수다. */
  private static String imageAssetKey(String field, String raw, String current) {
    if (raw == null && current != null) {
      return current;
    }
    String key = raw == null ? "" : raw.strip();
    if (!key.startsWith(IMAGE_KEY_PREFIX) || key.length() == IMAGE_KEY_PREFIX.length()) {
      throw MainBannerException.invalidRequest(
          field, "is required and must start with " + IMAGE_KEY_PREFIX);
    }
    return key;
  }

  /** {@code https://} 주소이거나 {@code /}로 시작하는 상대 경로. {@code //host}(스킴 생략 주소)는 상대 경로가 아니라 거절한다. */
  private static String linkUrl(String raw) {
    String url = raw == null ? "" : raw.strip();
    if (url.isEmpty()) {
      throw MainBannerException.invalidRequest("linkUrl", "is required");
    }
    if (url.length() > LINK_URL_MAX_LENGTH) {
      throw MainBannerException.invalidRequest(
          "linkUrl", "must be at most %d characters".formatted(LINK_URL_MAX_LENGTH));
    }
    boolean absolute = url.startsWith("https://") && url.length() > "https://".length();
    boolean relative = url.startsWith("/") && !url.startsWith("//");
    if (!absolute && !relative) {
      throw MainBannerException.invalidRequest(
          "linkUrl", "must start with https:// or be a path starting with /");
    }
    return url;
  }

  private static List<Slot> addToSlots(List<SaveMainBannerCommand.SlotInput> raw) {
    if (raw == null) {
      return List.of();
    }
    Set<Slot> slots = new LinkedHashSet<>();
    for (int i = 0; i < raw.size(); i++) {
      SaveMainBannerCommand.SlotInput input = raw.get(i);
      String prefix = "addToSlots[%d].".formatted(i);
      slots.add(
          slot(
              prefix + "lang",
              input == null ? null : input.lang(),
              prefix + "device",
              input == null ? null : input.device()));
    }
    return new ArrayList<>(slots);
  }

  private static Slot slot(String langField, String lang, String deviceField, String device) {
    if (lang == null || !LANGS.contains(lang)) {
      throw MainBannerException.invalidRequest(langField, "must be ko or en");
    }
    if (device == null || !DEVICES.contains(device)) {
      throw MainBannerException.invalidRequest(deviceField, "must be pc or mobile");
    }
    return new Slot(lang, device);
  }

  /** 한 언어의 문구 — 빠졌으면 세 칸 모두 없음. {@code field}는 {@code text.ko.title} 식이다. */
  private static MainBanner.Copy copy(String prefix, SaveMainBannerCommand.Copy raw) {
    if (raw == null) {
      return new MainBanner.Copy(null, null, null);
    }
    return new MainBanner.Copy(
        optionalText(prefix + ".title", raw.title(), TITLE_MAX_LENGTH),
        optionalText(prefix + ".description", raw.description(), DESCRIPTION_MAX_LENGTH),
        optionalText(prefix + ".ctaLabel", raw.ctaLabel(), CTA_LABEL_MAX_LENGTH));
  }

  private static String optionalText(String field, String raw, int maxLength) {
    if (raw == null) {
      return null;
    }
    String trimmed = raw.strip();
    if (trimmed.isEmpty()) {
      return null;
    }
    if (trimmed.length() > maxLength) {
      throw MainBannerException.invalidRequest(
          field, "must be at most %d characters".formatted(maxLength));
    }
    return trimmed;
  }
}
