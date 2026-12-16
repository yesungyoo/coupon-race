# Redis + Lua 기반 선착순 쿠폰 발급 시스템

**재고 100개에 1,000명이 동시에 발급을 요청했다. 초과 발급과 중복 발급은 모두 0건이었다. 전체 요청 처리 시간은 평균 3,553ms였다.**

## 문제 상황

- **재고 경합** — 두 요청이 마지막 한 장을 동시에 조회하면 둘 다 발급 가능하다고 판단할 수 있다. MySQL에서 재고 행을 잠그면 재고 차감이 순차적으로 진행된다. 요청이 몰릴수록 같은 행을 기다리는 트랜잭션이 늘어난다.
- **중복 발급** — 같은 사용자의 두 요청이 첫 발급 이력을 저장하기 전에 중복 검사를 통과할 수 있다. 세 방식 모두 [발급 이력](src/main/java/com/yesung/coupon_race/coupon/domain/CouponIssue.java)의 `(coupon_id, user_id)` 유니크 제약으로 중복 저장을 막는다.

발급 수는 초기 재고를 넘을 수 없다. 한 사용자는 같은 쿠폰을 한 장만 받을 수 있다. **발급 도중에도 발급이 끝난 뒤에도 재고가 0보다 작아지면 안 된다.** 발급 수와 잔여 재고의 합은 초기 재고와 같아야 한다.

## 해결 방식 · Redis + Lua

### 발급 흐름

1. **Redis 검증과 재고 차감** — [발급 스크립트](src/main/resources/scripts/issue-coupon.lua)가 블랙리스트, 발급 사용자 Set, 잔여 재고를 순서대로 확인한다. 검증을 통과하면 재고 차감과 발급 사용자 Set 등록을 원자적으로 처리한다.
2. **MySQL 동기 저장** — [MySQL 저장 Worker](src/main/java/com/yesung/coupon_race/coupon/application/redis/RedisCouponIssueWorker.java)는 조건부 UPDATE로 재고와 버전을 갱신한다. [발급 서비스](src/main/java/com/yesung/coupon_race/coupon/application/redis/RedisCouponIssueService.java)는 발급 이력까지 같은 트랜잭션에서 커밋해야 성공을 반환한다.
3. **저장 예외 처리** — 서비스는 실패 원인과 커밋 여부에 따라 복구 방법을 결정한다. Redis 상태를 되돌릴 때는 [보상 스크립트](src/main/resources/scripts/compensate-coupon.lua)를 실행한다.

### Redis 키와 재고 초기화

| 키 예시 | 자료형 | 역할 |
| --- | --- | --- |
| `coupon:{42}:stock` | String | 쿠폰 42의 잔여 재고 |
| `coupon:{42}:issued` | Set | 쿠폰 42의 발급 사용자 Set |
| `coupon:blacklist` | Set | 모든 쿠폰에 적용하는 블랙리스트 |

신규 쿠폰을 먼저 MySQL에 커밋한다. 첫 발급 전에 [RedisCouponInitializer](src/main/java/com/yesung/coupon_race/coupon/application/redis/RedisCouponInitializer.java)의 `initialize(coupon)`을 쿠폰당 한 번 호출한다. `setIfAbsent`는 재고 키가 없을 때만 MySQL 잔여 수량을 저장한다. 재호출해도 기존 재고는 유지된다.

### 발급 Lua 스크립트의 반환값

| 반환값 | 의미 | 서비스 처리 |
| --- | --- | --- |
| 양수 | 재고 차감 후 남은 수량 | MySQL 저장 진행 |
| `0` | 마지막 한 장의 재고 차감 성공 | MySQL 저장 진행 |
| `-1` | 재고 소진 | `OUT_OF_STOCK` |
| `-2` | 중복 발급 요청 | `ALREADY_ISSUED` |
| `-3` | 블랙리스트 사용자 | `BLACKLISTED` |
| `-4` | 재고 키 누락 | 초기화 예외 발생 |

### 보상 처리

재고 불일치와 MySQL 중복 키 위반은 각각 별도로 처리한다. 그 밖의 저장 예외가 발생하면 새 트랜잭션에서 쿠폰 ID와 사용자 ID로 발급 이력을 조회한다.

| 상황 | Redis 재고 | 발급 사용자 Set | 처리 결과 |
| --- | --- | --- | --- |
| MySQL 재고 불일치 | MySQL 잔여량으로 보정 | 요청자 제거 | 경고 로그 및 `OUT_OF_STOCK` |
| MySQL 중복 키 위반 | 1개 복구 | 요청자 유지 | `ALREADY_ISSUED` |
| 발급 이력 확인 | 유지 | 유지 | 보상 없이 `SUCCESS` |
| 발급 이력 없음 | 1개 복구 | 요청자 제거 | 원래 저장 예외 전파 |
| 이력 조회 실패 | 1개 복구 | 요청자 제거 | 원래 저장 예외 전파 |

일반 보상은 요청자가 발급 사용자 Set에 있을 때만 재고를 복구한다. 같은 보상을 곧바로 다시 실행해도 재고가 늘어나지 않는다.

## 왜 Redis + Lua인가

| 시나리오 | 방식 | 평균(ms) | 최소(ms) | 최대(ms) | 정합성 통과 |
| --- | --- | ---: | ---: | ---: | ---: |
| 서로 다른 1,000명 | 비관적 락 | 9,932 | 7,327 | 14,011 | 5/5 |
| 서로 다른 1,000명 | 낙관적 락 | 31,508 | 26,465 | 36,389 | 5/5 |
| 서로 다른 1,000명 | Redis + Lua | 3,553 | 2,919 | 4,023 | 5/5 |
| 동일 사용자 10건 | 비관적 락 | 99 | 78 | 115 | 5/5 |
| 동일 사용자 10건 | 낙관적 락 | 137 | 62 | 260 | 5/5 |
| 동일 사용자 10건 | Redis + Lua | 51 | 41 | 59 | 5/5 |

