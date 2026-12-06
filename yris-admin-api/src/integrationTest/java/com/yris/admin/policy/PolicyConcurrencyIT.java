package com.yris.admin.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.willAnswer;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 동시 요청 — 부분 UNIQUE·충돌 무시 UPSERT·정책 행 잠금이 겹친 쓰기를 어떻게 가르는가(SPEC §4 케이스 11·12·27, NFR-2).
 *
 * <p>순서를 우연에 맡기지 않는다. 저장소 스파이가 두 요청을 {@link CyclicBarrier}로 같은 지점에 세운 뒤 함께 놓는다 — 그 지점이 검사 직후(11),
 * UPSERT 직전(12), 잠금 직전(27)이다.
 */
class PolicyConcurrencyIT extends PolicyIntegrationTest {

  private final ExecutorService threads = Executors.newFixedThreadPool(2);

  @AfterEach
  void stopThreads() {
    threads.shutdownNow();
  }

  @Test
  @DisplayName("케이스 11 — 같은 정책에 동시 새 버전 둘: 200 하나 + 409 policy-draft-exists 하나, 열린 작성본 1행")
  void concurrentCreateLeavesOneOpenDraft() throws Exception {
    privacyV1();
    CyclicBarrier bothChecked = new CyclicBarrier(2);
    // 두 요청이 「열린 작성본 없음」을 함께 본 뒤에 INSERT 로 간다 — 막는 것은 부분 UNIQUE 하나다.
    willAnswer(
            invocation -> {
              Object open = realAnswer(policyDraftRepository).answer(invocation);
              bothChecked.await(10, TimeUnit.SECONDS);
              return open;
            })
        .given(policyDraftRepository)
        .findOpen(anyLong());

    List<Reply> replies =
        both(() -> post(versionsPath(PRIVACY)), () -> post(versionsPath(PRIVACY)));

    assertThat(replies).extracting(Reply::status).containsExactlyInAnyOrder(200, 409);
    assertThat(replies)
        .filteredOn(reply -> reply.status() == 409)
        .singleElement()
        .extracting(Reply::type)
        .isEqualTo("policy-draft-exists");
    assertThat(draftRows()).hasSize(1);
    assertThat(auditCount("policy_draft.create")).isOne();
  }

  @Test
  @DisplayName("케이스 12 — 정책 행 없는 약관·처리방침에 동시 새 버전: 두 요청 200, 정책 행 slug 마다 1개")
  void concurrentPolicyRowCreation() throws Exception {
    CyclicBarrier bothUpserting = new CyclicBarrier(2);
    willAnswer(
            invocation -> {
              bothUpserting.await(10, TimeUnit.SECONDS);
              return realAnswer(policyRepository).answer(invocation);
            })
        .given(policyRepository)
        .insertIfAbsent(anyString(), any());

    List<Reply> replies = both(() -> post(versionsPath(TERMS)), () -> post(versionsPath(PRIVACY)));

    assertThat(replies).extracting(Reply::status).containsExactly(200, 200);
    assertThat(coreCount("policy")).isEqualTo(2);
    assertThat(policyId(TERMS)).isNotEqualTo(policyId(PRIVACY));
    assertThat(draftRows()).hasSize(2);
  }

  @Test
  @DisplayName("같은 슬러그에 동시 새 버전이 정책 행을 함께 만들어도 정책 행 1개, 200 하나 + 409 하나")
  void concurrentPolicyRowCreationOnSameSlug() throws Exception {
    CyclicBarrier bothUpserting = new CyclicBarrier(2);
    willAnswer(
            invocation -> {
              bothUpserting.await(10, TimeUnit.SECONDS);
              return realAnswer(policyRepository).answer(invocation);
            })
        .given(policyRepository)
        .insertIfAbsent(anyString(), any());

    List<Reply> replies = both(() -> post(versionsPath(TERMS)), () -> post(versionsPath(TERMS)));

    assertThat(replies).extracting(Reply::status).containsExactlyInAnyOrder(200, 409);
    assertThat(coreCount("policy")).isOne();
    assertThat(draftRows()).hasSize(1);
  }

  @Test
  @DisplayName(
      "케이스 27 — 같은 v2 에 두 어드민 동시 시행: 200 하나 + 409 policy-version-published 하나, core 버전 1행, PUBLISH 기록 1건")
  void concurrentPublishCreatesOneVersion() throws Exception {
    privacyDraftV2("제1조", "Article 1");
    CyclicBarrier bothLocking = new CyclicBarrier(2);
    willAnswer(
            invocation -> {
              bothLocking.await(10, TimeUnit.SECONDS);
              return realAnswer(policyRepository).answer(invocation);
            })
        .given(policyRepository)
        .findBySlugForUpdate(anyString());

    List<Reply> replies =
        both(
            () -> send("POST", publishPath(PRIVACY, 2), null, KYP),
            () -> send("POST", publishPath(PRIVACY, 2), null, LEE));

    assertThat(replies).extracting(Reply::status).containsExactlyInAnyOrder(200, 409);
    assertThat(replies)
        .filteredOn(reply -> reply.status() == 409)
        .singleElement()
        .extracting(Reply::type)
        .isEqualTo("policy-version-published");
    assertThat(coreVersionCount(PRIVACY)).isEqualTo(2);
    assertThat(coreCount("policy_document")).isEqualTo(4);
    assertThat(auditCount("policy_draft.publish")).isOne();
    assertThat(onlyDraftRow()).containsEntry("close_reason", "PUBLISHED");
  }

  /** 두 요청을 두 스레드에서 함께 보내고 시작 순서대로 응답을 모은다. */
  private List<Reply> both(Callable<Reply> first, Callable<Reply> second) throws Exception {
    List<Future<Reply>> futures = threads.invokeAll(List.of(first, second));
    List<Reply> replies = new ArrayList<>();
    for (Future<Reply> future : futures) {
      replies.add(future.get(30, TimeUnit.SECONDS));
    }
    return replies;
  }
}
