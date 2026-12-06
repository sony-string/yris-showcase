package com.yris.core.notify.repository;

import com.yris.core.notify.entity.NotifySubscription;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 알림 신청 저장. 조회 메서드를 두지 않는다 — 1차에 읽기 경로가 없다(발송은 수동·ARCH §4.4).
 *
 * <p>upsert가 네이티브인 이유: {@code ON CONFLICT}는 JPQL에 없다. 엔티티 영속화 + 사전 존재 확인으로 바꾸면 확인과 삽입 사이가 원자적이지 않아
 * 동시 재전송이 제약 위반 예외로 터진다 — 제약을 중재자로 쓰는 단일 문장이 경합 자체를 DB에 흡수시킨다(ARCH §8 — 별도 동시성 제어 불요의 근거).
 */
public interface NotifySubscriptionRepository extends Repository<NotifySubscription, Long> {

  /**
   * 신청 한 건을 멱등 저장한다 — 중복이면 아무것도 하지 않고 최초 {@code created_at}을 보존한다.
   *
   * <p>{@code created_at}을 문장에 싣지 않는다 — 원천이 DB {@code DEFAULT now()}다(장부 SD-11).
   *
   * @param email 정규화를 이미 거친 값이어야 한다. 원문을 넣으면 같은 이메일의 표기 변형이 서로 다른 행이 되어 dedup이 무너진다.
   */
  @Modifying
  @Query(
      value =
          """
          INSERT INTO notify_subscription (purpose, email)
          VALUES (:purpose, :email)
          ON CONFLICT (purpose, email) DO NOTHING
          """,
      nativeQuery = true)
  void upsert(@Param("purpose") String purpose, @Param("email") String email);
}
