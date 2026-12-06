package com.yris.core.inquiry.service;

import com.yris.core.inquiry.entity.Inquiry;
import com.yris.core.inquiry.entity.VisitorEmail;
import com.yris.core.inquiry.repository.InquiryRepository;
import com.yris.core.inquiry.repository.VisitorEmailRepository;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 접수의 트랜잭션 단위 — 문의와 비회원 회신 이메일을 <b>한 트랜잭션</b>으로 만든다.
 *
 * <p>{@code InquirySubmissionService}에서 떼어 낸 것은 트랜잭션 경계를 좁게 두기 위해서다: 신고 회차 해석과 현재 이메일 행 조회는 접수 전에
 * 끝나야 하는데, 한 메서드에 합치면 그 조회들이 쓰기 트랜잭션 안으로 들어와 커넥션을 오래 잡는다.
 *
 * <p>사건 발행이 트랜잭션 <b>안</b>인 것도 의도다 — 커밋 뒤에 받는 리스너가 성립하려면 발행이 트랜잭션 안에서 일어나야 하고, 트랜잭션이 되돌려지면 사건도 함께
 * 사라져 「접수는 없었는데 알림만 간」 상태가 생기지 않는다.
 */
@Service
@RequiredArgsConstructor
public class InquiryRegistrationService {

  private final InquiryRepository inquiryRepository;
  private final VisitorEmailRepository visitorEmailRepository;
  private final ApplicationEventPublisher eventPublisher;
  private final Clock clock;

  /**
   * @param replyEmail 비회원 회신 주소. 회원 접수와 미입력 비회원 접수는 {@code null}
   * @param report 가이드 오류 신고의 알림 요약. 그 밖에는 {@code null}
   * @return 저장된 문의 id
   */
  @Transactional(transactionManager = "transactionManager")
  public Long record(Inquiry inquiry, String replyEmail, InquirySubmittedEvent.Report report) {
    Inquiry saved = inquiryRepository.save(inquiry);
    if (replyEmail != null) {
      visitorEmailRepository.save(VisitorEmail.of(saved, replyEmail));
    }
    eventPublisher.publishEvent(
        new InquirySubmittedEvent(
            saved.getId(),
            saved.getCategory().getSlug(),
            saved.getSubmitterType(),
            DisplayTitle.of(saved.getTitle(), saved.getRequestedAnimeTitle(), saved.getContent()),
            clock.instant(),
            report));
    return saved.getId();
  }
}
