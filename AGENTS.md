# 선착순 쿠폰 발급 시스템

동일한 조건에서 세 가지 동시성 제어 방식의 정합성과 처리 시간을 비교한다.
Java 21, Spring Boot 4.2, Gradle(Groovy DSL), MySQL, Redis, JPA, Lombok, Testcontainers를 사용한다.

## 설계

단일 Spring Boot 애플리케이션(모놀리식)이며 레이어드 아키텍처를 따른다. 의존 방향은 api → application → domain, infrastructure이다. domain은 다른 계층에 의존하지 않는다.

세 구현체는 모두 `CouponIssueService`를 구현한다. 호출자는 인터페이스에만 의존하며 Spring 설정으로 활성 구현체 하나만 교체한다. 요청, 응답, 발급 정책과 실패 분류는 공통으로 유지한다.

- 비관적 락은 `@Lock(LockModeType.PESSIMISTIC_WRITE)`로 재고 행을 잠근 뒤 트랜잭션 안에서 검증하고 발급한다.
- 낙관적 락은 `@Version`으로 충돌을 감지한다. 충돌 시 새 트랜잭션에서 다시 조회하고 정해진 횟수까지 재시도한다. 재시도 루프는 `@Transactional` 메서드 바깥(별도 빈)에 둔다.
- Redis는 Lua 스크립트 한 번으로 블랙리스트, 중복 발급 여부, 잔여 재고를 확인하고 성공 시 재고 차감과 발급 표시를 원자적으로 처리한다.
- Redis 방식도 발급 성공 시 MySQL 발급 이력에 저장한다. 1단계는 동기 저장으로 구현하고, 비동기 저장은 이후 개선 단계에서 다룬다.

## 데이터 정합성

- 발급 이력 테이블은 `(coupon_id, user_id)`에 유니크 제약을 둔다. 모든 방식에서 중복 발급의 최종 방어선으로 사용한다.
- 재고는 0 미만이 될 수 없다. 도메인 메서드에서 검증한다.

## 권장 패키지 구조

기본 패키지는 `com.yesung.coupon_race`다.

| 하위 패키지 | 역할 |
| --- | --- |
| coupon.api | 발급 컨트롤러 |
| coupon.api.dto | 요청 및 응답 DTO |
| coupon.domain | 쿠폰, 발급 이력 엔티티와 발급 정책 |
| coupon.application | CouponIssueService와 공통 발급 결과 |
| coupon.application.pessimistic | 비관적 락 구현체 |
| coupon.application.optimistic | 낙관적 락 구현체와 재시도 처리 |
| coupon.application.redis | Redis 구현체 |
| coupon.infrastructure | JPA 저장소와 Redis 스크립트 실행 |
| config | 구현체 선택과 인프라 설정 |

## 코딩 및 작업 규칙

- DTO는 Java `record`로 정의한다.
- Entity에 Lombok `@Setter`, `@Data`를 사용하지 않는다. 상태 변경은 의도가 드러나는 도메인 메서드로 제한한다.
- 한 번에 기능 하나만 구현한다. 구현 후 프로젝트 루트에서 `.\gradlew.bat test`를 실행한다. 실패하면 원인을 해결하고 다시 실행한다. 전체 테스트가 통과하기 전에는 다음 기능으로 넘어가지 않는다.
- 동시성 테스트를 작성하거나 실행할 때는 `.agents/skills/test-concurrency/SKILL.md`를 따른다.

## 테스트 규칙

- 통합 테스트는 Testcontainers의 MySQL, Redis를 사용한다. H2는 사용하지 않는다.
- 각 테스트 시작 전에 DB 테이블과 Redis 키를 초기화한다. 테스트 간 데이터가 공유되지 않아야 한다.
- 동시성 테스트에는 `@Transactional`을 붙이지 않는다.

## Windows PowerShell 명령어

프로젝트 루트에서 실행한다. Testcontainers를 사용하는 테스트에는 실행 중인 Docker 호환 환경이 필요하다.

| 목적 | 명령어 |
| --- | --- |
| Java 버전 확인 | `java -version` |
| Gradle 및 JVM 확인 | `.\gradlew.bat --version` |
| 기본 테스트 (동시성 제외) | `.\gradlew.bat test` |
| 동시성 테스트 및 비교 측정 | `.\gradlew.bat concurrencyTest` |
| 테스트 포함 빌드 | `.\gradlew.bat build` |
