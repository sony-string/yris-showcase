package com.yris.admin.cowatchbot.service.moderation;

/** 방 제목 판정기 사본을 운영과 같은 목록 파일로 세운다 — 목록 생성자가 이 패키지에만 열려 있다. */
public final class ModerationFixtures {

  private ModerationFixtures() {}

  public static ForbiddenWordList forbiddenWords() {
    return new ForbiddenWordList();
  }

  /** 금칙어 0개 목록 — 기동 실패 확인용(케이스 61). */
  public static ForbiddenWordList emptyForbiddenWords() {
    return new ForbiddenWordList(java.util.List.of());
  }

  public static RoomTitleModerator moderator() {
    return new RoomTitleModerator(new ForbiddenWordList(), new AllowList());
  }
}
