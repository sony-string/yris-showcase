package com.yris.admin.crossdb.core.entity;

/**
 * 작품 축의 게시 상태.
 *
 * <p><strong>상수 이름이 소문자인 것은 의도다.</strong> {@code @Enumerated(EnumType.STRING)}이 저장하는 값은 {@code
 * name()} 그대로이고, 이 컬럼의 값 도메인({@code opened}·{@code closed})은 <strong>어드민과 core-api가 함께 쓰는 크로스 DB
 * 계약</strong>이라 한쪽 사정으로 대문자화할 수 없다. 소유 레포({@code yris-core-api})의 같은 이름 enum도 같은 이유로 소문자다.
 *
 * <p>허용값 검증은 DB {@code CHECK}가 아니라 이 타입이 진다 — 매핑되지 않는 값은 조회 시점에 터진다.
 */
public enum AnimePublishStatus {
  /** 공개 — 서빙 대상이다. */
  opened,

  /** 비공개 — 등록 직후의 작품이 여기서 시작한다(ARCH-FDH-135 §4). */
  closed
}
