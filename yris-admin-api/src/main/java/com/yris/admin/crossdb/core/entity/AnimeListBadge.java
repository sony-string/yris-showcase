package com.yris.admin.crossdb.core.entity;

import java.util.Arrays;
import java.util.Optional;

/**
 * 작품 목록 강조 — 사용자 사이트 작품 목록 맨 앞에 세우고 배지를 붙인다. 강조 없음은 {@code null}이다.
 *
 * <p>상수 이름이 아니라 {@link #code()}가 저장·전송되는 값이다. 계약값 {@code new}가 Java 예약어라 {@link
 * AnimePublishStatus}처럼 소문자 상수로 둘 수 없고, 매핑은 {@link AnimeListBadgeConverter}가 진다({@link
 * InquiryStatus}와 같은 방식).
 *
 * <p>값 도메인은 어드민이 쓰고 core-api가 읽는 크로스 DB 계약이다. 소유 레포 DDL의 {@code CHECK}가 같은 두 값만 받는다.
 */
public enum AnimeListBadge {
  /** 새로 추가된 작품. */
  NEW("new"),

  /** 가이드가 업데이트된 작품. */
  UPDATE("update");

  private final String code;

  AnimeListBadge(String code) {
    this.code = code;
  }

  public String code() {
    return code;
  }

  /** 계약값을 열거로 되돌린다 — 어휘 밖이면 빈 값이다. 대소문자를 접지 않는다. 거절의 종류는 부르는 쪽이 정한다. */
  public static Optional<AnimeListBadge> tryFrom(String code) {
    return Arrays.stream(values()).filter(badge -> badge.code.equals(code)).findFirst();
  }
}
