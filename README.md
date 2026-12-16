# Redis + Lua 기반 선착순 쿠폰 발급 시스템

**재고 100개에 1,000명이 동시에 발급을 요청했을 때 초과 발급과 중복 발급은 각각 0건이었고, 전체 요청 처리 시간은 평균 약 2.1초였다.**

## 문제 상황

- **재고 경합** — 남은 쿠폰이 한 장일 때 두 요청이 동시에 재고를 읽으면 둘 다 발급 가능하다고 판단할 수 있다. 재고 행을 먼저 잠그면 차감을 직렬화할 수 있지만, 인기 쿠폰 하나에 요청이 몰릴수록 같은 행을 기다리는 트랜잭션이 늘어난다.
- **중복 발급 레이스 컨디션** — 같은 사용자의 두 요청이 발급 이력 저장 전에 중복 검사를 통과할 수 있다. 모든 방식에서 [발급 이력](src/main/java/com/yesung/coupon_race/coupon/domain/CouponIssue.java)의 `(coupon_id, user_id)` 유니크 제약으로 중복 저장을 막는다.

검증 기준은 초과 발급 0건, 중복 발급 0건, 차감 중과 종료 시 재고 0 이상, **발급 수 + 잔여 재고 = 초기 재고**다. 성공 응답의 사용자 목록과 실제 MySQL 발급 이력도 대조한다.

## 해결 방식 · Redis + Lua

Redis에서 발급 가능 여부를 판단하고 재고를 선점한다. 품절이나 중복 요청은 이 단계에서 처리하고, 발급 가능한 요청만 MySQL에 저장한다.

### 발급 흐름

1. **Lua로 검증하고 재고를 차감한다.** [발급 스크립트](src/main/resources/scripts/issue-coupon.lua)가 블랙리스트와 발급 사용자 집합을 `SISMEMBER`로 차례로 확인한 뒤 남은 재고를 읽는다. 재고가 있으면 `DECR`로 한 장을 차감하고 `SADD`로 사용자를 기록한다. 이 과정은 스크립트 한 번에 실행되므로 다른 요청이 검증과 차감 사이에 끼어들 수 없다.
2. **MySQL에 동기 저장한다.** [MySQL 저장 Worker](src/main/java/com/yesung/coupon_race/coupon/application/redis/RedisCouponIssueWorker.java)는 잔여 재고가 양수인 행만 조건부 UPDATE로 차감하고 버전을 증가시킨다. 같은 트랜잭션에서 발급 이력까지 커밋하면 [발급 서비스](src/main/java/com/yesung/coupon_race/coupon/application/redis/RedisCouponIssueService.java)가 `SUCCESS`를 반환한다.
3. **저장 실패 시 Redis를 복구한다.** MySQL 저장 중 예외가 발생하면 [보상 스크립트](src/main/resources/scripts/compensate-coupon.lua)가 Redis에서 선점한 재고를 되돌린다. 기존 발급 이력의 유무에 따라 사용자 표시를 지우거나 유지한다.

### Redis 키와 재고 초기화

| 키 예시 | 자료형 | 역할 |
| --- | --- | --- |
| `coupon:{42}:stock` | String | 쿠폰 42의 잔여 재고 |
| `coupon:{42}:issued` | Set | 쿠폰 42를 발급받은 사용자 ID |
| `coupon:blacklist` | Set | 모든 쿠폰에 공통으로 적용하는 차단 사용자 ID |

신규 쿠폰을 MySQL에 커밋한 뒤 첫 발급 요청 전에 [RedisCouponInitializer](src/main/java/com/yesung/coupon_race/coupon/application/redis/RedisCouponInitializer.java)의 `initialize(coupon)`을 **쿠폰당 한 번** 호출한다. `setIfAbsent`로 재고 키가 없을 때만 MySQL의 잔여 수량을 저장하므로 다시 호출해도 이미 차감된 재고를 덮어쓰지 않는다. 발급 사용자 집합은 첫 `SADD`에서 생성된다.

### 발급 Lua 스크립트의 반환값

| 반환값 | 의미 | 서비스 처리 |
| --- | --- | --- |
| `0` 이상 | 차감 직후 잔여 재고 | MySQL 저장 진행. `0`은 마지막 한 장을 선점한 경우다. |
| `-1` | 차감 전 이미 품절 | `OUT_OF_STOCK` |
| `-2` | 이미 발급받은 사용자 | `ALREADY_ISSUED` |
| `-3` | 블랙리스트 사용자 | `BLACKLISTED` |
| `-4` | 재고 키 누락 | 초기화 예외 발생 |

### 보상 처리와 중복 보상 방지

