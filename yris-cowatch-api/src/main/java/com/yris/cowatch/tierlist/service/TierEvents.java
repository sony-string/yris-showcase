package com.yris.cowatch.tierlist.service;

import com.fasterxml.jackson.annotation.JsonProperty;

/** 티어표 토픽({@code /topic/tier-boards/{boardId}})에 나가는 이벤트 — {@code t}로 가른다. null 칸도 그대로 싣는다. */
final class TierEvents {

  private TierEvents() {}

  /**
   * 저장된 이동.
   *
   * @param key 저장한 정렬 키 — 미선정이면 null
   * @param by 옮긴 사람의 표시 이름 — 없으면 null
   */
  record Move(String t, long itemId, String tier, String key, long seq, String epoch, String by) {

    static Move of(long itemId, String tier, String key, long seq, String epoch, String by) {
      return new Move("move", itemId, tier, key, seq, epoch, by);
    }
  }

  /**
   * 드래그 표시 — 저장하지 않는다.
   *
   * @param itemId 끄는 작품 — 놓았거나 취소했으면 null
   * @param sid 연결마다 정한 8자리 16진수
   */
  record Drag(String t, Long itemId, String by, String sid) {

    static Drag of(Long itemId, String by, String sid) {
      return new Drag("drag", itemId, by, sid);
    }
  }

  /**
   * 채팅 한 줄 — 저장해 두지 않아 지금 구독 중인 사람만 받는다.
   *
   * @param id 메시지 ID — 신고할 때 쓴다
   * @param sender 보낸 사람을 가르는 값 — 재접속해도 같고 방문자 번호로 되돌릴 수 없다. 차단은 브라우저가 이 값으로 한다
   * @param by 보낸 사람의 표시 이름 — 없으면 null
   * @param nonce 보낸 쪽이 자기 글을 알아보는 값 — 없으면 null
   */
  record Chat(String t, String id, String sender, String by, String text, String nonce) {

    static Chat of(String id, String sender, String by, String text, String nonce) {
      return new Chat("chat", id, sender, by, text, nonce);
    }
  }

  /** 새 댓글·답글. */
  record Comment(String t, long id, Long parentId) {

    static Comment of(long id, Long parentId) {
      return new Comment("comment", id, parentId);
    }
  }

  /** 바뀐 제목. */
  record Title(String t, String title) {

    static Title of(String title) {
      return new Title("title", title);
    }
  }

  /** 바뀐 비공개·잠금. */
  record Settings(
      String t,
      @JsonProperty("isPrivate") boolean isPrivate,
      @JsonProperty("isLocked") boolean isLocked) {

    static Settings of(boolean isPrivate, boolean isLocked) {
      return new Settings("settings", isPrivate, isLocked);
    }
  }

  /** 보는 사람 수 — 각 서버가 자기 구독자에게만 보낸다. */
  record Viewers(String t, long count) {

    static Viewers of(long count) {
      return new Viewers("viewers", count);
    }
  }
}
