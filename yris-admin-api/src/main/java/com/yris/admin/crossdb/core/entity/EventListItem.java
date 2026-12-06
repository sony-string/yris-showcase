package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.domain.Persistable;

/**
 * {@code yris_core.event_list_item} — 사용자 웹 이벤트 목록({@code /event})의 카드 한 장(core-web #179). 표의 소유자는
 * core-api(V35)이고 어드민이 쓰기 주체다.
 *
 * <p>카드 한 장 = 메인 공지 배너의 사진 배너 하나({@link MainBanner}). 사진·링크·문구는 배너 것을 그대로 쓰고, 이 행은 목록 순서와 NEW 배지만
 * 갖는다. 사진 배너만 넣는다는 표 사이 검사는 쓰는 쪽(service)이 진다.
 *
 * <p><strong>삽입 전용으로 쓴다.</strong> 저장은 목록을 통째로 지우고 다시 넣고, 배너를 지우면 DB가 카드를 함께 지운다({@code ON DELETE
 * CASCADE}). {@link Persistable}로 늘 «새 행»이라 답해 save가 병합 판정용 SELECT를 던지지 않게 한다({@link
 * MainBannerPlacement}와 같은 이유). 그래서 NEW 배지 필드 이름을 {@code isNew}로 두지 않는다 — {@link #isNew()}와 겹친다.
 */
@Entity
@Table(name = "event_list_item")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EventListItem implements Persistable<Long> {

  @Id
  @Column(name = "banner_id")
  private Long bannerId;

  /** 목록 순서(1부터). 지운 배너 자리는 구멍으로 남고, 다음 저장 때 1부터 다시 매겨진다. */
  @Column(name = "position", nullable = false, updatable = false)
  private Integer position;

  /** 카드의 NEW 배지 — 하나라도 켜져 있으면 사용자 웹 헤더 「이벤트」 칸에 N이 붙는다. */
  @Column(name = "is_new", nullable = false, updatable = false)
  private boolean newBadge;

  /** 원천이 DB다(DEFAULT now()). */
  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;

  /** 원천이 DB다(DEFAULT now()) — 통째 교체라 넣은 시각과 같다. */
  @Column(name = "updated_at", insertable = false, updatable = false)
  private Instant updatedAt;

  public static EventListItem at(long bannerId, int position, boolean newBadge) {
    EventListItem item = new EventListItem();
    item.bannerId = bannerId;
    item.position = position;
    item.newBadge = newBadge;
    return item;
  }

  @Override
  public Long getId() {
    return bannerId;
  }

  @Override
  public boolean isNew() {
    return true;
  }
}
