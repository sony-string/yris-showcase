package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.domain.Persistable;

/**
 * {@code yris_core.main_banner_placement} — 칸(언어 × 기기)마다 배너 순서(FDH-391). 같은 배너가 여러 칸에 들 수 있다.
 *
 * <p><strong>삽입 전용으로 쓴다.</strong> 순서 저장은 칸을 통째로 지우고 다시 넣고, 배너를 지우면 DB가 배치를 함께 지운다({@code ON DELETE
 * CASCADE}). {@link Persistable}로 늘 «새 행»이라 답해 save가 병합 판정용 SELECT를 던지지 않게 한다({@link
 * CurationPublished}와 같은 이유).
 */
@Entity
@Table(name = "main_banner_placement")
@IdClass(MainBannerPlacementId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MainBannerPlacement implements Persistable<MainBannerPlacementId> {

  /** {@code ko}·{@code en}. */
  @Id
  @Column(name = "lang")
  private String lang;

  /** {@code pc}·{@code mobile}. */
  @Id
  @Column(name = "device")
  private String device;

  @Id
  @Column(name = "banner_id")
  private Long bannerId;

  /** 칸 안 순서(1부터). 지운 배너 자리는 구멍으로 남고, 다음 순서 저장 때 1부터 다시 매겨진다. */
  @Column(name = "position", nullable = false, updatable = false)
  private Integer position;

  public static MainBannerPlacement at(String lang, String device, long bannerId, int position) {
    MainBannerPlacement placement = new MainBannerPlacement();
    placement.lang = lang;
    placement.device = device;
    placement.bannerId = bannerId;
    placement.position = position;
    return placement;
  }

  @Override
  public MainBannerPlacementId getId() {
    return new MainBannerPlacementId(lang, device, bannerId);
  }

  @Override
  public boolean isNew() {
    return true;
  }
}
