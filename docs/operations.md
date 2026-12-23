# 운영: 이미지 배포와 JVM 진단

## 배포 흐름

1. main에 push하면 CI(`.github/workflows/ci.yml`)가 테스트하고 jar를 만든다.
2. `image` 작업이 `Dockerfile`로 이미지를 만들어 `ghcr.io/ljk0071/commerce-be`에 `main-<실행번호>-<sha7>`와 `main` 태그로 올린다.
3. 같은 작업이 HMAC-SHA256으로 서명한 웹훅을 `https://commerce-deploy.cheotmadi.app`에 보낸다. 키는 GitHub Secrets `DEPLOY_HOOK_KEY`와 Vault `secret/commerce/deploy-hook`에만 있다.
4. 서버의 `hook` 컨테이너(`/opt/commerce/hook.py`)가 서명과 5분 시간 창을 확인하고 `/run/commerce/kick/now`에 태그를 적는다. `commerce-deploy.path`가 이를 보고 `/opt/commerce/deploy.sh`를 실행한다.
5. `deploy.sh`는 `main` 이미지를 받아 digest를 `/opt/commerce/.env`(`APP_IMAGE`)에 적고 `docker compose up -d app`으로 바꾼다. `/actuator/health/readiness`가 2분 안에 200이 아니면 이전 digest로 되돌린다.
6. 웹훅이 빠져도 `commerce-deploy.timer`가 15분마다 같은 스크립트를 돈다.

CI는 서버에 접속하지 않는다. 웹훅은 "확인하라"는 신호일 뿐이고, 무엇을 띄울지는 서버가 GHCR에서 정한다.

- 배포 기록: `journalctl -u commerce-deploy`, 지금 버전: `cat /opt/commerce/release`
- 되돌리기: `.env`의 `APP_IMAGE`를 원하는 digest(`ghcr.io/ljk0071/commerce-be@sha256:…`)로 바꾸고 `docker compose up -d app`
- 컨테이너를 바꾸는 동안(수십 초) 요청은 실패한다. 무중단 배포는 아직 없다.

## 이미지와 JVM 옵션

기반 이미지는 `eclipse-temurin:25-jre-noble`(Ubuntu)이다. Alpine(musl)은 쓰지 않는다. 앱 실행에는 JRE로 충분하고, jcmd 같은 진단 도구는 아래처럼 JDK 컨테이너를 붙여 쓴다. jar는 Spring Boot 레이어로 풀어 넣어, 의존성이 바뀌지 않은 배포는 앱 레이어만 받는다.

`JAVA_OPTS`(Dockerfile)의 기본값:

| 옵션 | 이유 |
|------|------|
| `-XX:+UseG1GC` | 메모리 1792MB 미만 컨테이너에서 JVM이 스스로 Serial GC를 고른다(운영 1200MB에서 실제로 그랬다) |
| `-XX:InitialRAMPercentage=60 -XX:MaxRAMPercentage=60` | 힙을 컨테이너 한도의 60%로 고정. 나머지는 메타스페이스, 코드 캐시, 스레드, 다이렉트 버퍼 |
| `-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/jvm` | OOM 때 힙 덤프를 남긴다. 덤프에는 개인정보와 비밀값이 들어 있을 수 있어 폴더 권한은 700이다 |
| `-XX:+ExitOnOutOfMemoryError` | OOM 뒤 반쯤 망가진 프로세스로 버티지 않고 종료해 Docker가 다시 띄운다 |
| `-XX:ErrorFile=/jvm/hs_err_pid%p.log` | JVM 충돌 로그를 컨테이너 밖에 남긴다 |
| `-Xlog:gc*,safepoint:file=/jvm/gc.log:…:filecount=5,filesize=10M` | GC 로그, 10MB × 5개로 순환 |
| `-XX:NativeMemoryTracking=summary` | 컨테이너가 메모리로 죽을 때 힙 밖 사용량을 jcmd로 본다 |

서버는 `/var/lib/commerce/jvm`을 `/jvm`에 붙인다. 같은 이름의 힙 덤프(`java_pid1.hprof`)가 있으면 JVM은 덮어쓰지 않으므로, 덤프를 확인한 뒤에는 옮기거나 지운다.

Spring 쪽은 graceful shutdown(20초)과 readiness·liveness probe를 켰다. compose는 컨테이너를 멈출 때 30초를 기다린다. readiness는 PostgreSQL과 Redis에 닿는지도 본다. liveness는 보지 않는다. 앱을 다시 띄워도 DB가 낫지 않아서다. `/actuator/health`는 로그인 없이 상태(UP/DOWN)만 보여 준다.

## 가입과 비밀번호 재설정 메일

이메일로 가입하거나 비밀번호를 다시 정하려면 메일을 보낼 수 있어야 한다. 아래 값이 없으면 메일 요청이 500이고, 로그인과 소셜 로그인은 그대로 된다. 기본값은 Resend의 SMTP다.

| 환경 변수 | 값 |
|------|------|
| `MAIL_PASSWORD` | Resend API 키. 비밀값이므로 Vault에 둔다 |
| `FRONTEND_URL` | 프론트엔드의 origin(끝에 `/` 없이). 메일의 링크가 `{FRONTEND_URL}/signup?token=...`, `{FRONTEND_URL}/password-reset?token=...`이 된다. 기본값은 운영 주소 `https://commerce.cheotmadi.app`이고, `local` 프로필에서만 `http://localhost:3000`이다 |
| `MAIL_FROM` | 보내는 주소. 기본 `no-reply@cheotmadi.app`. 이 도메인을 Resend에 등록하고 SPF·DKIM 레코드를 넣어야 한다 |
| `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME` | 다른 SMTP를 쓸 때만 바꾼다. STARTTLS가 되는 서버여야 한다 |

메일은 같은 IP로 1시간에 20번까지 그대로 받고, 넘으면 Cloudflare Turnstile로 사람인지 확인한다. 로그인 실패도 같은 IP로 10분에 20번을 넘으면 똑같이 확인한다. 통신사망이나 회사처럼 IP를 같이 쓰는 사람이 막히지 않게 하려는 것이다. 위젯은 Cloudflare 대시보드의 Turnstile에서 도메인 `commerce.cheotmadi.app`으로 만든다. 키가 없으면 확인 없이 429로 답한다.

| 환경 변수 | 값 |
|------|------|
| `TURNSTILE_SITE_KEY` | 위젯의 사이트 키. 공개되는 값이다 |
| `TURNSTILE_SECRET_KEY` | 위젯의 시크릿 키. 비밀값이므로 Vault에 둔다 |

로컬은 compose의 Mailpit이 메일을 받는다. http://localhost:8025 에서 본다.

## jcmd로 진단

앱 컨테이너의 프로세스 공간에 JDK 컨테이너를 붙인다. 앱과 같은 사용자(10001)여야 붙는다.

```sh
docker run --rm --pid=container:commerce-app-1 --user 10001:10001 eclipse-temurin:25-jdk-noble jcmd 1 VM.native_memory summary
docker run --rm --pid=container:commerce-app-1 --user 10001:10001 eclipse-temurin:25-jdk-noble jcmd 1 GC.heap_info
docker run --rm --pid=container:commerce-app-1 --user 10001:10001 eclipse-temurin:25-jdk-noble jcmd 1 Thread.print
```

힙 덤프를 직접 뜨려면 `-v /var/lib/commerce/jvm:/jvm`을 붙이고 `jcmd 1 GC.heap_dump /jvm/manual.hprof`.
