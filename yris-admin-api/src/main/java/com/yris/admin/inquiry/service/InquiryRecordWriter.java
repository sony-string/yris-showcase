package com.yris.admin.inquiry.service;

import com.yris.admin.crossdb.core.entity.Inquiry;
import com.yris.admin.crossdb.core.entity.InquiryStatus;
import com.yris.admin.crossdb.core.repository.InquiryRepository;
import com.yris.admin.inquiry.exception.InquiryException;
import java.time.Clock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 상태 전환의 쓰기 경계 — 잠근 행 위에서 판정하고 스탬프를 찍는다.
 *
 * <p>판정과 쓰기가 한 트랜잭션·한 잠금 안에 있는 것이 이 클래스의 존재 이유다. 읽고 나서 쓰면 그 사이에 다른 어드민이 같은 문의를 잡아, 담당자가 덮이거나 종결이 두
 * 번 찍힌다.
 *
 * <p>허용하는 전이는 셋뿐이다 — 접수→처리중, 처리중→종결(담당자 본인), 그리고 <b>같은 상태 재요청</b>(담당자 본인, 스탬프 불변)이다. 마지막 하나는 화면의
 * 재시도·중복 클릭을 성공으로 흡수하기 위한 것이라 새 상태가 아니다.
 *
 * <p>그 밖은 전부 409다. 「다른 어드민이 먼저 잡았다」와 「순서를 건너뛰었다」를 코드로 가르지 않는 것은 화면이 안내할 다음 행동이 같기 때문이다 — 최신 상태를 다시
 * 받아 보는 것.
 */
@Service
public class InquiryRecordWriter {

  private final InquiryRepository inquiryRepository;
  private final Clock clock;

  public InquiryRecordWriter(InquiryRepository inquiryRepository, Clock clock) {
    this.inquiryRepository = inquiryRepository;
    this.clock = clock;
  }

  /**
   * 전환 한 번.
   *
   * @param note 종결 메모. 종결이 아닌 전환에서는 이미 거절돼 여기 도달하지 않는다
   * @throws InquiryException 문의가 없으면 404, 허용되지 않는 전환이면 409(현재 상태·담당자 동봉)
   */
  @Transactional("coreTransactionManager")
  public void transition(long inquiryId, InquiryStatus requested, String note, String actorName) {
    Inquiry inquiry =
        inquiryRepository
            .findByIdForUpdate(inquiryId)
            .orElseThrow(
                () -> InquiryException.notFound("inquiry not found: %d".formatted(inquiryId)));

    InquiryStatus current = inquiry.getStatus();
    if (current == requested) {
      // 같은 상태 재요청은 담당자 본인일 때만 재시도로 본다 — 남이 보내면 「내가 잡았다」가 되어 버린다.
      if (!inquiry.isAssignedTo(actorName)) {
        throw conflict(inquiry);
      }
      return;
    }
    if (requested == InquiryStatus.IN_PROGRESS && current == InquiryStatus.RECEIVED) {
      inquiry.startProgress(actorName, clock.instant());
      return;
    }
    if (requested.isClosing()
        && current == InquiryStatus.IN_PROGRESS
        && inquiry.isAssignedTo(actorName)) {
      inquiry.close(requested, note, clock.instant());
      return;
    }
    throw conflict(inquiry);
  }

  private static InquiryException conflict(Inquiry inquiry) {
    return InquiryException.statusConflict(
        "inquiry %d is %s".formatted(inquiry.getId(), inquiry.getStatus().code()),
        inquiry.getStatus().code(),
        inquiry.getAssigneeAdminId());
  }
}
