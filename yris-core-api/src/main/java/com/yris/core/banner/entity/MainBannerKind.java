package com.yris.core.banner.entity;

/** 배너 종류 — 컬럼 값 그대로다(V31 {@code ck_main_banner_kind}). */
public enum MainBannerKind {
  /** 같이보기 1위 방. 내용은 웹이 같이보기 로비에서 채운다 — 서버는 자리만 내린다. */
  COWATCH_TOP,

  /** 사진 배너. 사진 키·링크가 필수다. */
  IMAGE
}