- **일반 저장 실패** 시 사용자 표시가 남아 있으면 `INCR`로 재고를 복구하고 `SREM`으로 표시를 제거한다. 두 연산을 같은 스크립트에서 처리한다. 표시가 제거된 상태에서 같은 보상을 다시 실행하면 재고를 늘리지 않는다. 보상 후 원래 저장 예외를 전파한다.
- **MySQL 중복 키 위반** 시 이미 발급 이력이 있으므로 이번 요청이 차감한 재고만 복구하고 사용자 표시는 유지한다. 서비스는 `ALREADY_ISSUED`를 반환한다. 이 경로에서는 표시가 남아 있어 보상을 반복하면 재고가 과다 복구될 수 있다.

## 왜 Redis + Lua인가

같은 발급 정책을 MySQL 비관적 락과 낙관적 락으로도 구현해 Redis를 선택한 근거를 검증했다. 호출자는 [CouponIssueService](src/main/java/com/yesung/coupon_race/coupon/application/CouponIssueService.java)에만 의존한다. [CouponIssueConfig](src/main/java/com/yesung/coupon_race/config/CouponIssueConfig.java)가 `coupon.issue.strategy` 값에 따라 구현체 하나를 등록한다. 기본값은 `redis`이다.

- **비관적 락(`pessimistic`)** — [발급 서비스](src/main/java/com/yesung/coupon_race/coupon/application/pessimistic/PessimisticCouponIssueService.java)는 [쿠폰 저장소](src/main/java/com/yesung/coupon_race/coupon/infrastructure/CouponRepository.java)의 `findByIdWithLock()`으로 재고 행을 먼저 잠근 뒤 중복과 재고를 확인하고 발급한다.
- **낙관적 락(`optimistic`)** — [Coupon](src/main/java/com/yesung/coupon_race/coupon/domain/Coupon.java)의 `@Version`으로 충돌을 감지한다. 트랜잭션 밖의 [재시도 루프](src/main/java/com/yesung/coupon_race/coupon/application/optimistic/OptimisticCouponIssueService.java)가 [발급 Worker](src/main/java/com/yesung/coupon_race/coupon/application/optimistic/OptimisticCouponIssueWorker.java)를 호출해 매번 새 트랜잭션에서 다시 조회한다. 최초 시도 후 최대 3회까지 즉시 재시도하고 모두 충돌하면 `RETRY_EXHAUSTED`를 반환한다.

### 최종 비교 결과

세 방식의 측정 30회 모두 초과 발급과 중복 발급이 없었다. 1,000건의 평균 처리 시간은 비관적 락 **6.80초**, 낙관적 락 **10.65초**, Redis + Lua **2.12초**였다.

초기 재고는 매회 100개다. 각 방식과 시나리오별로 워밍업 1회 후 5회 측정했다. 표의 시간은 시작 신호부터 **해당 회차의 모든 요청이 끝날 때까지** 걸린 시간이다.

| 시나리오 | 방식 | 평균(ms) | 최소(ms) | 최대(ms) | 정합성 통과 |
| --- | --- | ---: | ---: | ---: | ---: |
| 서로 다른 1,000명 | 비관적 락 | 6,798 | 5,891 | 8,199 | 5/5 |
| 서로 다른 1,000명 | 낙관적 락 | 10,647 | 10,119 | 11,505 | 5/5 |
| 서로 다른 1,000명 | Redis + Lua | 2,115 | 1,809 | 2,571 | 5/5 |
| 동일 사용자 10건 | 비관적 락 | 88 | 83 | 95 | 5/5 |
| 동일 사용자 10건 | 낙관적 락 | 54 | 47 | 64 | 5/5 |
| 동일 사용자 10건 | Redis + Lua | 29 | 28 | 30 | 5/5 |

서로 다른 1,000명이 요청하면 매회 100명이 발급받았고, 같은 사용자가 10번 요청하면 매회 1건 성공과 9건 중복 거절로 끝났다. [회차별 응답 건수와 측정 원본](docs/concurrency-results.md)에서 품절과 재시도 초과를 구분해 확인할 수 있다.

### 측정 환경

| 항목 | 조건 |
| --- | --- |
| 호스트 | Windows, Intel Core i7-1360P, 12코어 16스레드, 메모리 15.74 GiB |
| Docker | Docker Desktop, Engine 29.10.2, 가용 CPU 16개, 메모리 7.63 GiB |
| 런타임 | Temurin 21.0.12.1+1, Spring Boot 4.2.0, Gradle 9.9.4 |
| 데이터 저장소 | Testcontainers MySQL 및 Redis |
| 동시 실행 | 요청별 가상 스레드, 서비스 실행 풀 32개, HikariCP 최대 연결 64개 |
| 측정 범위 | 작업 대기와 내부 재시도 포함, 컨테이너 기동과 데이터 준비 및 사후 검증 제외 |

## 실험에서 발견한 것

