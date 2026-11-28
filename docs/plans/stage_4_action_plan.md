# Согласованный план реализации Этапа 4: «Комнаты и гостевые сессии»

> Данный документ фиксирует архитектурные решения, контракты HTTP-сессий, правила жизненного цикла комнат и пошаговый план реализации **Этапа 4** из [`docs/BACKEND_TODO.md`](../BACKEND_TODO.md) поверх кодовой базы **Этапов 1–3** (`domain` + `infrastructure/catalog`).
> План предназначен для **самостоятельной реализации на Java**, а ИИ-ассистент выступает в роли **Code Reviewer**.

---

## Описание цели

На Этапах 1–3 уже реализованы чистая доменная модель (`MatchState`, `PlayerState`, `RoomStatus`, `ErrorCode`, `RuleViolationException`), расчёт силы (`ScoreCalculator`), раздача колод (`DeckFactory`) и автомат правил (`GameEngine` + `MatchInvariants`). Однако сервер пока не имеет HTTP-слоя, гостевой идентификации и управления комнатами.

Задача **Этапа 4** — построить надёжный слой **гостевых сессий и лобби комнат** в памяти, полностью готовый к интеграции с WebSocket-обработчиком на Этапе 5:
1. Подключить `spring-boot-starter-web`, `spring-boot-starter-validation` и `spring-boot-starter-security` под управлением Spring Boot BOM (`3.3.5`), перейти на `application.yml` + `application-local.yml`.
2. Реализовать `POST /api/session` с генерацией серверных `sessionId` и `PlayerId`, хранением в `HttpSession` + `HttpOnly` cookie, строгой валидацией `nickname` (2–24 символа после `trim`, без управляющих символов), лимитом активных сессий (`429`) и защищённой политикой CORS/CSRF.
3. Реализовать доменную модель комнаты (`RoomId`, `RoomParticipant`, `Room`), репозитории в памяти (`InMemoryRoomRepository`, `InMemoryMatchRepository`, `InMemoryGuestSessionRepository`) и сервис `RoomService` с атомарным присоединением второго игрока, однократным запуском `GameEngine.start(...)` и периодической TTL-уборкой устаревших `WAITING`-комнат.

```mermaid
flowchart LR
  Browser["Браузер (localhost:5173)"] -->|"OPTIONS preflight + POST /api/session (credentials: include)"| Security["SecurityFilterChain + CORS"]
  Security --> Controller["SessionController"]
  Controller -->|"Валидация nickname + лимит 429"| SessionSvc["GuestSessionService"]
  SessionSvc -->|"Читает активную занятость"| BusyCheck["ActiveParticipationChecker"]
  SessionSvc -->|"Хранит в HttpSession (HttpOnly cookie)"| SessionRepo["InMemoryGuestSessionRepository"]
  WsFuture["Этап 5: WebSocket / CommandRouter"] -.->|"CREATE_ROOM / JOIN_ROOM"| RoomSvc["RoomService (ReentrantLock)"]
  RoomSvc -.-> BusyCheck
  RoomSvc --> RoomRepo["InMemoryRoomRepository (id, codeIndex, playerIndex)"]
  RoomSvc -->|"2-й игрок вошёл: 1 раз"| Engine["GameEngine.start(...)"]
  RoomSvc --> MatchRepo["InMemoryMatchRepository"]
```

---

## Зафиксированные архитектурные решения

> [!IMPORTANT]
> **Архитектурные решения, согласованные для Этапа 4:**
> 1. **Spring Security подключается уже на Этапе 4.** Настраиваются явный `CorsConfigurationSource` (`http://localhost:5173`, `allowCredentials = true`), разрешение `POST /api/session`, `OPTIONS /**` и `/error`, а также `anyRequest().denyAll()` для всех остальных путей.
> 2. **Политика CSRF:** CSRF остаётся включённым по умолчанию, а `ignoringRequestMatchers("/api/session")` применяется точечно **только** к bootstrap-эндпоинту `/api/session`, так как готовый клиент ([`frontend/src/transport.js`](../../frontend/src/transport.js)) отправляет `POST /api/session` без предварительного `GET /api/csrf`. Риск CSRF компенсируется `consumes = MediaType.APPLICATION_JSON_VALUE` (блокирует простые HTML-формы статусом `415`), строгим CORS preflight и политикой cookie `SameSite=Lax`.
> 3. **Политика повторного `POST /api/session`:** если у гостя уже есть действующая cookie-сессия, его `PlayerId` и `sessionId` сохраняются; вне комнаты/матча (или после `MATCH_OVER`) `nickname` обновляется и возвращается `200 OK`, а во время нахождения в `WAITING`-комнате или активном матче (`PLAYING` / `ROUND_OVER`) смена `nickname` игнорируется с возвратом `200 OK` и прежнего имени.
> 4. **Политика освобождения гостя после `MATCH_OVER`:** как только предыдущий матч игрока перешёл в `MatchPhase.MATCH_OVER`, игрок снова может создавать комнату или входить в новую. При этом сам завершённый `MatchState` остаётся в `InMemoryMatchRepository` в течение TTL (`10 минут`) для поддержки `RESUME` на Этапе 8.
> 5. **Конфигурация и зависимости:** файл `application.properties` заменяется на `application.yml` и `application-local.yml`; из `pom.xml` удаляется вручную зафиксированная версия `jackson-databind:2.17.0` — версии Jackson управляются через `spring-boot-starter-parent`.

> [!WARNING]
> **Критичное правило тестирования cookie и CORS локально:**
> В браузере и тестах нельзя смешивать `localhost` и `127.0.0.1` (см. [`docs/PROTOCOL.md`](../PROTOCOL.md)). Оба адреса (`http://localhost:5173` и `http://localhost:8080`) считаются **same-site** для `SameSite=Lax`, тогда как `127.0.0.1` → `localhost` является cross-site и заставит браузер отбросить `SameSite=Lax` cookie без `Secure`.

