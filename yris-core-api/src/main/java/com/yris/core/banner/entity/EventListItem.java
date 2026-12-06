package com.yris.core.banner.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 이벤트 목록({@code /event}) 카드 한 장 — 메인 공지 배너 하나를 골라 둔 자리(core-web #179). 쓰기는 어드민이 하고 이 앱은 읽기만 한다.
 *
 * <p>사진·링크·문구는 배너 것을 그대로 쓰고, 이 행은 순서와 NEW 표시만 갖는다. 배너를 지우면 이 행도 DB가 함께 지운다(V35 {@code ON DELETE
 * CASCADE}).
 */
@Entity
@Getter
@Table(name = "event_list_item")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EventListItem {

  /** 배너 id가 곧 이 행의 키다 — 한 배너는 목록에 한 번만 든다. */
  @Id private Long bannerId;

  @MapsId
  @OneToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "banner_id")
  private MainBanner banner;

  /** 목록 순서 — 1부터. 번호에 구멍이 있을 수 있어 정렬에만 쓴다. */
  private int position;

  /** 카드 NEW 배지 — 어드민이 카드마다 켜고 끈다(날짜 기준 없음). */
  @Column(name = "is_new")
  private boolean isNew;
}
