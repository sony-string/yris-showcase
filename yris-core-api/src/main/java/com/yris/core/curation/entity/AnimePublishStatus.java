package com.yris.core.curation.entity;

/**
 * 작품 축의 게시 상태. 섹션 축에는 대응물이 없다 — 그쪽 게시는 {@link CurationPublished} 행의 존재다.
 *
 * <p><strong>상수 이름이 소문자인 것은 의도다.</strong> {@code @Enumerated(EnumType.STRING)}이 저장하는 값은 {@code
 * name()} 그대로이고, 이 컬럼의 값 도메인({@code opened}·{@code closed})은 core-api가 아니라 <strong>어드민이 쓰는 크로스 DB
 * 계약</strong>이라 이쪽 사정으로 대문자화할 수 없다. 상수를 대문자로 두면 변환 계층이 하나 더 필요해지고, 그 계층은 컨벤션이 요구하는 것이 아니다.
 *
 * <p>허용값 검증은 DB {@code CHECK}가 아니라 이 타입이 진다 — 매핑되지 않는 값은 조회 시점에 터진다.
 */
public enum AnimePublishStatus {
  /** 공개 — 서빙 대상이다. */
  opened,

  /** 비공개 — 편성돼 있어도 카드로 나가지 않는다. */
  closed
}
