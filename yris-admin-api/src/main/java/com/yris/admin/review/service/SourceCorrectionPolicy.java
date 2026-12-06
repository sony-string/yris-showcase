package com.yris.admin.review.service;

import java.util.List;

/**
 * 카드 한 장에 근원 방식을 열 수 있는가 — 상세 응답의 가능 여부와 적재 판정이 같은 규칙을 쓴다.
 *
 * <p>언어는 보지 않는다. 번역 뷰의 카드도 원어 뷰와 같은 접기 키·사실 경로·회차를 싣고 있어, 한국어 화면에서 지적하고 영어 원문을 고쳐 넣을 수 있다(새 값이
 * 영어인지는 검증 표가 본다).
 *
 * <p>카드 삭제는 재개전 카드(접기 키에 접미가 붙은 카드)를 받지 않는다. 삭제 단위는 원 키 전량이라 같은 원 키의 다른 교전까지 지워진다 — 파이프라인 소화기도 같은
 * 이유로 거부하므로 적재 전에 같은 선을 긋는다.
 */
final class SourceCorrectionPolicy {

  /** 재개전 카드의 접미 구분자 — 파이프라인 접기 키 규약. */
  static final String REOPENED_KEY_SEPARATOR = "#";

  private SourceCorrectionPolicy() {}

  /**
   * 원천 사실 값 교정이 가능한가 — 접기 키 있음·고칠 필드 있음·회차별 사실 있음.
   *
   * <p>회차별 사실이 없으면 카드가 몇 회차 사실을 합친 것인지 알 수 없다. 합쳐진 카드 값을 최신 회차 사실 하나에 넣으면 다음 물질화에서 문장이 겹치고, 틀린 문단이
   * 앞 회차면 고쳐지지도 않으므로 출처가 붙기 전에는 열지 않는다.
   */
  static boolean sourceEditable(String foldKey, List<String> editableFields, boolean hasSources) {
    return hasFoldKey(foldKey) && !editableFields.isEmpty() && hasSources;
  }

  /** 카드 삭제가 가능한가 — 접기 키 있음·재개전 카드 아님. */
  static boolean removable(String foldKey) {
    return hasFoldKey(foldKey) && !foldKey.contains(REOPENED_KEY_SEPARATOR);
  }

  private static boolean hasFoldKey(String foldKey) {
    return foldKey != null && !foldKey.isBlank();
  }
}
