package com.yris.admin.crossdb.cowatch.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * {@code yris_cowatch.schedule_slot} — 같이보기 편성 한 칸(편성표 계약 v2 · cowatch-api V21).
 *
 * <p>표의 소유자는 cowatch-api다(D-37 5항). 어드민 GRANT 는 SELECT·INSERT 와 {@code cancelled_at}·{@code
 * updated_at} 두 칸 UPDATE 뿐이다. 그래서 이 매핑은 {@code @Immutable}로 두고 — 더티 체킹이 다른 칸 UPDATE 를 시도하면 권한 오류로만
 * 드러난다 — 운영 편성 넣기와 취소는 저장소의 네이티브 문장 둘({@code ScheduleSlotRepository#insertOperatorSlot}·{@code
 * cancelOperatorSlot})로만 한다. 편성끼리 시간이 겹치지 않는다(배제 제약)·30분 단위·길이 3시간·주 시작 값은 표가 지킨다.
 *
 * <p><strong>취소된 편성({@code cancelled_at} 있음)은 어디에도 없는 것으로 본다</strong> — 편성 실행·편성표 조회가 모두 거른다.
 *
 * <p>이어진 방({@code room_uid})은 편성표 조회의 {@code roomId}와 취소 판정에만 쓴다 — 어드민에 {@code room} 권한이 없어 그 방이 살아
 * 있는지 알 수 없다. 봇을 띄울지는 시각과 감독의 봇 상태로만 정한다.
 */
@Entity
@Immutable
@Table(name = "schedule_slot")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ScheduleSlot {

  @Id private UUID id;

  /** 시작 시각이 속한 주의 월 00:00 KST. */
  @Column(name = "week_start", nullable = false)
  private Instant weekStart;

  @Column(name = "starts_at", nullable = false)
  private Instant startsAt;

  /** 시작 + 범위 안 회차 러닝타임 합. */
  @Column(name = "ends_at", nullable = false)
  private Instant endsAt;

  @Column(name = "cowatch_title_id", nullable = false)
  private long cowatchTitleId;

  @Column(name = "start_cowatch_episode_id", nullable = false)
  private long startCowatchEpisodeId;

  @Column(name = "end_cowatch_episode_id", nullable = false)
  private long endCowatchEpisodeId;

  /** 편성한 회원 uid — null 이면 운영 편성. */
  @Column(name = "scheduled_by")
  private UUID scheduledBy;

  /** 마지막으로 이어진 방 — 없으면 null. */
  @Column(name = "room_uid")
  private UUID roomUid;

  /** 취소한 시각 — null 이면 살아 있는 편성. */
  @Column(name = "cancelled_at")
  private Instant cancelledAt;

  /** 방 OTT — 넣을 때만 정하고 바꾸지 않는다(V28, SPEC-FDH-409-admin §3.6). 옛 행은 DEFAULT {@code NETFLIX}. */
  @Enumerated(EnumType.STRING)
  @Column(name = "provider", nullable = false)
  private Provider provider;
}