---

## Зафиксированная структура модулей и файлов

```text
backend/
├── pom.xml                                                    <-- [MODIFY] web, validation, security, security-test, убрать ручной jackson
└── src/
    ├── main/
    │   ├── resources/
    │   │   ├── application.properties                         <-- [DELETE] заменить на YAML-конфигурацию
    │   │   ├── application.yml                                <-- [NEW] базовые безопасные настройки (prod-safe defaults)
    │   │   └── application-local.yml                          <-- [NEW] local-профиль: origin http://localhost:5173, cookie secure=false
    │   └── java/ru/practicum/gwint_backend/
    │       ├── config/
    │       │   ├── AppProperties.java                         <-- [NEW] @ConfigurationProperties для cors, session, room, match
    │       │   ├── DomainConfig.java                          <-- [NEW] регистрация CardCatalog, ScoreCalculator, DeckFactory, GameEngine, Clock, RandomGenerator
    │       │   ├── SchedulingConfig.java                      <-- [NEW] @EnableScheduling отдельно от @SpringBootApplication
    │       │   └── SecurityConfig.java                        <-- [NEW] SecurityFilterChain + CorsConfigurationSource
    │       ├── domain/model/
    │       │   ├── RoomId.java                                <-- [NEW] record RoomId(String id)
    │       │   ├── RoomParticipant.java                       <-- [NEW] record RoomParticipant(PlayerId id, String name)
    │       │   └── Room.java                                  <-- [NEW] record Room + инварианты и copy-on-write
    │       ├── application/
    │       │   ├── ActiveParticipationChecker.java            <-- [NEW] порт проверки занятости игрока (убирает цикл зависимостей)
    │       │   ├── GuestSession.java                          <-- [NEW] record GuestSession(sessionId, playerId, nickname, createdAt)
    │       │   ├── GuestSessionRepository.java                <-- [NEW] интерфейс хранилища гостевых сессий
    │       │   ├── GuestSessionService.java                   <-- [NEW] создание/обновление сессий, лимит 429, валидация nickname
    │       │   ├── SessionHttpListener.java                   <-- [NEW] HttpSessionListener для очистки удалённых/истёкших HTTP-сессий
    │       │   ├── JoinRoomResult.java                        <-- [NEW] record JoinRoomResult(Room room, MatchState matchState)
    │       │   ├── RoomCodeGenerator.java                     <-- [NEW] интерфейс + SecureRandom-генератор кода комнаты
    │       │   ├── RoomRepository.java                        <-- [NEW] интерфейс хранилища комнат и индексов
    │       │   ├── MatchRepository.java                       <-- [NEW] интерфейс хранилища матчей
    │       │   ├── RoomService.java                           <-- [NEW] createRoom, joinRoom (атомарно), cleanupExpired, isBusy
    │       │   └── RoomCleanupScheduler.java                  <-- [NEW] @Scheduled периодическая уборка истёкших комнат/матчей
    │       ├── infrastructure/memory/
    │       │   ├── InMemoryGuestSessionRepository.java        <-- [NEW] ConcurrentHashMap хранилище сессий
    │       │   ├── InMemoryRoomRepository.java                <-- [NEW] хранилище Room + индексы code->roomId и playerId->roomId
    │       │   └── InMemoryMatchRepository.java               <-- [NEW] хранилище MatchState + отметка времени завершения
    │       └── transport/
    │           ├── dto/
    │           │   ├── SessionRequest.java                    <-- [NEW] @JsonIgnoreProperties(ignoreUnknown = false)
    │           │   ├── SessionResponse.java                   <-- [NEW] record SessionResponse(String nickname)
    │           │   └── HttpErrorResponse.java                 <-- [NEW] record HttpErrorResponse(String code, String message)
    │           └── http/
    │               ├── SessionController.java                 <-- [NEW] POST /api/session
    │               └── GlobalExceptionHandler.java            <-- [NEW] безопасная обработка 400 / 415 / 429 без утечки стека
    └── test/java/ru/practicum/gwint_backend/
        ├── application/
        │   ├── GuestSessionServiceTest.java                   <-- [NEW] юнит-тесты nickname, лимита, сохранения playerId и имени
        │   ├── RoomServiceTest.java                           <-- [NEW] два игрока, отказ 3-му, запрет самовхода, TTL с управляемым Clock
        │   └── RoomServiceConcurrencyTest.java                <-- [NEW] гонка двух JOIN_ROOM на последнее место (CountDownLatch)
        └── transport/http/
            ├── SessionControllerMockMvcTest.java              <-- [NEW] 201/200/400/415/429, preflight OPTIONS, отказ на чужой endpoint
            └── SessionCookieIntegrationTest.java              <-- [NEW] RANDOM_PORT + java.net.http.HttpClient: реальная cookie HttpOnly/SameSite
```

---

## Пошаговый план изменений

### 1. Сборка (`pom.xml`) и конфигурация окружения (`resources/`)

#### [MODIFY] [`backend/pom.xml`](../../backend/pom.xml)
1. Заменить `spring-boot-starter` на:
   - `org.springframework.boot:spring-boot-starter-web`
   - `org.springframework.boot:spring-boot-starter-validation`
   - `org.springframework.boot:spring-boot-starter-security`
2. Удалить явную зависимость `com.fasterxml.jackson.core:jackson-databind` с версией `2.17.0` (Jackson 2.17.x подтягивается согласованно через `spring-boot-starter-web` из родительского BOM `3.3.5`).
3. В `<scope>test</scope>` добавить `org.springframework.security:spring-security-test`.

#### [DELETE] [`backend/src/main/resources/application.properties`](../../backend/src/main/resources/application.properties)
Удалить после переноса параметров в YAML.

