package com.yris.admin.cowatch.service;

import com.yris.admin.crossdb.cowatch.entity.CowatchTitle;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * 같이보기 작품의 포스터 칸 — 목록용(16:9, 로비 카드·순위 썸네일)과 메인 배너용(5:2, 메인 큰 카드·캐러셀).
 *
 * <p>두 칸은 올리기·지우기 규칙(검사기·트랜잭션 밖 업로드·내용 해시 키·같은 바이트면 무변경·지우기는 키만)이 같고 칸·키 몸통·이력 어휘만 다르다. 규칙은 한 벌로 두고
 * 칸마다 다른 값만 여기 모은다. 비율대로 자르는 것은 어드민 화면이라 서버는 칸마다 비율·픽셀 크기를 보지 않는다.
 */
public enum CowatchPoster {
  COVER(
      "cover",
      "coverAssetKey",
      CowatchAuditActions.COVER_UPLOAD,
      CowatchAuditActions.COVER_DELETE,
      CowatchTitle::getCoverAssetKey,
      CowatchTitle::changeCover),
  BANNER(
      "banner",
      "bannerAssetKey",
      CowatchAuditActions.BANNER_UPLOAD,
      CowatchAuditActions.BANNER_DELETE,
      CowatchTitle::getBannerAssetKey,
      CowatchTitle::changeBanner);

  private final String keySegment;
  private final String detailField;
  private final String uploadAction;
  private final String deleteAction;
  private final Function<CowatchTitle, String> keyReader;
  private final BiConsumer<CowatchTitle, String> keyWriter;

  CowatchPoster(
      String keySegment,
      String detailField,
      String uploadAction,
      String deleteAction,
      Function<CowatchTitle, String> keyReader,
      BiConsumer<CowatchTitle, String> keyWriter) {
    this.keySegment = keySegment;
    this.detailField = detailField;
    this.uploadAction = uploadAction;
    this.deleteAction = deleteAction;
    this.keyReader = keyReader;
    this.keyWriter = keyWriter;
  }

  /** 키 몸통 {@code cowatch-cover/<작품 ID>/<칸>} — 저장소가 내용 해시 세그먼트를 붙인다. */
  String keyStem(long cowatchTitleId) {
    return "cowatch-cover/%d/%s".formatted(cowatchTitleId, keySegment);
  }

  /** 이력 {@code detail}에서 이 칸의 {@code {from, to}}를 싣는 이름. */
  String detailField() {
    return detailField;
  }

  String uploadAction() {
    return uploadAction;
  }

  String deleteAction() {
    return deleteAction;
  }

  String keyOf(CowatchTitle title) {
    return keyReader.apply(title);
  }

  void change(CowatchTitle title, String assetKey) {
    keyWriter.accept(title, assetKey);
  }
}
