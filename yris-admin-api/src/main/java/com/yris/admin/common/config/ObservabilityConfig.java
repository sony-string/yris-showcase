package com.yris.admin.common.config;

import com.yris.admin.common.observability.ObservabilityProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 관측 도구 주소를 설정에서 끌어오는 배선.
 *
 * <p>클라이언트도 어댑터도 없다 — 어드민이 관측 도구에 하는 일은 주소를 조립해 화면에 건네는 것뿐이고, 호출은 사람이 브라우저로 한다. 그래서 여기 있는 것은 설정 바인딩
 * 하나다.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ObservabilityProperties.class)
public class ObservabilityConfig {}