#### [NEW] `application.yml`
Задать безопасные базовые значения (без секретов и без открытых dev-origins):
```yaml
spring:
  application:
    name: gwint-backend

server:
  port: 8080
  servlet:
    session:
      timeout: 30m
      cookie:
        name: GWINT_SESSION
        http-only: true
        same-site: lax
        secure: true

app:
  cors:
    allowed-origins: []
  session:
    max-active: 1000
  room:
    ttl: 10m
    cleanup-interval: 1m
  match:
    finished-ttl: 10m
  scheduling:
    enabled: true
```

#### [NEW] `application-local.yml`
Активируется при запуске профиля `local` (`--spring.profiles.active=local` или `SPRING_PROFILES_ACTIVE=local`):
```yaml
server:
  servlet:
    session:
      cookie:
        secure: false # Только локальный HTTP: http://localhost:5173 -> http://localhost:8080
        same-site: lax

app:
  cors:
    allowed-origins:
      - http://localhost:5173
```

---

### 2. Конфигурация Spring, Domain-бинов и Security (`config/`)

#### [NEW] `AppProperties.java`
Типизированный `@ConfigurationProperties(prefix = "app")` record с валидацией (`@Validated`) или безопасными значениями по умолчанию:
- `Cors(List<String> allowedOrigins)`
- `Session(int maxActive)` — проверка `maxActive > 0`
- `Room(Duration ttl, Duration cleanupInterval)` — положительные длительности
- `Match(Duration finishedTtl)`
Подключить через `@EnableConfigurationProperties(AppProperties.class)` в конфигурационном классе.

#### [NEW] `DomainConfig.java`
Классы из `domain` (`GameEngine`, `ScoreCalculator`, `DeckFactory`) и `JsonCardCatalog` не имеют Spring-аннотаций — сохраняем чистоту доменного слоя и регистрируем их как Spring `@Bean` в `config/DomainConfig.java`:
```java
@Configuration
public class DomainConfig {
    @Bean
    CardCatalog cardCatalog() {
        return new JsonCardCatalog();
    }

    @Bean
    ScoreCalculator scoreCalculator(CardCatalog cardCatalog) {
        return new ScoreCalculator(cardCatalog);
    }

    @Bean
    DeckFactory deckFactory(CardCatalog cardCatalog) {
        return new DeckFactory(cardCatalog);
    }

    @Bean
    GameEngine gameEngine(CardCatalog cardCatalog, ScoreCalculator calculator, DeckFactory factory) {
        return new GameEngine(cardCatalog, calculator, factory);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    RandomGenerator secureRandomGenerator() {
        return new SecureRandom();
    }
}
```

#### [NEW] `SchedulingConfig.java`
Вынести `@EnableScheduling` в отдельный класс с `@ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)`:
- **Зачем отдельно от `GwintBackendApplication`:** аннотация `@WebMvcTest` загружает главный класс приложения, и наличие `@EnableScheduling` прямо на нём запускает планировщик в web-slice тестах без нужных сервисных бинов.

#### [NEW] `SecurityConfig.java`
Осознанная настройка `SecurityFilterChain` и `CorsConfigurationSource`:
1. **`CorsConfigurationSource`**:
   - Применяется к `/api/**`.
   - `setAllowedOrigins(appProperties.cors().allowedOrigins())` — строго точный список из конфигурации (никогда `*`).
   - `setAllowCredentials(true)`.
   - `setAllowedMethods(List.of("POST", "OPTIONS"))`.
   - `setAllowedHeaders(List.of("Content-Type"))`.
   - `setMaxAge(3600L)`.
2. **`SecurityFilterChain`**:
   ```java
   @Bean
   SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
       return http
           .cors(Customizer.withDefaults())
           // CSRF остаётся включённым, исключается ТОЛЬКО bootstrap-эндпоинт /api/session:
           // клиент transport.js не получает CSRF-токен заранее, но отправляет строго application/json,
           // что принудительно вызывает CORS preflight OPTIONS и блокирует кросс-сайтовые HTML-формы.
           .csrf(csrf -> csrf.ignoringRequestMatchers("/api/session"))
           .sessionManagement(session -> session
               .sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
           )
           .authorizeHttpRequests(auth -> auth
               .requestMatchers(HttpMethod.POST, "/api/session").permitAll()
               .requestMatchers(HttpMethod.OPTIONS, "/api/**").permitAll()
               .requestMatchers("/error").permitAll()
               .anyRequest().denyAll()
           )
           .httpBasic(AbstractHttpConfigurer::disable)
           .formLogin(AbstractHttpConfigurer::disable)
           .build();
   }
   ```
   > [!NOTE]
   > На Этапе 5 в `authorizeHttpRequests` добавится маршрут `/ws` и проверка `Origin` в `HandshakeInterceptor`. Пока остальные маршруты явно закрыты через `denyAll()`.

---

### 3. Чистая доменная модель комнаты (`domain/model/`)

Пакет `domain/model/` остаётся **полностью независимым от Spring, Servlet API и Jackson**.

#### [NEW] `RoomId.java`
По аналогии с существующими `MatchId` и `PlayerId`:
```java
public record RoomId(String id) {
    public RoomId {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("RoomId must not be blank");
        }
    }
}
```

#### [NEW] `RoomParticipant.java`
Фиксирует `PlayerId` и имя участника на момент входа в комнату, чтобы `ROOM_STATE` и `GameEngine.start(...)` имели снимок имён без обращения к HTTP-сессии:
```java
public record RoomParticipant(PlayerId id, String name) {
    public RoomParticipant {
        Objects.requireNonNull(id, "id must not be null");
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
    }
}
```

#### [NEW] `Room.java`
Неизменяемый `record` с защитным копированием и проверкой инвариантов в компактном конструкторе:
- Поля:
  - `RoomId id`
  - `String code` (нормализован в верхний регистр, соответствует `^[A-Z0-9]{4,12}$`)
  - `PlayerId ownerId`
  - `List<RoomParticipant> participants` (`List.copyOf(participants)`, размер `1..2`, без дубликатов `PlayerId`)
  - `RoomStatus status` (`WAITING`, `PLAYING`, `CLOSED`)
  - `MatchId matchId` (`null` в `WAITING`, обязателен в `PLAYING`)
  - `Instant createdAt`
  - `Instant expiresAt`
