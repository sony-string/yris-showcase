package com.yris.cowatch.common.id;

/**
 * 익명 번호 — 보관 기간이 지나 기록에서 사용자 번호를 끊을 때 그 칸에 넣는 값이다. 행은 방·신고 기록으로 남는다.
 *
 * <p>꼴은 {@code 00000000-0000-8000-vxxx-xxxxxxxxxxxx}다. 앞 64비트는 고정(버전 8)이고 뒤 64비트 중 RFC 변형 두 비트를 뺀
 * 62비트가 줄마다 무작위다. 앞부분이 고정이라 사람이 기록을 볼 때 익명 처리한 값인지 알아볼 수 있고, 회원·비회원 번호(UUID v7 — 앞 48비트가 시각, 버전
 * 7)와는 앞부분부터 달라 겹치지 않는다. 줄마다 다른 것은 (메시지, 신고한 사람) 같은 유일 제약에서 두 줄이 한 값으로 겹치지 않게 하려는 것이다.
 *
 * <p>값은 DB가 줄마다 만든다({@link #SQL_NEW}) — 한 문장으로 여러 줄을 바꾸면서 줄마다 다른 값을 넣어야 해서다. 본 코드에는 익명 번호를 판정하는 곳이
 * 없다 — 읽는 쪽이 생기면 위 꼴로 가린다.
 */
public final class AnonymizedIds {

  /**
   * 줄마다 새 익명 번호를 만드는 SQL 식 — 앞 19자를 고정하고 뒤 17자({@code xxxx-xxxxxxxxxxxx})를 {@code
   * gen_random_uuid()}(v4)에서 가져온다. v4의 넷째 묶음 첫 자리가 이미 RFC 변형(8·9·a·b)이라 변형 비트가 맞는다.
   */
  public static final String SQL_NEW =
      "('00000000-0000-8000-' || substr(gen_random_uuid()::text, 20))::uuid";

  private AnonymizedIds() {}
}
