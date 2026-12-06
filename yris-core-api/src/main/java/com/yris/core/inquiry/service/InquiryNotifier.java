package com.yris.core.inquiry.service;

import com.yris.core.inquiry.repository.InquiryCategoryQueryRepository;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * 접수 알림 — 커밋된 접수만, 응답과 별개로 보낸다.
 *
 * <p>커밋 뒤에 받는 이유는 되돌려진 접수의 알림을 막기 위해서다. 별도 스레드로 보내는 이유는 접수 응답이 Slack 왕복을 기다리지 않게 하기 위해서다 — 알림은 접수의
 * 성립 조건이 아니다.
 *
 * <p>실패는 <b>즉시 한 번</b> 다시 시도하고 그래도 안 되면 로그로 끝낸다. 재발송 큐를 두지 않는 것은 놓친 알림의 대안이 어드민 목록이기 때문이다 — 문의는 이미
 * 저장돼 있고 화면에서 보인다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InquiryNotifier {

  /** 실패 로그의 이름 — 관측 도구가 이 문자열로 찾는다. */
  private static final String FAILURE_EVENT = "inquiry.notify.failed";

  private static final String LANG_KO = "ko";

  private final WebClient webClient;
  private final InquiryProperties properties;
  private final InquiryCategoryQueryRepository categoryQueryRepository;

  @Async("inquiryNotificationExecutor")
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
  public void onInquirySubmitted(InquirySubmittedEvent event) {
    Optional<String> webhookUrl = properties.slack().webhookFor(event.categorySlug());
    if (webhookUrl.isEmpty()) {
      log.warn(
          "문의 알림 웹훅이 설정돼 있지 않아 발송을 건너뛴다 — inquiryId={}, category={}",
          event.inquiryId(),
          event.categorySlug());
      return;
    }

    Map<String, Object> payload =
        SlackMessage.of(event, categoryLabel(event.categorySlug()), adminInquiryUrl(event));
    try {
      send(webhookUrl.get(), payload);
    } catch (RuntimeException first) {
      try {
        send(webhookUrl.get(), payload);
      } catch (RuntimeException second) {
        log.error(
            "{} — inquiryId={}, category={}, attempts=2, error={}",
            FAILURE_EVENT,
            event.inquiryId(),
            event.categorySlug(),
            second.getClass().getSimpleName(),
            second);
      }
    }
  }

  private void send(String webhookUrl, Map<String, Object> payload) {
    webClient.post().uri(webhookUrl).bodyValue(payload).retrieve().toBodilessEntity().block();
  }

  /** 알림은 한국어로 읽는 사람 몫이라 라벨도 한국어다. 카테고리가 사라졌으면 slug 로 대신한다. */
  private String categoryLabel(String categorySlug) {
    return categoryQueryRepository.findLabel(categorySlug, LANG_KO).orElse(categorySlug);
  }

  private String adminInquiryUrl(InquirySubmittedEvent event) {
    return "%s/inquiries/%d".formatted(properties.adminWebBaseUrl(), event.inquiryId());
  }
}