- Проверка инвариантов в компактном конструкторе:
  - Если `status == RoomStatus.PLAYING` → `participants.size() == 2` и `matchId != null`.
  - Если `status == RoomStatus.WAITING` → `participants.size() == 1` и `matchId == null`.
  - Первый участник в `participants` при создании — `ownerId`, второй имеет другой `PlayerId`.
- Методы:
  - `boolean hasParticipant(PlayerId playerId)`
  - `boolean isExpired(Instant now)` — возвращает `true`, **только** если `status == RoomStatus.WAITING && !expiresAt.isAfter(now)` (активная партия в `PLAYING` не истекает по лобби-таймеру!).
  - `Room startWithSecondPlayer(RoomParticipant second, MatchId matchId)` — создаёт копию в статусе `RoomStatus.PLAYING` с двумя участниками и `matchId`.
  - `Room close()` — создаёт копию со статусом `RoomStatus.CLOSED`.

---

### 4. Слой гостевых сессий (`application/` + `infrastructure/memory/` + `transport/`)

#### Порядок обработки `POST /api/session`

```mermaid
sequenceDiagram
  participant B as Браузер
  participant C as SessionController
  participant S as GuestSessionService
  participant P as ActiveParticipationChecker
  participant R as InMemoryGuestSessionRepository

  B->>C: POST /api/session {"nickname":" Путник "} (Cookie?)
  C->>S: createOrUpdateSession(httpSession?, nickname)
  S->>S: validateAndNormalizeNickname (trim, 2..24, без control chars)
  alt Существующая валидная HttpSession + GuestSession в R
    S->>P: isBusy(guest.playerId())
    alt Занят в WAITING-комнате или активном матче (!MATCH_OVER)
      S-->>C: SessionOutcome(200 OK, прежний nickname)
    else Свободен или прошлый матч уже MATCH_OVER
      S->>R: обновить nickname для того же playerId и sessionId
      S-->>C: SessionOutcome(200 OK, новый trimmed nickname)
    end
  else Новая сессия (cookie нет или сессия истекла)
    S->>R: tryReserveAndCreate(maxActiveSessions)
    alt Лимит достигнут
      S-->>C: 429 RATE_LIMITED (HttpSession НЕ создаётся)
    else Слот получен
      C->>C: request.getSession(true) + записать sessionId в атрибут
      S-->>C: 201 Created {"nickname": trimmed} + Set-Cookie (HttpOnly)
    end
  end
```

#### [NEW] `GuestSession.java` (в `application/`)
```java
public record GuestSession(
        String sessionId,
        PlayerId playerId,
        String nickname,
        Instant createdAt
) {
    public GuestSession withNickname(String newNickname) {
        return new GuestSession(sessionId, playerId, newNickname, createdAt);
    }
}
```

#### [NEW] `ActiveParticipationChecker.java` (в `application/`)
Функциональный интерфейс `boolean isPlayerBusy(PlayerId playerId);`. Позволяет `GuestSessionService` узнавать, находится ли игрок в комнате или активном матче, **без циклической зависимости** между `GuestSessionService` и `RoomService`.

#### [NEW] `GuestSessionRepository.java` и `InMemoryGuestSessionRepository.java`
Интерфейс в `application/`, потокобезопасная реализация в `infrastructure/memory/`:
- `Optional<GuestSession> findBySessionId(String sessionId)`
- `void save(GuestSession session)`
- `boolean tryCreateIfUnderLimit(GuestSession session, int maxActiveSessions)` — атомарно проверяет `map.size() < maxActiveSessions` и вставляет запись под блокировкой / `synchronized` (исключает гонку превышения лимита).
- `void deleteBySessionId(String sessionId)`
- `int count()`

#### [NEW] `GuestSessionService.java` (в `application/`)
Ключевые правила:
1. **Нормализация и проверка `nickname`:**
   - `raw == null` → ошибка валидации (`400`).
   - `String trimmed = raw.trim();`
   - Длина в code points (`trimmed.codePointCount(0, trimmed.length())`) должна быть в `[2, 24]`.
   - Запрет опасных символов: отклонять строки, содержащие любой code point, для которого `Character.isISOControl(cp)` (`\n`, `\r`, `\t`, `\0`, `0x7F` и др.) или `Character.getType(cp) == Character.FORMAT` / `Character.LINE_SEPARATOR` / `Character.PARAGRAPH_SEPARATOR`.
2. **Идентификация и переиспользование cookie:**
   - Никогда не принимать `playerId` или `sessionId` из JSON-тела запроса.
   - При наличии существующей `GuestSession` возвращать тот же `playerId` и `sessionId` (две вкладки одного браузера с общей cookie работают как **один и тот же игрок**).
   - Смена `nickname` для существующей сессии разрешена только если `activeParticipationChecker.isPlayerBusy(playerId) == false`; иначе возвращается прежний `nickname` без ошибки (согласно [`docs/PROTOCOL.md`](../PROTOCOL.md): «Во время матча имя существующего игрока сохраняйте»).
3. **Лимит активных сессий (`429`):**
   - Проверка `maxActiveSessions` выполняется **только при создании новой сессии** (существующий игрок всегда проходит с `200`).
   - При превышении лимита бросается специализированное исключение `SessionLimitExceededException`, а `HttpSession` в Servlet-контейнере **не создаётся**.

#### [NEW] `SessionHttpListener.java` (в `application/` или `transport/http/`)
Реализует `jakarta.servlet.http.HttpSessionListener`:
- В `sessionDestroyed(HttpSessionEvent se)` читает атрибут `GUEST_SESSION_ID` и вызывает `guestSessionService.removeSession(sessionId)`.
- Это гарантирует, что протухшие по `30m` тайм-ауту HTTP-сессии освобождают квоту `maxActiveSessions` и не утекают в памяти.