**락 대기는 커넥션 풀에도 영향을 준다.** 초기 비관적 락 실험에서 HikariCP 기본 연결 10개를 사용했을 때 연결 대기 시간이 초과됐다. 행 락을 기다리는 동안에도 트랜잭션은 JDBC 연결을 점유하므로 뒤따르는 요청은 연결을 얻는 단계부터 밀릴 수 있다. 이후 작업 스레드 종류와 연결 상한을 함께 바꿨기 때문에 두 요인의 영향은 따로 측정하지 못했다.

**낙관적 락의 비용은 충돌이 몰릴 때 커졌다.** 1,000명 시나리오에서 5,000건 중 3,742건(**74.84%**)이 재시도 한도에 도달했다. 반면 실제 재고 갱신이 한 번뿐인 동일 사용자 10건에서는 재시도 초과가 없었고, 낙관적 락이 평균 53.594ms로 비관적 락의 88.186ms보다 빨랐다. 두 시나리오는 요청 수도 다르며 내부 충돌 횟수는 따로 집계하지 않았다.

**비관적 락에서는 첫 쿼리의 순서가 중요했다.** MySQL InnoDB의 `REPEATABLE READ`에서 일반 조회가 먼저 실행되면 그 시점의 스냅샷이 고정된다. 이후 `SELECT ... FOR UPDATE`가 앞선 발급의 커밋을 기다려 최신 쿠폰 행을 읽더라도, 일반 조회로 중복을 확인하면 이전 스냅샷에서 발급 이력을 놓칠 수 있다. 그래서 블랙리스트 확인을 트랜잭션 밖으로 옮기고 발급 트랜잭션의 첫 쿼리로 쿠폰 행을 잠갔다.

**Redis도 MySQL 동기 저장까지 측정했다.** 세 방식 모두 성공 응답 전에 MySQL 재고와 발급 이력을 커밋한다. Redis는 품절과 중복 요청을 Lua에서 걸러내므로 거절된 요청은 MySQL 저장 단계에 진입하지 않는다. 이 차이를 포함한 전체 발급 경로를 같은 조건에서 비교했다.

## 결론 · Redis + Lua를 기본 전략으로 선택한 이유

이 프로젝트에서는 이벤트 시작 직후 한 쿠폰에 요청이 몰린다. Redis + Lua는 품절과 중복 요청을 MySQL에 도달하기 전에 걸러냈고, 성공 건의 동기 저장까지 포함해 두 시나리오에서 평균 처리 시간이 가장 짧았다. 이 결과를 근거로 두 저장소의 정합성을 관리하는 비용을 감수하고 **Redis + Lua를 기본 전략으로 선택했다.**

- **낙관적 락**은 같은 데이터를 동시에 수정하는 일이 드물어 충돌이 적을 때 적합하다.
- **비관적 락**은 충돌이 있지만 트래픽이 크지 않고 인프라를 늘리기 어려울 때 적합하다. 락 대기 중에도 연결을 점유하므로 커넥션 풀 크기에 주의해야 한다.

## 한계와 개선 과제

- Redis와 MySQL은 각각 커밋된다. Redis 처리 직후 프로세스가 종료되거나 MySQL 커밋 응답만 유실되면 양쪽 상태가 달라질 수 있다. 요청별 처리 이력과 상태 재조정이 필요하다.
- 보상 실패 시 로그와 예외를 남긴다. 중복 키 보상을 반복하면 재고가 과다 복구될 수 있어 자동 재시도 전에 요청별 보상 이력을 관리해야 한다.
- 블랙리스트 변경은 MySQL 커밋 후 Redis에 반영한다. 동기화 실패와 Redis 데이터 유실에 대비해 전체 동기화, Outbox 재처리, 재고와 발급 사용자 Set 재구축이 필요하다.
- 현재 Lua는 단일 Redis 인스턴스를 전제로 한다. Redis Cluster로 확장하려면 전역 블랙리스트와 쿠폰별 키의 슬롯 배치를 재설계해야 한다.

[알려진 한계와 개선 방향](docs/known-limitations.md)에 실패 시점별 동작을 정리했다.

## 실행 방법

JDK 21과 실행 중인 Docker 호환 환경이 필요하다. Testcontainers가 MySQL과 Redis를 준비한다. 프로젝트 루트의 PowerShell에서 실행한다.

```powershell
# 기본 단위·통합 테스트
.\gradlew.bat test

# 세 전략의 동시성 검증 및 비교 측정
.\gradlew.bat concurrencyTest
```

기본 테스트는 `concurrency` 태그를 제외한다. 전용 태스크는 전략 설정을 자동으로 바꿔 비관적 락, 낙관적 락, Redis + Lua 순으로 실행한다. 회차별 결과는 `build/test-results/concurrencyTest`의 XML에서 `RACE`로 검색할 수 있다.
