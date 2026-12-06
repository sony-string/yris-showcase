package com.yris.cowatch.schedule.dto.interdomain.result;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.RoomAnime;
import java.time.Instant;
import java.util.UUID;

/**
 * 편성 한 칸 — 작품·회차 범위는 방 응답과 같은 꼴이다.
 *
 * @param slotId 편성 ID
 * @param startsAt 시작 시각
 * @param endsAt 끝 시각
 * @param anime 작품 — 작품이 지원 목록에서 빠졌으면 같이보기 ID만 남고 나머지는 null
 * @param episodeRange 회차 범위 — 작품이 지원 목록에서 빠졌으면 번호가 null
 * @param scheduledBy 편성한 회원. 운영 편성이면 null
 * @param status 조회 때 계산한 상태
 * @param roomId 이어진 방({@code r_} + 32자) — {@code OPEN}·{@code LIVE}일 때만, 그 밖엔 null
 * @param discordEventId 맞춰 둔 디스코드 서버 이벤트 ID. 없으면 null
 * @param provider 편성 OTT — 편성 행 값
 */
public record ScheduleSlotResult(
    UUID slotId,
    Instant startsAt,
    Instant endsAt,
    RoomAnime anime,
    EpisodeRange episodeRange,
    ScheduledBy scheduledBy,
    Status status,
    String roomId,
    String discordEventId,
    OttProvider provider) {

  /**
   * 편성 상태 — 표에 두지 않고 조회 때 시각과 이어진 방으로 계산한다.
   *
   * <p>끝 시각이 지났으면 방이 살아 있어도 {@code ENDED}다. 이어진 방이 끝났어도 {@code ENDED}이고, 봇이 같은 편성으로 다시 열면 다시 {@code
   * OPEN}·{@code LIVE}가 된다.
   */
  public enum Status {
    /** 이어진 방이 없고 끝 시각 전. */
    SCHEDULED,
    /** 이어진 방이 살아 있고 시작 시각 전. */
    OPEN,
    /** 이어진 방이 살아 있고 시작 시각이 지남. */
    LIVE,
    /** 끝 시각이 지났거나 이어진 방이 끝났음. */
    ENDED
  }

  /**
   * 편성한 회원 — 로비 방장 칸({@code RoomHost})과 같은 꼴.
   *
   * @param userId 회원 uid(AT {@code sub}) — 닉네임을 풀지 못해도 늘 값이 있다. 웹은 이 값이 내 uid면 취소 버튼을 보인다
   * @param nickname 닉네임. 풀지 못하면 null
   * @param nicknameCode {@code #} 없는 숫자 6자리. 풀지 못하면 null
   */
  public record ScheduledBy(UUID userId, String nickname, String nicknameCode) {}
}