#### [NEW] DTO и HTTP-контроллер (`transport/dto/`, `transport/http/`)
1. **`SessionRequest.java`**:
   ```java
   @JsonIgnoreProperties(ignoreUnknown = false)
   public record SessionRequest(String nickname) {}
   ```
   > [!TIP]
   > `ignoreUnknown = false` гарантирует, что попытка подсунуть лишние поля в теле запроса (например, `{"nickname":"Путник","playerId":"admin"}`) будет отклонена Spring MVC как `400 Bad Request` (`HttpMessageNotReadableException`).
2. **`SessionResponse.java`**:
   ```java
   public record SessionResponse(String nickname) {}
   ```
   Не включает `playerId` или внутренний `sessionId` (identity остаётся только на сервере и в cookie).
3. **`HttpErrorResponse.java`**:
   ```java
   public record HttpErrorResponse(String code, String message) {}
   ```
4. **`SessionController.java`**:
   - `@PostMapping(value = "/api/session", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)`
   - Ключ атрибута в `HttpSession`: константа `public static final String GUEST_SESSION_ATTR = "GWINT_GUEST_SESSION_ID";`.
   - Работа с существующей `HttpSession`:
     - Получить `HttpSession existing = request.getSession(false);`.
     - Если `existing != null`, синхронизироваться по `WebUtils.getSessionMutex(existing)` (защита от параллельных запросов из двух вкладок одного браузера с одной cookie), прочитать `sessionId` и проверить в `GuestSessionService`.
     - Если сессия существует в реестре → обновить/сохранить `nickname` по правилам, вернуть `ResponseEntity.ok(new SessionResponse(effectiveNickname))` (`200`).
     - Если `existing == null` или `sessionId` в реестре уже отсутствует → создать новую `GuestSession` через `GuestSessionService` (с проверкой лимита `429`), затем вызвать `HttpSession created = request.getSession(true)` (или использовать `existing`, если она уже была) и сохранить `sessionId` в атрибут `GUEST_SESSION_ATTR`. В блоке `catch` при редком сбое записи в `HttpSession` откатить созданную запись в `GuestSessionService`. Вернуть `ResponseEntity.status(HttpStatus.CREATED).body(new SessionResponse(effectiveNickname))` (`201`).
   - В контроллере предусмотреть защиту от гонки, если две вкладки одновременно пришли **без** cookie: каждая получит свой `Set-Cookie`, но после первого ответа браузер сохранит одну cookie и последующие запросы стабилизируются. Для повторных запросов с уже имеющейся cookie `WebUtils.getSessionMutex(existing)` гарантирует единый `PlayerId`.
5. **`GlobalExceptionHandler.java` (`@RestControllerAdvice`)**:
   - `InvalidNicknameException` / `HttpMessageNotReadableException` / `MethodArgumentNotValidException` → `400 Bad Request` + `HttpErrorResponse("INVALID_MESSAGE", "Некорректное имя или формат запроса.")` (без деталей исключений Jackson/Java!).
   - `SessionLimitExceededException` → `429 Too Many Requests` + `HttpErrorResponse("RATE_LIMITED", "Превышен лимит активных сессий.")`.
   - `HttpMediaTypeNotSupportedException` → `415 Unsupported Media Type` + `HttpErrorResponse("INVALID_MESSAGE", "Требуется Content-Type: application/json.")`.
   - Fallback `Exception` → лог на сервере с `correlationId` (`UUID`), клиенту `500` + `HttpErrorResponse("INTERNAL_ERROR", "Внутренняя ошибка сервера.")` без stack trace.

---

### 5. Комнаты, репозитории и конкурентность (`application/` + `infrastructure/memory/`)

#### [NEW] `RoomCodeGenerator.java`
- Интерфейс `String generate();` + реализация `SecureRandomRoomCodeGenerator`:
  - Длина кода: **6 символов** (укладывается в требуемые `4–12`).
  - Алфавит: `"ABCDEFGHJKLMNPQRSTUVWXYZ23456789"` (без визуально похожих `0/O`, `1/I`).
  - В тестах легко подменяется детерминированной заглушкой для проверки коллизии кодов и повторной генерации.

#### [NEW] `RoomRepository.java` и `InMemoryRoomRepository.java`
Хранит согласованно в памяти (под защитой транзакционных операций `RoomService`):
1. `Map<RoomId, Room> roomsById`
2. `Map<String, RoomId> roomIdByCode` (**индекс `code -> roomId`**)
3. `Map<PlayerId, RoomId> activeRoomByPlayer` (**membership `playerId -> roomId`**)

Методы репозитория:
- `Optional<Room> findById(RoomId id)`
- `Optional<Room> findByCode(String code)`
- `Optional<RoomId> findActiveRoomIdByPlayer(PlayerId playerId)`
- `void save(Room room)` — обновляет `roomsById`, `roomIdByCode`, а также `activeRoomByPlayer` для всех участников (если `room.status() != RoomStatus.CLOSED`).
- `void deleteRoomAndIndices(Room room)` — удаляет из `roomsById`, `roomIdByCode` (только если индекс всё ещё указывает на `room.id()`), и для каждого участника удаляет запись из `activeRoomByPlayer` **только если** она указывает именно на `room.id()` (защита от случайного удаления нового членства игрока).
- `List<Room> findAll()` (или `findExpiredWaiting(Instant now)`).

