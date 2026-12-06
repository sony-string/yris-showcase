package com.yris.archfixture.naming.controller.internal;

import org.springframework.web.bind.annotation.RestController;

/**
 * 위반 표본 — 내부 컨트롤러 이름을 접미가 아니라 접두로 지었다.
 *
 * <p>{@code @RestController}를 단 것은 명명 룰이 컨트롤러 애너테이션이 붙은 클래스만 대상으로 삼기 때문이다. 없으면 대상에서 빠져 위반이 드러나지
 * 않는다.
 */
@RestController
public class InternalFooController {}
