package com.yris.core.policy.service;

import static com.yris.core.policy.PolicyFixtures.PRIVACY_POLICY;
import static com.yris.core.policy.PolicyFixtures.TERMS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.core.common.Language;
import com.yris.core.policy.PolicyFixtures;
import com.yris.core.policy.dto.interdomain.command.SubmitConsentsCommand;
import com.yris.core.policy.dto.interdomain.command.SubmitConsentsCommand.SubmittedConsent;
import com.yris.core.policy.dto.interdomain.query.ConsentEvaluationQuery;
import com.yris.core.policy.dto.interdomain.query.PolicyDocumentQuery;
import com.yris.core.policy.dto.interdomain.result.ConsentEvaluationResult;
import com.yris.core.policy.dto.interdomain.result.ConsentEvaluationResult.PendingPolicy;
import com.yris.core.policy.dto.interdomain.result.PolicyDocumentResult;
import com.yris.core.policy.entity.Policy;
import com.yris.core.policy.entity.PolicyVersion;
import com.yris.core.policy.entity.UserPolicyConsent;
import com.yris.core.policy.exception.PolicyNotFoundException;
import com.yris.core.policy.repository.PolicyDocumentRepository;
import com.yris.core.policy.repository.PolicyVersionRepository;
import com.yris.core.policy.repository.UserPolicyConsentRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PolicyServiceTest {

  private static final Instant NOW = Instant.parse("2026-07-22T00:00:00Z");
  private static final Long USER_ID = 42L;

  @Mock private PolicyVersionRepository policyVersionRepository;
  @Mock private PolicyDocumentRepository policyDocumentRepository;
  @Mock private UserPolicyConsentRepository userPolicyConsentRepository;

  private PolicyService policyService;

  private Policy privacyPolicy;
  private Policy terms;
  private PolicyVersion privacyPolicyV2;
  private PolicyVersion termsV1;

  @BeforeEach
  void setUp() {
    // Reader는 실제 객체다 — 보관(@Cacheable)은 프록시 몫이라 여기선 꺼진 채 본문 조회만 그대로 탄다(SPEC-FDH-289-core-be §6).
    policyService =
        new PolicyService(
            policyVersionRepository,
            new PolicyDocumentReader(policyDocumentRepository),
            userPolicyConsentRepository,
            Clock.fixed(NOW, ZoneOffset.UTC));

    privacyPolicy = PolicyFixtures.policyWithId(1L, PRIVACY_POLICY);
    terms = PolicyFixtures.policyWithId(2L, TERMS);
    privacyPolicyV2 = PolicyFixtures.versionWithId(20L, privacyPolicy, 2, NOW.minusSeconds(600));
    termsV1 = PolicyFixtures.versionWithId(10L, terms, 1, NOW.minusSeconds(600));
  }

  @Nested
  @DisplayName("동의 버전 판정")
  class EvaluateConsent {

    @Test
    @DisplayName("모든 필수 정책의 최신 버전에 동의했으면 미달이 없다")
    void allLatestAgreed() {
      givenRequiredVersions(privacyPolicyV2, termsV1);
      givenConsentHistory(consentOf(privacyPolicyV2), consentOf(termsV1));

      ConsentEvaluationResult result =
          policyService.evaluateConsent(new ConsentEvaluationQuery(USER_ID));

      assertThat(result.pendingPolicies()).isEmpty();
      assertThat(result.isSatisfied()).isTrue();
    }

    @Test
    @DisplayName("개정된 정책만 미달 목록에 담는다")
    void onlyRevisedPolicyIsPending() {
      givenRequiredVersions(privacyPolicyV2, termsV1);
      // 처리방침은 v1까지만 동의한 상태 — v2가 새로 발행됐다
      PolicyVersion privacyPolicyV1 =
          PolicyFixtures.versionWithId(19L, privacyPolicy, 1, NOW.minusSeconds(9_000));
      givenConsentHistory(consentOf(privacyPolicyV1), consentOf(termsV1));

      ConsentEvaluationResult result =
          policyService.evaluateConsent(new ConsentEvaluationQuery(USER_ID));

      assertThat(result.pendingPolicies()).containsExactly(new PendingPolicy(PRIVACY_POLICY, 2));
    }

    @Test
    @DisplayName("동의 이력이 없으면 필수 정책 전부가 미달이다")
    void noHistoryMeansAllPending() {
      givenRequiredVersions(privacyPolicyV2, termsV1);
      givenConsentHistory();

      ConsentEvaluationResult result =
          policyService.evaluateConsent(new ConsentEvaluationQuery(USER_ID));

      assertThat(result.pendingPolicies())
          .containsExactly(new PendingPolicy(PRIVACY_POLICY, 2), new PendingPolicy(TERMS, 1));
    }
  }

  @Nested
  @DisplayName("동의 제출")
  class SubmitConsents {

    @Test
    @DisplayName("제출 시점 최신 버전을 전부 담으면 미달 없이 이력을 기록한다")
    void recordsHistoryWhenSubmissionCoversLatest() {
      givenRequiredVersions(privacyPolicyV2, termsV1);
      givenConsentHistory();

      ConsentEvaluationResult result =
          policyService.submitConsents(
              new SubmitConsentsCommand(
                  USER_ID,
                  List.of(
                      new SubmittedConsent(PRIVACY_POLICY, 2), new SubmittedConsent(TERMS, 1))));

      assertThat(result.isSatisfied()).isTrue();
      verify(userPolicyConsentRepository).saveAll(any());
    }

    @Test
    @DisplayName("제출 버전이 제출 시점 최신과 다르면 아무것도 기록하지 않는다")
    void recordsNothingWhenSubmittedVersionIsStale() {
      // 티켓 발급 후 처리방침이 v2로 개정됐는데 사용자는 v1로 제출했다
      givenRequiredVersions(privacyPolicyV2, termsV1);
      givenConsentHistory();

      ConsentEvaluationResult result =
          policyService.submitConsents(
              new SubmitConsentsCommand(
                  USER_ID,
                  List.of(
                      new SubmittedConsent(PRIVACY_POLICY, 1), new SubmittedConsent(TERMS, 1))));

      assertThat(result.pendingPolicies()).containsExactly(new PendingPolicy(PRIVACY_POLICY, 2));
      verify(userPolicyConsentRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("일부 정책이 빠지면 그 정책을 미달로 내고 기록하지 않는다")
    void recordsNothingWhenSubmissionIsIncomplete() {
      givenRequiredVersions(privacyPolicyV2, termsV1);
      givenConsentHistory();

      ConsentEvaluationResult result =
          policyService.submitConsents(
              new SubmitConsentsCommand(USER_ID, List.of(new SubmittedConsent(PRIVACY_POLICY, 2))));

      assertThat(result.pendingPolicies()).containsExactly(new PendingPolicy(TERMS, 1));
      verify(userPolicyConsentRepository, never()).saveAll(any());
    }
  }

  /** SPEC-FDH-289-core-be 케이스 13 — Reader를 실제 객체로 바꾼 뒤에도 기존 3건이 그대로 통과한다. */
  @Nested
  @DisplayName("정책 본문 조회")
  class FindLatestDocument {

    @Test
    @DisplayName("최신 발행 버전의 본문·버전·발행일을 준다")
    void returnsLatestPublishedDocument() {
      given(policyVersionRepository.findLatestPublishedBySlug(PRIVACY_POLICY, NOW))
          .willReturn(Optional.of(privacyPolicyV2));
      given(policyDocumentRepository.findByVersionAndLanguage(20L, Language.EN))
          .willReturn(
              Optional.of(PolicyFixtures.document(privacyPolicyV2, Language.EN, "Privacy Policy")));

      var result =
          policyService.findLatestDocument(new PolicyDocumentQuery(PRIVACY_POLICY, Language.EN));

      assertThat(result.slug()).isEqualTo(PRIVACY_POLICY);
      assertThat(result.version()).isEqualTo(2);
      assertThat(result.language()).isEqualTo(Language.EN);
      assertThat(result.body()).isEqualTo("Privacy Policy");
    }

    @Test
    @DisplayName("발행된 버전이 없으면 조회를 거부한다")
    void rejectsWhenNoPublishedVersion() {
      given(policyVersionRepository.findLatestPublishedBySlug("unknown", NOW))
          .willReturn(Optional.empty());

      assertThatThrownBy(
              () ->
                  policyService.findLatestDocument(new PolicyDocumentQuery("unknown", Language.KO)))
          .isInstanceOf(PolicyNotFoundException.class)
          .hasMessageContaining("unknown");
    }

    @Test
    @DisplayName("해당 언어 본문이 없으면 조회를 거부한다")
    void rejectsWhenLanguageBodyMissing() {
      given(policyVersionRepository.findLatestPublishedBySlug(PRIVACY_POLICY, NOW))
          .willReturn(Optional.of(privacyPolicyV2));
      given(policyDocumentRepository.findByVersionAndLanguage(20L, Language.EN))
          .willReturn(Optional.empty());

      assertThatThrownBy(
              () ->
                  policyService.findLatestDocument(
                      new PolicyDocumentQuery(PRIVACY_POLICY, Language.EN)))
          .isInstanceOf(PolicyNotFoundException.class)
          .hasMessageContaining("en");
    }
  }

  @Nested
  @DisplayName("정책 본문 조회 — 버전 판정")
  class FindLatestDocumentVersionJudgement {

    @Mock private PolicyDocumentReader policyDocumentReader;

    private PolicyService serviceWithMockReader;

    @BeforeEach
    void setUp() {
      serviceWithMockReader =
          new PolicyService(
              policyVersionRepository,
              policyDocumentReader,
              userPolicyConsentRepository,
              Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("케이스 10 — 버전은 호출마다 DB에서 정하고 그 버전으로 본문을 읽는다")
    void judgesVersionOnEveryCall() {
      PolicyVersion privacyPolicyV1 =
          PolicyFixtures.versionWithId(19L, privacyPolicy, 1, NOW.minusSeconds(9_000));
      PolicyDocumentResult v1Body =
          new PolicyDocumentResult(
              PRIVACY_POLICY, 1, privacyPolicyV1.getPublishedAt(), Language.KO, "v1 본문");
      PolicyDocumentResult v2Body =
          new PolicyDocumentResult(
              PRIVACY_POLICY, 2, privacyPolicyV2.getPublishedAt(), Language.KO, "v2 본문");
      // 두 호출 사이에 v2가 시행됐다
      given(policyVersionRepository.findLatestPublishedBySlug(PRIVACY_POLICY, NOW))
          .willReturn(Optional.of(privacyPolicyV1), Optional.of(privacyPolicyV2));
      given(policyDocumentReader.read(privacyPolicyV1, Language.KO)).willReturn(v1Body);
      given(policyDocumentReader.read(privacyPolicyV2, Language.KO)).willReturn(v2Body);

      PolicyDocumentQuery query = new PolicyDocumentQuery(PRIVACY_POLICY, Language.KO);
      PolicyDocumentResult first = serviceWithMockReader.findLatestDocument(query);
      PolicyDocumentResult second = serviceWithMockReader.findLatestDocument(query);

      verify(policyVersionRepository, times(2)).findLatestPublishedBySlug(PRIVACY_POLICY, NOW);
      verify(policyDocumentReader).read(privacyPolicyV1, Language.KO);
      verify(policyDocumentReader).read(privacyPolicyV2, Language.KO);
      assertThat(first).isEqualTo(v1Body);
      assertThat(second).isEqualTo(v2Body);
    }
  }

  private void givenRequiredVersions(PolicyVersion... versions) {
    given(policyVersionRepository.findLatestPublished(NOW)).willReturn(List.of(versions));
  }

  private void givenConsentHistory(UserPolicyConsent... consents) {
    given(userPolicyConsentRepository.findAllByUserId(USER_ID)).willReturn(List.of(consents));
  }

  private UserPolicyConsent consentOf(PolicyVersion version) {
    return PolicyFixtures.consent(USER_ID, version);
  }
}
