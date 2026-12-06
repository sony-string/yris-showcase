package com.yris.cowatch.common.config;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.type.LogicalType;

/**
 * 요청 본문 JSON 타입 엄격 — Boot가 만드는 JSON 매퍼 하나에 거는 공통 설정.
 *
 * <p>스칼라 형 변환을 모두 끈다: 정수 칸에 소수(17.5·1.7e1)를 잘라 받기, 숫자·불리언 칸에 문자열("17"·빈 문자열) 받기, 문자열 칸에 숫자·불리언 받기.
 * 타입이 어긋난 본문은 바꿔 받지 않고 파싱 실패(400 invalid-request)가 된다. 셋 중 하나라도 빠지면 그 모양이 다시 통과한다 — 잘라 받기는 소수 허용
 * 기능이, 문자열→숫자·불리언은 스칼라 형 변환 기능이, 숫자·불리언→문자열은 문자열 칸의 형 변환 설정이 따로 맡는다.
 *
 * <p>매퍼가 하나라 이 서버의 모든 요청 본문(방·동기화·채팅)이 같은 규칙을 탄다. STOMP 메시지 변환기도 이 빈을 쓴다 — Boot의 WebSocket 메시징 자동
 * 설정이 변환기를 이 빈으로 만든다. 변환기를 직접 만들 때도 새 매퍼가 아니라 이 빈을 넘긴다.
 *
 * <p>서버 안의 JSON 읽기(Redis 요약·보류 기록·닉네임 캐시·core 응답)도 같은 매퍼를 쓰지만 형 변환에 기대지 않는다 — 이 매퍼가 쓴 값을 같은 타입으로
 * 되읽거나, 트리로 읽어 노드 타입을 직접 본다.
 */
@Configuration(proxyBeanMethods = false)
public class JacksonConfig {

  /** 스칼라 형 변환을 끈다. */
  @Bean
  public JsonMapperBuilderCustomizer strictScalarTypes() {
    return builder ->
        builder
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .withCoercionConfig(
                LogicalType.Textual,
                config ->
                    config
                        .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail));
  }
}
