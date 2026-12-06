package com.yris.core.inquiry.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import com.yris.core.inquiry.repository.InquiryCategoryQueryRepository;
import com.yris.core.testsupport.CapturedLogs;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/** 어느 채널로 보내는가 — slug 매핑, 기본 채널 폴백, 설정이 비었을 때의 건너뜀. */
@ExtendWith(MockitoExtension.class)
class InquiryNotifierTest {

  private static final InquirySubmittedEvent EVENT =
      new InquirySubmittedEvent(
          7L, "partnership", "visitor", "제휴 제안드립니다", Instant.parse("2026-09-14T03:03:00Z"), null);

  @Mock private InquiryCategoryQueryRepository categoryQueryRepository;

  private final List<URI> sentTo = new ArrayList<>();

  @Test
  @DisplayName("slug에 매핑된 웹훅이 있으면 그리로 보낸다")
  void sendsToMappedWebhook() {
    givenCategoryLabel();

    notifier(
            Map.of(
                "default",
                "https://hooks.example/default",
                "partnership",
                "https://hooks.example/partnership"))
        .onInquirySubmitted(EVENT);

    assertThat(sentTo)
        .extracting(URI::toString)
        .containsExactly("https://hooks.example/partnership");
  }

  @Test
  @DisplayName("slug 매핑이 없으면 기본 웹훅으로 보낸다")
  void fallsBackToDefaultWebhook() {
    givenCategoryLabel();

    notifier(Map.of("default", "https://hooks.example/default")).onInquirySubmitted(EVENT);

    assertThat(sentTo).extracting(URI::toString).containsExactly("https://hooks.example/default");
  }

  @Test
  @DisplayName("웹훅 설정이 모두 비어 있으면 보내지 않고 경고만 남긴다")
  void skipsWhenNoWebhookConfigured() {
    try (CapturedLogs logs = CapturedLogs.of(InquiryNotifier.class)) {
      notifier(Map.of("default", "", "partnership", "  ")).onInquirySubmitted(EVENT);

      assertThat(logs.warnings()).singleElement().asString().contains("inquiryId=7");
    }
    assertThat(sentTo).isEmpty();
  }

  private void givenCategoryLabel() {
    given(categoryQueryRepository.findLabel("partnership", "ko")).willReturn(Optional.of("제휴 문의"));
  }

  /** 보낸 곳만 기록하고 200을 돌려주는 WebClient — 실제 HTTP 없이 발송 대상을 본다. */
  private InquiryNotifier notifier(Map<String, String> webhookUrls) {
    WebClient webClient =
        WebClient.builder()
            .exchangeFunction(
                request -> {
                  sentTo.add(request.url());
                  return Mono.just(ClientResponse.create(HttpStatus.OK).build());
                })
            .build();
    InquiryProperties properties =
        new InquiryProperties(
            new InquiryProperties.Slack(webhookUrls),
            "https://admin.example",
            new InquiryProperties.Purge("0 0 4 * * *"));
    return new InquiryNotifier(webClient, properties, categoryQueryRepository);
  }
}
