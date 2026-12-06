package com.yris.admin.cowatchschedule.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@code yris_admin.cowatch_schedule_dispatch} — 같이보기 편성 한 칸의 실행 차지 행.
 *
 * <p><strong>쓰기는 엔티티 갱신이 아니라 조건부 INSERT·UPDATE({@code
 * CowatchScheduleDispatchRepository})다.</strong> 차지는 태스크끼리 경합하는 자리라 «넣었나·바꿨나»를 영향 행 수로 판정해야 한다 — 더티
 * 체킹은 읽은 뒤 다른 태스크가 바꾼 칸을 통째로 되써서 그 판정을 지운다. 그래서 생성자·변경 메서드가 없다.
 *
 * <p>{@code slotId}는 {@code yris_cowatch.schedule_slot.id}, {@code accountUid}는 {@code
 * yris_core.users.uid} 논리 참조다. 연관으로 두지 않는다 — 다른 DB 의 행이다.
 */
@Entity
@Table(name = "cowatch_schedule_dispatch")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CowatchScheduleDispatch {

  @Id
  @Column(name = "slot_id", nullable = false, updatable = false)
  private UUID slotId;

  /** 이 편성의 봇 — 처음 만들기 전·실패면 null, 되살리는 동안은 지울 옛 봇. */
  @Column(name = "bot_id")
  private UUID botId;

  /** 이 차지가 고른 시스템 계정 — 봇 만들기 응답을 잃었을 때 감독 목록에서 그 봇을 되찾는 열쇠. */
  @Column(name = "account_uid")
  private UUID accountUid;

  /** 봇을 만든 감독 부팅의 {@code instanceId} — 봇이 사라졌을 때 감독 재기동과 「누가 지움」을 가른다. */
  @Column(name = "instance_id")
  private String instanceId;

  /** 차지 횟수 — 처음 1, 다시 시도·되살리기마다 1씩 는다. 조건부 UPDATE 의 조건이다. */
  @Column(name = "attempt", nullable = false)
  private int attempt;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  /** 마지막 차지·기록 시각 — 막 차지한 행(진행 중)을 다른 태스크가 가로채지 않게 하는 기준. */
  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  /** 봇을 지워 계정을 돌려준 시각 — 채워지면 이 편성은 더 손대지 않는다. */
  @Column(name = "finished_at")
  private Instant finishedAt;
}