절대값은 실행 환경에 따라 달라질 수 있다. 반복 실행에서도 서로 다른 1,000명 시나리오의 순위는 같았다.

Redis + Lua는 서로 다른 1,000명 시나리오에서 평균 처리 시간이 가장 짧았다. 품절과 중복 요청은 MySQL에 접근하기 전에 Lua에서 거절한다. [회차별 결과와 측정 절차](docs/concurrency-results.md)에서 응답 유형별 건수를 확인할 수 있다.

### 비교 대상

- **비관적 락** — [발급 서비스](src/main/java/com/yesung/coupon_race/coupon/application/pessimistic/PessimisticCouponIssueService.java)는 [쿠폰 저장소](src/main/java/com/yesung/coupon_race/coupon/infrastructure/CouponRepository.java)의 `findByIdWithLock()`으로 재고 행을 잠근다. 락을 획득한 요청부터 발급을 진행한다.
- **낙관적 락** — [Coupon](src/main/java/com/yesung/coupon_race/coupon/domain/Coupon.java)의 `@Version`으로 충돌을 감지한다. [재시도 루프](src/main/java/com/yesung/coupon_race/coupon/application/optimistic/OptimisticCouponIssueService.java)는 최초 시도 후 최대 3회까지 [발급 Worker](src/main/java/com/yesung/coupon_race/coupon/application/optimistic/OptimisticCouponIssueWorker.java)를 다시 호출한다. 각 시도는 새 트랜잭션에서 시작한다.

### 측정 환경

- 호스트 CPU는 Intel Core i7-1360P(12코어, 16스레드)다.
- Windows에서 확인한 물리 메모리는 15.74 GiB다.
- Docker Desktop은 Engine 29.10.2를 사용했다.
- Docker 가용 리소스는 CPU 16개와 메모리 7.63 GiB다.
- 실행 환경은 Temurin 21.0.12.1+1, Gradle 9.9.4, Spring Boot 4.2.0이다.
- Testcontainers 이미지는 `mysql:8.4`와 `redis:7.4`다.
- 서비스 실행 풀은 32개로 고정했다.
- HikariCP 최대 연결 수는 64개다.
- 각 방식과 시나리오에서 워밍업 1회 후 5회 측정했다.

## 실험에서 발견한 것

**커넥션 대기** — 초기 비관적 락 실험에서 HikariCP 기본 연결 10개로는 연결 대기 시간이 초과됐다. 행 락을 기다리는 트랜잭션도 JDBC 연결을 점유한다. 이후 작업 스레드 종류와 연결 상한을 함께 변경했다. 두 요인의 영향은 따로 측정하지 않았다.

**낙관적 락의 재시도 비용** — 서로 다른 사용자 1,000명 시나리오에서 총 5,000건 중 3,589건(71.78%)이 `RETRY_EXHAUSTED`로 끝났다. 동일 사용자 10건에서는 재시도 초과가 없었다. 동일 사용자 10건은 회차별 편차가 커서 방식 간 속도 비교에 사용하지 않는다.

**비관적 락과 MySQL REPEATABLE READ**

- **원인** — 첫 일반 조회가 트랜잭션의 스냅샷을 고정한다.
- **결과** — 락 대기 중 다른 요청이 커밋한 발급 이력이 이후 일반 조회에서 보이지 않을 수 있다.
- **조치** — 블랙리스트는 트랜잭션 밖에서 확인한다. 발급 트랜잭션의 첫 쿼리는 `SELECT ... FOR UPDATE`다.

**측정 종료 시점** — 세 방식 모두 성공한 요청의 MySQL 커밋까지 처리 시간에 포함했다. 한 회차의 측정은 마지막 요청이 끝날 때 종료했다.

## 결론 · Redis + Lua를 기본 전략으로 선택한 이유

이 프로젝트의 핵심 과제는 이벤트 시작 직후 한 쿠폰에 몰리는 요청을 처리하는 것이다. Redis + Lua는 MySQL에 저장할 요청을 발급 가능한 건으로 제한했다. 이번 측정에서 정합성 기준을 충족하면서 전체 처리 시간도 가장 짧았다. 두 저장소를 동기화하는 비용을 감수할 근거가 충분하다고 판단했다.

## 한계와 개선 과제

- Lua 응답 유실이나 보상 실패에 대비해 요청별 재조정이 필요하다.
- MySQL 중복 키 보상을 반복하면 재고가 과다 복구될 수 있다.
- [알려진 한계와 개선 방향](docs/known-limitations.md)에서 저장소 동기화와 락 방식의 제약을 다룬다.

## 실행 방법

JDK 21과 실행 중인 Docker 호환 환경이 필요하다. Testcontainers가 MySQL과 Redis를 준비한다.

호출자는 [CouponIssueService](src/main/java/com/yesung/coupon_race/coupon/application/CouponIssueService.java)에 의존한다. [CouponIssueConfig](src/main/java/com/yesung/coupon_race/config/CouponIssueConfig.java)가 `coupon.issue.strategy`에 따라 구현체 하나를 등록한다. 기본값은 `redis`다. 비교용 전략은 `pessimistic`과 `optimistic`이다.

프로젝트 루트의 PowerShell에서 실행한다.

```powershell
# 기본 테스트 (동시성 제외)
.\gradlew.bat test

# 세 전략의 동시성 검증 및 비교 측정
.\gradlew.bat concurrencyTest
```

동시성 테스트는 각 전략을 자동으로 선택한다.