#### [NEW] `MatchRepository.java` и `InMemoryMatchRepository.java`
- Хранит `MatchState` по `MatchId` + метаданные времени завершения (`Instant finishedAt` — появляется, когда `state.phase() == MatchPhase.MATCH_OVER` или при сохранении завершённого матча).
- Методы:
  - `void save(MatchState state, Instant now)` (если `state.phase() == MATCH_OVER` и время завершения ещё не зафиксировано — ставит `finishedAt = now`).
  - `Optional<MatchState> findById(MatchId id)`
  - `Optional<MatchId> findLastMatchIdByPlayer(PlayerId playerId)` (или `activeMatchByPlayer` — опционально, полезно для Этапов 5 и 8).
  - `List<MatchId> deleteFinishedBefore(Instant cutoff)` — удаляет завершённые матчи старше `finishedTtl` (`10m`), возвращая список удалённых `MatchId`, чтобы `RoomService` мог синхронно закрыть/удалить связанные с ними `PLAYING`-комнаты и их коды из `codeIndex`!

#### [NEW] `JoinRoomResult.java`
```java
public record JoinRoomResult(Room room, MatchState matchState) {}
```

#### [NEW] `RoomService.java` (`implements ActiveParticipationChecker`)
Сердце Этапа 4. Для предотвращения всех гонок (двойной вход на последнее место, параллельный `CREATE_ROOM` + `JOIN_ROOM` одного гостя из двух вкладок, гонка уборки TTL и входа в комнату) все мутирующие и составные проверки состояния комнат выполняются под единым `private final ReentrantLock lock = new ReentrantLock();` (быстрые операции в памяти, без I/O и сетевых вызовов, **полное отсутствие deadlock** между замками комнаты и игрока):

1. **`Room createRoom(GuestSession actor)`**:
   - Проверить под `lock`: свободен ли `actor.playerId()` (вызов внутреннего `ensurePlayerNotBusy(actor.playerId(), now)`):
     - Найти `activeRoomByPlayer`. Если комнаты нет → свободен.
     - Если комната в статусе `WAITING`:
       - Если истекла (`room.isExpired(now)`) → вызвать `evictRoom(room)` и считать игрока свободным.
       - Иначе → выбросить `RuleViolationException(ErrorCode.ALREADY_IN_ROOM, "Игрок уже находится в активной комнате.")`.
     - Если комната в статусе `PLAYING`:
       - Проверить `matchRepository.findById(room.matchId())`:
       - Если матч существует и `match.phase() != MatchPhase.MATCH_OVER` → выбросить `RuleViolationException(ErrorCode.ALREADY_IN_ROOM, "Игрок уже участвует в активном матче.")`.
       - Если матч уже `MATCH_OVER` (или не найден) → **политика перехода после `MATCH_OVER`**: освободить `activeRoomByPlayer` для `actor.playerId()` (сам `MatchState` в `MatchRepository` при этом **не удаляется** и остаётся доступен по `matchId` до истечения `finishedTtl`), позволяя создать новую комнату!
   - Сгенерировать уникальный код через `codeGenerator.generate()` (до 16 попыток проверки `!roomRepository.findByCode(code).isPresent()`, при исчерпании → `RuleViolationException(ErrorCode.INTERNAL_ERROR, ...)`).
   - Создать `Room`: `id = new RoomId(UUID.randomUUID().toString())`, `status = RoomStatus.WAITING`, `participants = [new RoomParticipant(actor.playerId(), actor.nickname())]`, `matchId = null`, `createdAt = now`, `expiresAt = now.plus(roomTtl)`.
   - Сохранить в `roomRepository` (включая `codeIndex` и `activeRoomByPlayer`) и вернуть `Room`.

2. **`JoinRoomResult joinRoom(GuestSession actor, String rawCode)`**:
   - Нормализация и проверка формата кода **до** захвата блокировки:
     - Если `rawCode == null` → `RuleViolationException(ErrorCode.INVALID_MESSAGE, "Код комнаты не указан.")`.
     - `String code = rawCode.trim().toUpperCase(Locale.ROOT);`
     - Если `!code.matches("^[A-Z0-9]{4,12}$")` → `RuleViolationException(ErrorCode.INVALID_MESSAGE, "Код комнаты должен содержать 4–12 латинских букв или цифр.")`.
   - Под `lock`:
     - `Instant now = clock.instant();`
     - Найти комнату по `code`: `Room room = roomRepository.findByCode(code).orElseThrow(...)` → если нет, `RuleViolationException(ErrorCode.ROOM_NOT_FOUND, "Комната не найдена.")`.
     - Проверить срок `WAITING`-комнаты: если `room.isExpired(now)` → `evictRoom(room)` и выбросить `RuleViolationException(ErrorCode.ROOM_NOT_FOUND, "Срок ожидания комнаты истёк.")`.
     - Проверить самовход (запрет играть с самим собой): если `room.hasParticipant(actor.playerId())` → выбросить `RuleViolationException(ErrorCode.ALREADY_IN_ROOM, "Нельзя присоединиться к собственной комнате.")`.
     - Проверить занятость `actor.playerId()` в другой комнате/матче через `ensurePlayerNotBusy(actor.playerId(), now)` → при занятости `ErrorCode.ALREADY_IN_ROOM`.
     - Проверить статус и вместимость:
       - Если `room.status() == RoomStatus.CLOSED` → `RuleViolationException(ErrorCode.ROOM_NOT_FOUND, "Комната закрыта.")`.
       - Если `room.status() != RoomStatus.WAITING || room.participants().size() >= 2` → `RuleViolationException(ErrorCode.ROOM_FULL, "Комната уже заполнена.")`.
     - **Атомарный старт матча (ровно 1 раз):**
       - `RoomParticipant owner = room.participants().getFirst();`
       - `RoomParticipant joiner = new RoomParticipant(actor.playerId(), actor.nickname());`
       - `MatchId matchId = new MatchId(UUID.randomUUID().toString());`
       - `PlayerId starterId = randomGenerator.nextBoolean() ? owner.id() : joiner.id();`
       - `MatchState matchState = gameEngine.start(matchId, owner.id(), joiner.id(), owner.name(), joiner.name(), randomGenerator, starterId);`
       - `MatchInvariants.validate(matchState, cardCatalog);`
       - `Room playingRoom = room.startWithSecondPlayer(joiner, matchId);`
       - `matchRepository.save(matchState, now);`
       - `roomRepository.save(playingRoom);` (при этом `code` **остаётся** в `codeIndex` на время игры, чтобы 3-й игрок при вводе того же кода получил `ROOM_FULL`, а не `ROOM_NOT_FOUND`!).
       - Вернуть `new JoinRoomResult(playingRoom, matchState)`.

   > [!IMPORTANT]
   > **Порядок проверок при `joinRoom`:** обратите внимание на случай, когда гость №2 уже состоит в другой комнате, либо владелец пытается войти в свою комнату по её коду. Проверка `room.hasParticipant(actor)` + `ensurePlayerNotBusy` до `ROOM_FULL` гарантирует, что при попытке сыграть с самим собой сервер вернёт понятный `ALREADY_IN_ROOM`, а посторонний 3-й игрок получит `ROOM_FULL`.

