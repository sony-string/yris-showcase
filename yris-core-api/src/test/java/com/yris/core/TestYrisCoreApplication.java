package com.yris.core;

import java.util.Arrays;
import java.util.stream.Stream;
import org.springframework.boot.SpringApplication;

/**
 * 로컬 실행 진입점 — {@code ./gradlew bootTestRun}.
 *
 * <p>Testcontainers가 PostgreSQL을 띄우므로 docker-compose 파일을 두지 않는다(dev-environment.md §3의 "compose
 * 위치·소유는 첫 관련 SPEC에서 확정" 위임을 '만들지 않는다'로 닫는다). Docker 데몬은 하드 전제다.
 *
 * <p>가이드 게시본은 dynamodb-local로 공급한다({@link LocalGuideDynamoDbConfiguration} — 데모 시드 포함). PG 쪽 데모
 * 데이터는 서버 기동 후 {@code scripts/seed-local.sh}로 넣는다.
 *
 * <p>{@value #LOCAL_PROFILE} 프로필을 켠다 — 로컬에서만 켜는 설정({@code application-local.yaml}, 이 소스셋)이 거기 있다.
 * 지금은 Langfuse 기록과 닉네임 판정 시험 주소({@code POST /local/nickname-moderation} — {@code
 * LocalNicknameModerationController})다.
 *
 * <p><b>닉네임 판정 스위치는 키가 있을 때만 켠다</b>({@link #argsWith}). 스위치를 켠 채 키({@code OPENAI_API_KEY})가 비면 서버가
 * 뜨지 않으므로(ARCH-FDH-327 LD-9), 키 없이도 로컬 기동이 되게 local 프로필 설정에 켜는 값을 두지 않고 여기서 명령줄 인자로 더한다. 키가 없으면
 * 스위치가 꺼진 채 뜬다 — 문자 검사와 금칙어 판정만 돌고, 시험 주소 {@code /config}의 {@code ai.active}가 {@code false}다.
 */
public final class TestYrisCoreApplication {

  /** 로컬 실행에서만 켜는 프로필 — 이 진입점만 켠다. 로컬 전용 빈(시험 주소 등)이 {@code @Profile}로 이 값을 건다. */
  public static final String LOCAL_PROFILE = "local";

  /** 키가 있을 때 더하는 명령줄 인자 — 닉네임 판정 스위치를 켠다. */
  static final String NICKNAME_AI_SWITCH = "--yris.users.nickname-ai.enabled=true";

  private TestYrisCoreApplication() {}

  public static void main(String[] args) {
    SpringApplication.from(YrisCoreApplication::main)
        .with(TestcontainersConfiguration.class, LocalGuideDynamoDbConfiguration.class)
        .withAdditionalProfiles(LOCAL_PROFILE)
        .run(argsWith(args, System.getenv("OPENAI_API_KEY")));
  }

  /**
   * 실행 인자 — 키가 비어 있지 않으면 닉네임 판정 스위치를 켜는 인자를 더한다. 공백뿐인 키는 빈 키다(설정이 키를 다듬어 보는 규칙과 같다).
   *
   * @param openAiApiKey 환경 변수 {@code OPENAI_API_KEY}의 값 — 없으면 {@code null}
   */
  static String[] argsWith(String[] args, String openAiApiKey) {
    if (openAiApiKey == null || openAiApiKey.isBlank()) {
      return args;
    }
    return Stream.concat(Arrays.stream(args), Stream.of(NICKNAME_AI_SWITCH)).toArray(String[]::new);
  }
}
