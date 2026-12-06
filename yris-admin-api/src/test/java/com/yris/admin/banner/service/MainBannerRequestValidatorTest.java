package com.yris.admin.banner.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.banner.dto.interdomain.command.SaveMainBannerCommand;
import com.yris.admin.banner.exception.MainBannerException;
import com.yris.admin.crossdb.core.entity.MainBanner;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 배너 본문 검증 — 사진 키 둘·링크·언어별 문구 길이·칸·순서 목록의 경계(SPEC-FDH-391 §4 검증). */
class MainBannerRequestValidatorTest {

  private static final Instant NOW = Instant.parse("2026-10-28T00:00:00Z");

  @Test
  @DisplayName("링크는 https:// 주소나 / 상대 경로만 받고, //host·http·빈 값은 거절한다")
  void linkUrl() {
    assertThat(content("https://x.com/yris").linkUrl()).isEqualTo("https://x.com/yris");
    assertThat(content(" /anime/1/guide ").linkUrl()).isEqualTo("/anime/1/guide");
    for (String bad : List.of("//evil.com", "http://x.com", "javascript:alert(1)", " ")) {
      assertThatThrownBy(() -> content(bad)).as(bad).isInstanceOf(MainBannerException.class);
    }
    assertThatThrownBy(() -> content("/" + "a".repeat(2048)))
        .isInstanceOf(MainBannerException.class);
  }

  @Test
  @DisplayName("문구는 언어마다 따로 본다 — 빈 문구는 null, 상한을 넘으면 그 언어 칸 이름으로 거절, 시작이 없으면 지금이다")
  void textAndStart() {
    MainBannerRequestValidator.Content content =
        MainBannerRequestValidator.content(
            command("/x", new SaveMainBannerCommand.Copy(" ", "a".repeat(80), "보러 가기"), null),
            null,
            null,
            NOW);
    assertThat(content.ko()).isEqualTo(new MainBanner.Copy(null, "a".repeat(80), "보러 가기"));
    assertThat(content.en()).isEqualTo(new MainBanner.Copy(null, null, null));
    assertThat(content.startsAt()).isEqualTo(NOW);

    SaveMainBannerCommand tooLong =
        command("/x", null, new SaveMainBannerCommand.Copy(null, "a".repeat(81), null));
    assertThatThrownBy(() -> MainBannerRequestValidator.content(tooLong, null, null, NOW))
        .isInstanceOf(MainBannerException.class)
        .hasMessage("text.en.description must be at most 80 characters");
    SaveMainBannerCommand koTitle =
        command("/x", new SaveMainBannerCommand.Copy("a".repeat(41), null, null), null);
    assertThatThrownBy(() -> MainBannerRequestValidator.content(koTitle, null, null, NOW))
        .hasMessage("text.ko.title must be at most 40 characters");
  }

  @Test
  @DisplayName("사진 키 둘은 만들기에서 각각 필수, 고치기에서 빠지면 지금 사진·지금 시작 시각을 그대로 둔다")
  void keyAndStartFallback() {
    SaveMainBannerCommand withoutKeys =
        new SaveMainBannerCommand(7L, null, null, "/x", null, null, null, null, "kyp");
    assertThatThrownBy(() -> MainBannerRequestValidator.content(withoutKeys, null, null, NOW))
        .hasMessage("pcImageAssetKey is required and must start with main-banner/");
    SaveMainBannerCommand withoutMobile =
        new SaveMainBannerCommand(
            null, "main-banner/1/image.a.img", "bad/key", "/x", null, null, null, null, "kyp");
    assertThatThrownBy(() -> MainBannerRequestValidator.content(withoutMobile, null, null, NOW))
        .hasMessage("mobileImageAssetKey is required and must start with main-banner/");

    Instant started = Instant.parse("2026-10-01T00:00:00Z");
    MainBannerRequestValidator.Content kept =
        MainBannerRequestValidator.content(
            withoutKeys, "main-banner/old/image.a.img", "main-banner/old/image.b.img", started);
    assertThat(kept.pcImageAssetKey()).isEqualTo("main-banner/old/image.a.img");
    assertThat(kept.mobileImageAssetKey()).isEqualTo("main-banner/old/image.b.img");
    assertThat(kept.startsAt()).isEqualTo(started);
  }

  @Test
  @DisplayName("칸은 ko|en × pc|mobile만, 순서 목록은 중복·비양수를 거절한다")
  void slotsAndBannerIds() {
    assertThat(MainBannerRequestValidator.slot("en", "mobile"))
        .isEqualTo(new MainBannerRequestValidator.Slot("en", "mobile"));
    assertThatThrownBy(() -> MainBannerRequestValidator.slot("ko", "tablet"))
        .hasMessage("device must be pc or mobile");
    assertThatThrownBy(
            () ->
                MainBannerRequestValidator.content(
                    command("/x", List.of(new SaveMainBannerCommand.SlotInput("jp", "pc"))),
                    null,
                    null,
                    NOW))
        .hasMessage("addToSlots[0].lang must be ko or en");
    assertThatThrownBy(() -> MainBannerRequestValidator.bannerIds(List.of(1L, 1L)))
        .isInstanceOf(MainBannerException.class);
    assertThatThrownBy(() -> MainBannerRequestValidator.bannerIds(null))
        .isInstanceOf(MainBannerException.class);
    assertThat(MainBannerRequestValidator.bannerIds(List.of())).isEmpty();
  }

  private static MainBannerRequestValidator.Content content(String linkUrl) {
    return MainBannerRequestValidator.content(command(linkUrl, List.of()), null, null, NOW);
  }

  private static SaveMainBannerCommand command(
      String linkUrl, SaveMainBannerCommand.Copy ko, SaveMainBannerCommand.Copy en) {
    return command(linkUrl, new SaveMainBannerCommand.Text(ko, en), null);
  }

  private static SaveMainBannerCommand command(
      String linkUrl, List<SaveMainBannerCommand.SlotInput> slots) {
    return command(linkUrl, null, slots);
  }

  private static SaveMainBannerCommand command(
      String linkUrl,
      SaveMainBannerCommand.Text text,
      List<SaveMainBannerCommand.SlotInput> slots) {
    return new SaveMainBannerCommand(
        null,
        "main-banner/1/image.0123456789abcdef.img",
        "main-banner/2/image.0123456789abcdef.img",
        linkUrl,
        text,
        null,
        null,
        slots,
        "kyp");
  }
}
