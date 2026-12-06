package com.yris.core.notify.service;

import com.yris.core.notify.dto.interdomain.command.NotifySignupCommand;
import com.yris.core.notify.repository.NotifySubscriptionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 알림 신청 저장 — 단일 upsert 1건이 트랜잭션의 전부다.
 *
 * <p>정규화는 DB와 무관한 순수 계산이라 트랜잭션 자원과 얽히지 않는다 — 메서드가 트랜잭션 경계 안이어도 Hibernate의 커넥션 지연 획득이 첫 JDBC 문장까지
 * 커넥션을 잡지 않으므로, 실제로 DB 자원 안에서 도는 것은 upsert 한 문장뿐이다(SPEC §5 — "DB 쓰기만 경계 안에서 완결").
 *
 * <p>동시 재전송 경합은 여기서 다루지 않는다 — {@code UNIQUE} 제약을 중재자로 쓰는 upsert가 DB에서 흡수한다(리포지토리 참조).
 */
@Service
@Transactional(transactionManager = "transactionManager")
public class NotifySignupService {

  private final NotifySubscriptionRepository repository;

  public NotifySignupService(NotifySubscriptionRepository repository) {
    this.repository = repository;
  }

  /** 신청 한 건을 멱등 저장한다. 반환값이 없다 — 신규·중복을 구분해 알려 주는 순간 응답 균일성(enumeration 차단)이 깨질 자리가 생긴다. */
  public void signup(NotifySignupCommand command) {
    repository.upsert(command.purpose(), EmailNormalizer.normalize(command.email()));
  }
}
