package com.yris.core.policy;

import com.yris.core.common.Language;
import com.yris.core.policy.entity.Policy;
import com.yris.core.policy.entity.PolicyDocument;
import com.yris.core.policy.entity.PolicyVersion;
import com.yris.core.policy.entity.UserPolicyConsent;
import java.time.Instant;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 정책 도메인 테스트 픽스처.
 *
 * <p>운영 데이터(정책 2행·버전·본문)는 SQL 수동 등록이라 Flyway에 없다(SPEC §5) — 테스트가 필요한 만큼 여기서 만든다.
 *
 * <p>식별자를 리플렉션으로 심는 것은 단위 테스트 전용이다: 엔티티에 setter를 두지 않는다는 규약(ArchUnit 룰 4)을 테스트 편의로 깨지 않기 위해서다. DB를
 * 쓰는 슬라이스·통합 테스트는 id를 심지 않고 저장이 채우게 둔다.
 */
public final class PolicyFixtures {

  public static final String PRIVACY_POLICY = "privacy-policy";
  public static final String TERMS = "terms";

  private static final Instant AGREED_AT = Instant.parse("2026-01-02T00:00:00Z");

  private PolicyFixtures() {}

  public static Policy policy(String slug) {
    return Policy.of(slug, Instant.parse("2026-01-01T00:00:00Z"));
  }

  public static Policy policyWithId(Long id, String slug) {
    return withId(policy(slug), id);
  }

  public static PolicyVersion version(Policy policy, int version, Instant publishedAt) {
    return PolicyVersion.of(policy, version, publishedAt);
  }

  public static PolicyVersion versionWithId(
      Long id, Policy policy, int version, Instant publishedAt) {
    return withId(version(policy, version, publishedAt), id);
  }

  public static PolicyDocument document(PolicyVersion version, Language language, String body) {
    return PolicyDocument.of(version, language, body, Instant.parse("2026-01-01T00:00:00Z"));
  }

  /** 동의 이력은 "누가 어떤 버전에 언제"만 담는다 — 표시 언어는 기록하지 않는다(ARCH §4 ⑦ · 2026-07-25 개정). */
  public static UserPolicyConsent consent(Long userId, PolicyVersion version) {
    return consent(userId, version, AGREED_AT);
  }

  /** 동의 시각을 지정한다 — append-only 검증(케이스 34)이 행을 시각으로 구분한다. */
  public static UserPolicyConsent consent(Long userId, PolicyVersion version, Instant agreedAt) {
    return UserPolicyConsent.record(userId, version, agreedAt);
  }

  private static <T> T withId(T entity, Long id) {
    ReflectionTestUtils.setField(entity, "id", id);
    return entity;
  }
}
