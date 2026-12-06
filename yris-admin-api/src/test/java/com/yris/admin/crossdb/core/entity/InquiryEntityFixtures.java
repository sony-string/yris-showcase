package com.yris.admin.crossdb.core.entity;

import java.time.Instant;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 처리 상태별 문의 행을 코드로 세운다 — 이 서버에는 문의를 만드는 프로덕션 경로가 없다(접수는 core-api 몫).
 *
 * <p>엔티티 패키지에 두는 것은 보호 생성자에 닿기 위해서다. 필드를 직접 채우므로 프로덕션 코드에 «문의를 만드는 법»이 생기지 않는다.
 */
public final class InquiryEntityFixtures {

  private InquiryEntityFixtures() {}

  /** 접수 상태 — 담당자도 스탬프도 없다. */
  public static Inquiry received(long id) {
    Inquiry inquiry = new Inquiry();
    ReflectionTestUtils.setField(inquiry, "id", id);
    ReflectionTestUtils.setField(inquiry, "status", InquiryStatus.RECEIVED);
    ReflectionTestUtils.setField(inquiry, "submitterType", "visitor");
    return inquiry;
  }

  /** 처리 중 — 담당자와 시작 시각이 찍혀 있다. */
  public static Inquiry inProgress(long id, String assigneeAdminId, Instant inProgressAt) {
    Inquiry inquiry = received(id);
    ReflectionTestUtils.setField(inquiry, "status", InquiryStatus.IN_PROGRESS);
    ReflectionTestUtils.setField(inquiry, "assigneeAdminId", assigneeAdminId);
    ReflectionTestUtils.setField(inquiry, "inProgressAt", inProgressAt);
    return inquiry;
  }

  /** 종결 — 더 이상 전이가 없는 상태다. */
  public static Inquiry closed(long id, String assigneeAdminId, Instant closedAt) {
    Inquiry inquiry = inProgress(id, assigneeAdminId, closedAt);
    ReflectionTestUtils.setField(inquiry, "status", InquiryStatus.COMPLETED);
    ReflectionTestUtils.setField(inquiry, "closedAt", closedAt);
    return inquiry;
  }
}
