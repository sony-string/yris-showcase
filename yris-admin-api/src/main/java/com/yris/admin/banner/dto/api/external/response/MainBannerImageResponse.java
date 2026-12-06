package com.yris.admin.banner.dto.api.external.response;

/** 사진 올리기 결과 — 키는 만들기·고치기 본문에, URL은 화면 미리보기에 쓴다. */
public record MainBannerImageResponse(String imageAssetKey, String imageUrl) {}
