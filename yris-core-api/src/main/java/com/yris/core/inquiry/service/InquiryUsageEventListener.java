package com.yris.core.inquiry.service;

import com.yris.core.common.observability.UsageEvent;
import com.yris.core.common.observability.UsageEventType;
import com.yris.core.common.observability.UsageEvents;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 문의 접수의 이용 사건 — 커밋된 접수만 남긴다.
 *
 * <p>알림({@link InquiryNotifier})과 달리 별도 스레드로 돌리지 않는다. 사건의 방문자 번호·로그인 여부는 지금 요청에서 읽는데, 다른 스레드에는 요청이
 * 없고, 알림 실행기는 큐가 차면 일을 버린다. 커밋 뒤 같은 요청 스레드에서 한 줄 쓰는 것이라 응답을 늦추지 않는다.
 *
 * <p>분류와 제출자 종류만 싣는다 — 제목·본문·이메일은 사건에 넣지 않는다.
 */
@Component
public class InquiryUsageEventListener {

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
  public void onInquirySubmitted(InquirySubmittedEvent event) {
    UsageEvents.record(
        UsageEvent.of(UsageEventType.INQUIRY_SUBMIT)
            .with("category_slug", event.categorySlug())
            .with("submitter_type", event.submitterType()));
  }
}
