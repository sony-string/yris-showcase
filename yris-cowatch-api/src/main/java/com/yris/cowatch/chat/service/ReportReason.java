package com.yris.cowatch.chat.service;

/** 신고 사유 코드 — 요청 본문·DB·로그가 같은 이름을 쓴다. 대소문자를 구분한다. */
public enum ReportReason {

  /** 욕설/분쟁. */
  ABUSE,

  /** 스포일러. */
  SPOILER,

  /** 광고. */
  ADVERTISING,

  /** 도배. */
  FLOOD,

  /** 기타 — 직접 입력 사유가 있어야 한다. */
  OTHER
}
