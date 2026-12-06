package com.yris.core.inquiry.repository;

import com.yris.core.inquiry.entity.VisitorEmail;
import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface VisitorEmailRepository extends JpaRepository<VisitorEmail, Long> {

  /**
   * 보관 기간이 지난 회신 이메일을 지운다 — 파기 잡의 유일한 쓰기다.
   *
   * <p>행을 읽어 와 하나씩 지우지 않는다: 지운 뒤 세어야 할 것은 건수뿐이고, 대상 주소를 애플리케이션 메모리로 끌어올리면 그 값이 로그·힙 덤프에 남을 자리가 생긴다.
   *
   * @return 지운 행 수
   */
  @Modifying
  @Query("delete from VisitorEmail v where v.createdAt < :threshold")
  int deleteCreatedBefore(@Param("threshold") Instant threshold);
}