3. **`int cleanupExpired()`**:
   - Под `lock`:
     - `Instant now = clock.instant();`
     - Найти все комнаты со статусом `WAITING`, где `room.isExpired(now)`, и удалить их вместе с индексами `code -> roomId` и `playerId -> roomId` (`deleteRoomAndIndices`).
     - Удалить из `MatchRepository` завершённые (`MATCH_OVER`) матчи, у которых `finishedAt + finishedTtl <= now`, и синхронно удалить связанные с ними `PLAYING`/`CLOSED` комнаты из `RoomRepository` (освобождая их `codeIndex` и `activeRoomByPlayer`, только если `activeRoomByPlayer` всё ещё указывает на закрытую комнату).
     - Вернуть количество очищенных комнат/матчей (удобно для утверждений в тестах).

4. **`boolean isPlayerBusy(PlayerId playerId)` (`@Override ActiveParticipationChecker`)**:
   - Под `lock`: использует ту же логику проверки `activeRoomByPlayer` + ленивой очистки истёкшей `WAITING`-комнаты + проверки `match.phase() != MatchPhase.MATCH_OVER`, что и `ensurePlayerNotBusy`.

5. **Дополнительный read-метод для Этапа 5 (подготовка к `RESUME`):**
   - `Optional<Room> findActiveRoomForPlayer(PlayerId playerId)` — под `lock` возвращает актуальную неистёкшую комнату игрока.

#### [NEW] `RoomCleanupScheduler.java`
```java
@Component
public class RoomCleanupScheduler {
    private final RoomService roomService;

    public RoomCleanupScheduler(RoomService roomService) {
        this.roomService = roomService;
    }

    @Scheduled(fixedDelayString = "${app.room.cleanup-interval:PT1M}")
    public void runCleanup() {
        roomService.cleanupExpired();
    }
}
```

---

## План верификации (Verification Plan)

### Автоматические тесты (JUnit 5)

Запуск всех unit и integration-тестов из каталога `backend/`:
```powershell
.\mvnw.cmd test
```
В процессе самопроверки должны оставаться зелёными все тесты Этапов 1–3 (`GwintBackendApplicationTests`, `ScoreCalculatorTest`, `GameEngineTests`, `GameEngineDeterminismTests`) и все новые тесты Этапа 4:

1. **`GuestSessionServiceTest` (чистые JUnit 5 тесты):**
   - Валидация `nickname`: обрезка пробелов по краям (`"  Путник  "` → `"Путник"`), отказ при `< 2` или `> 24` символов после `trim`, отказ при `null`, пустой строке и управляющих символах (`\n`, `\t`, `\0`).
   - Повторный вызов с существующим `sessionId`: `playerId` **не меняется**; вне комнаты/матча `nickname` обновляется, а при `isPlayerBusy == true` (комната `WAITING` или активный матч) старый `nickname` сохраняется.
   - При достижении `maxActiveSessions` создание новой сессии отклоняется исключением лимита (`429`), но существующая сессия продолжает обслуживаться без ошибок.

2. **`RoomServiceTest` (JUnit 5 + управляемый `Clock` и детерминированный `Random`):**
   - `createRoom`: выдаёт уникальный код `[A-Z0-9]{6}`, статус `WAITING`, 1 участник, индекс кода и membership сохранены. При коллизии кода с уже существующим генератор перегенерирует код и создаёт комнату.
   - `joinRoom` (два игрока): нормализация кода нижнего регистра (`"north7"` → `"NORTH7"`), переход комнаты в `PLAYING`, заполнение `matchId`, создание валидного `MatchState` (`MatchInvariants.validate(...) == true`, `revision == 0`, фаза `PLAYING`, случайный `starterId` из двух участников).
   - Отказ третьему игроку: попытка 3-го гостя войти по коду активной `PLAYING`-комнаты → `RuleViolationException(ErrorCode.ROOM_FULL)`.
   - Запрет играть с самим собой: попытка владельца войти в свою же комнату по коду → `RuleViolationException(ErrorCode.ALREADY_IN_ROOM)`.
   - Запрет второй активной комнаты: игрок из одной `WAITING`/`PLAYING` комнаты пытается создать новую или войти в другую → `ErrorCode.ALREADY_IN_ROOM`.
   - Истечение TTL `WAITING`-комнаты: сдвиг `MutableClock` на `+10 минут`:
     - `cleanupExpired()` удаляет комнату, освобождает код из `codeIndex` и удаляет `ownerId` из `activeRoomByPlayer`;
     - повторный `joinRoom` по старому коду возвращает `ROOM_NOT_FOUND`, а бывший владелец может создать новую комнату (и даже снова получить освободившийся код).
   - Активная `PLAYING`-комната **не** удаляется по прошествии 10 минут `WAITING`-TTL, пока матч в фазе `PLAYING` / `ROUND_OVER`.
   - Политика после `MATCH_OVER`: сохранение завершённого `MatchState` в `MatchRepository`, после чего оба участника сразу могут создать/войти в новую комнату, а старый завершённый матч всё ещё читается из `MatchRepository` в пределах `finishedTtl` (и очищается после истечения `finishedTtl`).
   - Невалидный формат кода (`"ab"`, `"TOOLONGCODE123"`, `"BAD!1"`) → `ErrorCode.INVALID_MESSAGE`.

