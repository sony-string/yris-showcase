package com.yris.cowatch.schedule.dto.api.external.response;

import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.RoomAnime;
import java.time.Instant;
import java.util.UUID;

/**
 * 편성 한 칸 — 없는 값은 생략하지 않고 null로 싣는다. 작품·회차 범위는 방 응답과 같은 꼴, 시각은 UTC({@code Z}), 상태는 문자열이다.
 *
 * @param slotId 편성 ID
 * @param startsAt 시작 시각
 * @param endsAt 끝 시각
 * @param anime 작품
 * @param episodeRange 회차 범위
 * @param scheduledBy 편성한 회원. 운영 편성이면 null
 * @param status {@code SCHEDULED}·{@code OPEN}·{@code LIVE}·{@code ENDED}
 * @param roomId 이어진 방 — {@code OPEN}·{@code LIVE}일 때만, 그 밖엔 null
 * @param discordEventId 디스코드 서버 이벤트 ID — 웹의 알림 버튼이 이벤트 주소를 만든다. 없으면 null
 * @param provider 편성 OTT({@code NETFLIX}·{@code TVING}·{@code COUPANG_PLAY}) — 늘 값
 */
public record ScheduleSlotResponse(
    UUID slotId,
    Instant startsAt,
    Instant endsAt,
    RoomAnime anime,
    EpisodeRange episodeRange,
    ScheduledBy scheduledBy,
    String status,
    String roomId,
    String discordEventId,
    String provider) {

  /**
   * 편성한 회원 — 로비 방장 칸({@code host})과 같은 꼴.
   *
   * @param userId 회원 uid(AT {@code sub}) — 닉네임을 풀지 못해도 늘 값이 있다
   * @param nickname 닉네임. 풀지 못하면 null
   * @param nicknameCode {@code #} 없는 숫자 6자리. 풀지 못하면 null
   */
  public record ScheduledBy(UUID userId, String nickname, String nicknameCode) {}
}