3. **`RoomServiceConcurrencyTest` (тест на гонки с барьером `CountDownLatch` и `ExecutorService`):**
   - **Гонка 2-го и 3-го игрока на последнее место:** `Player B` и `Player C` стартуют строго одновременно на `CountDownLatch` в комнату `Player A`. Результат: ровно **один** поток получает `JoinRoomResult`, ровно **один** получает `RuleViolationException(ErrorCode.ROOM_FULL)`, в `MatchRepository` и `GameEngine` создан ровно **один** `MatchState`.
   - **Гонка одного игрока из двух вкладок:** один `PlayerId` одновременно вызывает `createRoom` и `joinRoom` (или два `createRoom`) на барьере — успешен ровно **один** вызов, второй получает `ErrorCode.ALREADY_IN_ROOM`.

4. **`SessionControllerMockMvcTest` (`@SpringBootTest` + `@AutoConfigureMockMvc`, профиль `local`):**
   - `OPTIONS /api/session` с `Origin: http://localhost:5173`, `Access-Control-Request-Method: POST`, `Access-Control-Request-Headers: content-type` → `200`, присутствуют `Access-Control-Allow-Origin: http://localhost:5173` и `Access-Control-Allow-Credentials: true`.
   - `OPTIONS /api/session` с чужим `Origin: http://evil.example` → отказ (`403` / без `Allow-Origin`).
   - Первый `POST /api/session` `{"nickname":" Путник "}` → `201 Created`, тело `{"nickname":"Путник"}` (без `playerId`), в `MockHttpSession` сохранён атрибут сессии.
   - Второй `POST /api/session` с той же `MockHttpSession` (имитация второй вкладки с той же cookie) → `200 OK`, `PlayerId` в `GuestSessionService` остался прежним.
   - Невалидный `nickname` (`"A"`, 25 символов, `"Ab\ncd"`), лишнее поле `{"nickname":"Путник","playerId":"hack"}`, битый JSON → `400 Bad Request` без утечки имён Java-классов и stack trace.
   - `Content-Type: application/x-www-form-urlencoded` на `/api/session` → `415 Unsupported Media Type` (защита от CSRF-форм).
   - Лимит активных сессий (например, `@TestPropertySource(properties = "app.session.max-active=2")`) → 3-я новая сессия получает `429 Too Many Requests`, а существующие сессии по-прежнему возвращают `200`.
   - Запрос на несуществующий/закрытый путь (например `GET /api/rooms` или `POST /api/unknown`) → `403 Forbidden` (политика `denyAll`).

5. **`SessionCookieIntegrationTest` (`@SpringBootTest(webEnvironment = RANDOM_PORT)` с профилем `local` и `java.net.http.HttpClient` + `CookieManager`):**
   - Реальный HTTP-запрос к Tomcat подтверждает заголовок `Set-Cookie`: содержит `GWINT_SESSION=...`, флаг `HttpOnly`, `SameSite=Lax`, и отсутствие флага `Secure` в `local` (плюс проверка базового профиля с `secure = true`).
   - Второй запрос тем же `HttpClient` с `CookieManager` автоматически передаёт cookie и получает `200 OK` с тем же `PlayerId` на сервере.

### Ручная проверка

1. Запустить backend с профилем `local` из каталога `backend/`:
   ```powershell
   .\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=local"
   ```
2. Запустить frontend из корня репозитория:
   ```powershell
   npm start
   ```
3. В браузере открыть `http://localhost:5173`, нажать «Подключить сервер», ввести имя (например `Путник`) и нажать «Подключить сервер»:
   - В DevTools → Network увидеть успешный preflight `OPTIONS http://localhost:8080/api/session` (`200`) и `POST http://localhost:8080/api/session` (`201`) с ответом `Set-Cookie: GWINT_SESSION=...; HttpOnly; SameSite=Lax`.
   - Вторая отправка формы в другой вкладке того же браузера (на том же `localhost:5173`) вернёт `200 OK` без смены cookie-сессии. (Сам WebSocket `ws://localhost:8080/ws` на Этапе 4 ещё не реализован и вернёт ошибку подключения — это ожидаемо до Этапа 5).

---

## Регламент Code Review и критерии приёмки (Definition of Done)

После самостоятельной реализации ты присылаешь изменения (коммит, diff или список файлов), а я проверяю их в роли **Code Reviewer** по следующим пунктам:
1. **Чистота границ и инварианты:** `domain/model/Room*` не содержит импортов Spring/Jackson/Servlet; `MatchState` и `Room` неизменяемы; `PlayerId` никогда не читается из тела запроса и не отдаётся наружу в `POST /api/session`.
2. **Атомарность и конкурентность:** отсутствие race conditions при конкурентном входе двух игроков на последнее место, при двойном действии одного игрока из двух вкладок, при превышении лимита `maxActiveSessions` и при одновременной TTL-уборке.
3. **Утечки памяти и согласованность индексов:** `deleteRoomAndIndices` атомарно чистит `roomsById`, `roomIdByCode`, `activeRoomByPlayer`; `HttpSessionListener` удаляет истёкшие сессии; `PLAYING`-комнаты не умирают по 10-минутному таймеру ожидания лобби.
4. **Безопасность и HTTP-контракт:** точный origin `http://localhost:5173` вместо `*`, `HttpOnly` + `SameSite=Lax`, CSRF отключён исключительно для `/api/session` (при `consumes = application/json`), `denyAll()` по умолчанию, безопасные ответы об ошибках без stack trace.
5. **Качество тестов:** проверка всех граничных случаев, реальная конкурентная проверка с `CountDownLatch`, проверка реального `Set-Cookie` в `RANDOM_PORT` тесте и 100% прохождение `.\mvnw.cmd test`.
